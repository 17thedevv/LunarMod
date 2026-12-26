"""Follow exact Unity AssetBundle object references without extracting assets."""

import argparse
from collections import defaultdict, deque
from contextlib import redirect_stderr, redirect_stdout
from dataclasses import dataclass
import hashlib
import io
import json
from pathlib import Path
import re

import UnityPy
from UnityPy.files import BundleFile, SerializedFile


MAX_BUNDLE_BYTES = 128 * 1024 * 1024
MAX_OBJECTS = 10_000
MAX_EDGES = 50_000
HIDDEN = {"image data", "m_VertexData", "m_IndexBuffer", "m_CompressedMesh"}
CAB_URI = re.compile(r"archive:/([^/]+)/([^/]+)")
CATALOG_KINDS = {
    "GameObject": "PREFAB", "Mesh": "MESH", "Material": "MATERIAL", "Texture2D": "TEXTURE",
    "Shader": "SHADER", "Avatar": "RIG", "AnimationClip": "ANIMATION", "AnimatorController": "ANIMATION",
}


@dataclass
class SerializedSource:
    bundle: str
    name: str
    objects: dict
    externals: list

    def identity(self, path_id):
        return (self.bundle, self.name, path_id)


def archive_alias(path):
    match = CAB_URI.fullmatch(path)
    if match and match[1] == match[2].split(".", 1)[0]:
        return match[2]
    return path


def pointer_fields(value):
    queue = [("", value)]
    while queue:
        path, item = queue.pop()
        if isinstance(item, dict):
            if set(item) == {"m_FileID", "m_PathID"}:
                if item["m_PathID"]:
                    yield path, item["m_FileID"], item["m_PathID"]
                continue
            queue.extend((f"{path}/{key}", child) for key, child in reversed(list(item.items())) if key not in HIDDEN)
        elif isinstance(item, (list, tuple)):
            queue.extend((f"{path}[{index}]", child) for index, child in reversed(list(enumerate(item)))
                         if isinstance(child, (dict, list, tuple)))


class UnityResourceResolver:
    def __init__(self):
        self.sources = {}
        self.by_name = defaultdict(list)
        self.inputs = {}
        self.stream_sizes = {}
        self.addresses = defaultdict(list)

    def load(self, path, relative):
        with path.open("rb") as stream:
            raw = stream.read(MAX_BUNDLE_BYTES + 1)
        if len(raw) > MAX_BUNDLE_BYTES:
            raise ValueError("Bundle size exceeds the limit")
        info = {"sha256": hashlib.sha256(raw).hexdigest(), "size": len(raw)}
        self.inputs[relative] = info
        if not raw.startswith((b"UnityFS\0", b"UnityRaw\0", b"UnityWeb\0")):
            info["status"] = "UNSUPPORTED"
            return
        try:
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                env = UnityPy.load(raw)
                files = [(name, item) for bundle in env.files.values() if isinstance(bundle, BundleFile)
                         for name, item in bundle.files.items()]
                sources = [SerializedSource(relative, name, file.objects, [item.path for item in file.externals])
                           for name, file in files if isinstance(file, SerializedFile)]
                catalogs = [(source, obj.parse_as_object()) for source in sources for obj in source.objects.values()
                            if obj.type.name == "AssetBundle"]
        except Exception as error:
            message = str(error).lower()
            info["status"] = "PROTECTED" if any(word in message for word in ("encrypted", "no key", "decryption")) else "UNSUPPORTED"
            return
        info["status"] = "READABLE" if sources else "UNSUPPORTED"
        for name, file in files:
            if not isinstance(file, SerializedFile) and hasattr(file, "Length"):
                self.stream_sizes[relative, name] = file.Length
        for source in sources:
            self.sources[source.bundle, source.name] = source
            self.by_name[source.name].append(source)
        for source, catalog in catalogs:
            for key, entry in catalog.m_Container:
                self.addresses[key].append((source, catalog, entry))

    def resolve_pointer(self, source, file_id, path_id):
        if path_id == 0:
            return "NULL", None
        if file_id != 0:
            if file_id < 0 or file_id > len(source.externals):
                return "INVALID_FILE_ID", None
            external = source.externals[file_id - 1]
            candidates = self.by_name.get(archive_alias(external), [])
            if len(candidates) != 1:
                return ("AMBIGUOUS_EXTERNAL" if candidates else "EXTERNAL_NOT_SUPPLIED"), None
            source = candidates[0]
        if path_id not in source.objects:
            return "DANGLING_PATH_ID", None
        return "RESOLVED", source.identity(path_id)

    def trace(self, address):
        matches = self.addresses[address]
        if len(matches) != 1:
            return {"address": address, "status": "AMBIGUOUS" if matches else "UNVERIFIED", "complete": False}
        source, catalog, entry = matches[0]
        edges = []
        nodes = {}
        issues = []
        pending = deque()
        enqueued = set()

        def link(origin, pointer_source, field, file_id, path_id):
            state, target = self.resolve_pointer(pointer_source, file_id, path_id)
            edge = {"from": origin, "field": field, "fileId": file_id, "pathId": path_id, "status": state, "to": target}
            if 0 < file_id <= len(pointer_source.externals):
                edge["externalPath"] = pointer_source.externals[file_id - 1]
            edges.append(edge)
            if len(edges) > MAX_EDGES:
                raise RuntimeError("Unity edge limit exceeded")
            if target is not None and target not in enqueued:
                if len(enqueued) >= MAX_OBJECTS:
                    raise RuntimeError("Unity object limit exceeded")
                enqueued.add(target)
                pending.append(target)

        link(None, source, "m_Container", entry.asset.file_id, entry.asset.path_id)
        main_object = edges[0]["to"]
        start, size = entry.preloadIndex, entry.preloadSize
        if start < 0 or size < 0 or start + size > len(catalog.m_PreloadTable):
            issues.append("Invalid preload bounds")
        else:
            for index in range(start, start + size):
                pointer = catalog.m_PreloadTable[index]
                if pointer.path_id:
                    link(None, source, f"m_PreloadTable[{index}]", pointer.file_id, pointer.path_id)
        while pending:
            identity = pending.popleft()
            bundle, serialized_file, path_id = identity
            local = self.sources[bundle, serialized_file]
            obj = local.objects[path_id]
            node = {"id": identity, "type": obj.type.name}
            nodes[identity] = node
            try:
                # TypeTree parsing is metadata only. No texture image, audio, or mesh export.
                data = obj.parse_as_dict()
                node["name"] = data.get("m_Name", "")
                for field, file_id, path_id in pointer_fields(data):
                    link(identity, local, field, file_id, path_id)
                stream = data.get("m_StreamData")
                if isinstance(stream, dict) and stream.get("size", 0):
                    name = archive_alias(stream["path"])
                    stream_end = stream["offset"] + stream["size"]
                    valid = 0 <= stream["offset"] < stream_end <= self.stream_sizes.get((bundle, name), -1)
                    node["stream"] = {"path": stream["path"], "size": stream["size"], "present": valid}
                    if not valid:
                        issues.append(f"Unverified stream for {serialized_file}#{identity[2]}")
            except (ValueError, TypeError, KeyError, AttributeError, EOFError) as error:
                issues.append(f"Unreadable TypeTree for {serialized_file}#{identity[2]} ({type(error).__name__})")
        bundle_dependencies = list(getattr(catalog, "m_Dependencies", []))
        for path in bundle_dependencies:
            if path not in self.inputs and len(self.by_name.get(archive_alias(path), [])) != 1:
                issues.append(f"Bundle dependency not supplied: {path}")
        complete = main_object is not None and not issues and all(edge["status"] == "RESOLVED" for edge in edges)
        return {"address": address, "status": edges[0]["status"], "complete": complete, "rootObject": main_object,
                "preload": {"start": start, "size": size}, "nodes": list(nodes.values()), "edges": edges, "issues": issues}


def inspect(root, paths, address):
    resolver = UnityResourceResolver()
    if len(paths) != len(set(paths)) or len(paths) > 64:
        raise ValueError("Unexpected number of bundle inputs")
    for relative in sorted(paths):
        original = root / relative
        path = original.resolve(strict=True)
        if Path(relative).is_absolute() or original.is_symlink() or not path.is_relative_to(root) or not path.is_file():
            raise ValueError(f"Bundle outside the permitted root: {relative}")
        if not 0 < path.stat().st_size <= MAX_BUNDLE_BYTES:
            raise ValueError(f"Bundle size exceeds the limit: {relative}")
        resolver.load(path, relative)
    return {"schemaVersion": 1, "unityPyVersion": UnityPy.__version__, "inputs": resolver.inputs, "graph": resolver.trace(address)}


def studio_catalog(report, revision):
    trace = report["graph"]
    if trace.get("rootObject") is None:
        raise ValueError("Cannot export a catalog without an exact resolved address")
    root = tuple(trace["rootObject"])
    keys = {}
    for node in trace["nodes"]:
        file, serialized_file, path_id = identity = tuple(node["id"])
        if not file.startswith(("Resources/", "Extra/")):
            raise ValueError(f"Studio catalog requires a versioned resource path: {file}")
        keys[identity] = {"kind": CATALOG_KINDS.get(node["type"], "RESOURCE_REFERENCE"),
                          "logicalPath": trace["address"] if identity == root else f"{file}::{serialized_file}#{path_id}"}
    outgoing = defaultdict(list)
    for edge in trace["edges"]:
        outgoing[tuple(edge["from"]) if edge["from"] is not None else root].append(edge)
    bindings = []
    for identity, key in keys.items():
        file, serialized_file, path_id = identity
        edges = outgoing[identity]
        dependencies = sorted({tuple(edge["to"]) for edge in edges if edge["to"] is not None} - {identity})
        bindings.append({**key, "version": revision, "physicalPath": file, "sha256": report["inputs"][file]["sha256"],
                         "objectId": f"{serialized_file}#{path_id}", "evidence": f"UnityPy {report['unityPyVersion']} TypeTree and PPtr audit",
                         "dependencies": [keys[target] for target in dependencies],
                         "dependenciesComplete": trace["complete"]})
    return {"schemaVersion": 1, "bindings": bindings}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("--bundle", action="append", required=True, help="Local bundle path relative to root")
    parser.add_argument("--address", required=True, help="Exact m_Container address")
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--catalog-output", type=Path)
    parser.add_argument("--revision", help="Exact resource revision for Studio catalog export")
    args = parser.parse_args()
    root = args.root.resolve(strict=True)
    if args.output.resolve().is_relative_to(root):
        parser.error("Choose an evidence destination outside the input root")
    if args.catalog_output and (not args.revision or args.catalog_output.resolve().is_relative_to(root)
                                or args.catalog_output.resolve() == args.output.resolve()):
        parser.error("Catalog export needs a revision and a separate output outside the input root")
    report = inspect(root, args.bundle, args.address)
    args.output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8", newline="\n")
    if args.catalog_output:
        args.catalog_output.write_text(json.dumps(studio_catalog(report, args.revision), indent=2) + "\n", encoding="utf-8", newline="\n")
