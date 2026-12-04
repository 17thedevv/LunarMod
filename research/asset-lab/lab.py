"""Inspect self-created fixtures and build LunarMod v1 packages, offline only."""
from __future__ import annotations

import hashlib
import io
import json
import re
import wave
import zipfile
from pathlib import Path, PurePosixPath

LAB = Path(__file__).resolve().parent
REPO = LAB.parents[1]
OUTPUT = LAB / "output"
MAX_FILE_BYTES = 1024 * 1024
MAX_TOTAL_BYTES = 4 * MAX_FILE_BYTES
MAX_FILES = 32
ID = re.compile(r"[a-z0-9][a-z0-9._-]{0,127}\Z")
TYPES = {"MODEL", "TEXTURE", "MATERIAL", "AUDIO", "METADATA"}


def canonical(value):
    return (json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n").encode()


def digest(body):
    return hashlib.sha256(body).hexdigest()


def inspect(body, kind):
    """Strictly recognize the small fixture profiles, not arbitrary OBJ/PPM/WAV."""
    if kind == "MODEL":
        text = body.decode("ascii")
        lines = text.splitlines()
        vertices = [line for line in lines if line.startswith("v ")]
        faces = [line for line in lines if line.startswith("f ")]
        if len(vertices) != 3 or faces != ["f 1 2 3"] or len(lines) != 4:
            raise ValueError("Unsupported synthetic OBJ profile")
        for vertex in vertices:
            coordinates = vertex.split()[1:]
            if len(coordinates) != 3 or any(not re.fullmatch(r"-?\d+(?:\.\d+)?", item) for item in coordinates):
                raise ValueError("Malformed vertex")
        return {"format": "OBJ-triangle", "vertices": 3, "faces": 1}
    if kind == "TEXTURE":
        tokens = body.decode("ascii").split()
        if tokens[:4] != ["P3", "2", "2", "255"] or len(tokens) != 16:
            raise ValueError("Unsupported synthetic PPM profile")
        if any(not token.isdigit() or not 0 <= int(token) <= 255 for token in tokens[4:]):
            raise ValueError("Malformed pixel")
        return {"format": "PPM-P3", "width": 2, "height": 2}
    if kind == "AUDIO":
        if not body.startswith(b"RIFF") or body[8:12] != b"WAVE":
            raise ValueError("Not a WAV")
        with wave.open(io.BytesIO(body)) as sound:
            if (sound.getnchannels(), sound.getsampwidth(), sound.getframerate(), sound.getnframes()) != (1, 2, 8000, 80):
                raise ValueError("Unsupported synthetic PCM profile")
            if len(sound.readframes(80)) != 160:
                raise ValueError("Truncated PCM")
        return {"format": "WAV-PCM", "channels": 1, "sampleRate": 8000, "frames": 80}
    if kind in {"MATERIAL", "METADATA"}:
        data = json.loads(body)
        expected = "synthetic-material-v1" if kind == "MATERIAL" else "synthetic-skin-v1"
        if not isinstance(data, dict) or data.get("schema") != expected:
            raise ValueError("Unknown fixture schema")
        if any(key not in {"schema", "name", "references"} for key in data):
            raise ValueError("Unknown fixture field")
        if not isinstance(data.get("name"), str) or not isinstance(data.get("references"), list):
            raise ValueError("Malformed fixture metadata")
        if not all(isinstance(item, str) and ID.fullmatch(item) for item in data["references"]):
            raise ValueError("Malformed reference")
        return {"format": expected, "references": data["references"]}
    raise ValueError("Unknown resource type")


def safe_path(name):
    if not isinstance(name, str) or len(name) > 240 or "\\" in name:
        raise ValueError("Unsafe resource path")
    parts = name.split("/")
    if len(parts) < 2 or parts[0] != "resources" or any(part in {"", ".", ".."} or not re.fullmatch(r"[A-Za-z0-9._-]+", part) for part in parts):
        raise ValueError("Unsafe resource path")
    return PurePosixPath(name)


def inspect_package_inputs(root, recipe):
    if recipe.get("schema") != "asset-lab-recipe-v1" or recipe.get("syntheticOnly") is not True:
        raise ValueError("Only self-created lab fixtures are supported")
    if recipe.get("targetId") != "sandbox-demo" or recipe.get("targetVersion") != "1.0.0":
        raise ValueError("Unknown sandbox target")
    if recipe.get("license") != {"spdxId": "CC0-1.0", "termsUri": "https://creativecommons.org/publicdomain/zero/1.0/"}:
        raise ValueError("Unknown fixture license")
    provenance = recipe.get("provenance", {})
    if provenance != {"creator": "LunarMod Asset Lab", "owner": "LunarMod project", "sourceUri": "https://example.invalid/lunarmod/asset-lab", "authorizationRef": "self-created-phase-2.5-fixture"}:
        raise ValueError("Missing self-created provenance")
    files = recipe.get("resources")
    if not isinstance(files, list) or not 1 <= len(files) <= MAX_FILES:
        raise ValueError("Resource count limit")
    root = root.resolve(strict=True)
    ids, paths, resources, payloads, observations = set(), set(), [], {}, []
    for item in files:
        identifier, name, kind = item.get("id"), item.get("path"), item.get("type")
        if not isinstance(identifier, str) or not ID.fullmatch(identifier) or identifier in ids or kind not in TYPES:
            raise ValueError("Invalid ID or resource type")
        relative = safe_path(name)
        if name.casefold() in paths:
            raise ValueError("Duplicate normalized path")
        candidate = root.joinpath(*relative.parts)
        walk = candidate
        while walk != root:
            if walk.is_symlink():
                raise ValueError("Symlink input")
            walk = walk.parent
        if not candidate.resolve(strict=True).is_relative_to(root) or not candidate.is_file():
            raise ValueError("Input is outside fixture root")
        if candidate.stat().st_size > MAX_FILE_BYTES:
            raise ValueError("Resource size limit")
        body = candidate.read_bytes()
        if len(body) > MAX_FILE_BYTES or sum(map(len, payloads.values())) + len(body) > MAX_TOTAL_BYTES:
            raise ValueError("Expanded size limit")
        details = inspect(body, kind)
        dependencies = item.get("dependencies")
        if not isinstance(dependencies, list) or not all(isinstance(d, str) for d in dependencies) or len(set(dependencies)) != len(dependencies):
            raise ValueError("Malformed dependencies")
        if "references" in details and sorted(details["references"]) != sorted(dependencies):
            raise ValueError("Metadata and graph disagree")
        ids.add(identifier); paths.add(name.casefold()); payloads[name] = body
        resources.append(dict(id=identifier, path=name, type=kind, sizeBytes=len(body), sha256=digest(body), dependencies=dependencies))
        observations.append(dict(id=identifier, **details))
    graph = {resource["id"]: resource["dependencies"] for resource in resources}
    visited, active, ordered = set(), set(), []
    def visit(identifier):
        if identifier not in graph:
            raise ValueError("Missing dependency")
        if identifier in active:
            raise ValueError("Dependency cycle")
        if identifier in visited:
            return
        active.add(identifier)
        for dependency in graph[identifier]:
            visit(dependency)
        active.remove(identifier); visited.add(identifier); ordered.append(identifier)
    for identifier in sorted(graph):
        visit(identifier)
    manifest = dict(packageId="synthetic.asset-lab", schemaVersion=1, packageVersion="1.0.0", targetId="sandbox-demo", compatibleTargetVersions=["1.0.0"], minimumAndroidApi=23, resources=resources, provenance=provenance, license=recipe["license"])
    return manifest, payloads, observations, ordered


def build(root, recipe):
    manifest, payloads, observations, ordered = inspect_package_inputs(root, recipe)
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        entries = {"manifest.json": canonical(manifest), **payloads}
        for name, body in sorted(entries.items()):
            entry = zipfile.ZipInfo(name, (2026, 12, 4, 0, 0, 0))
            entry.compress_type = zipfile.ZIP_DEFLATED
            entry.external_attr = 0o100644 << 16
            archive.writestr(entry, body)
    package = stream.getvalue()
    with zipfile.ZipFile(io.BytesIO(package)) as archive:
        stored_bytes = sum(item.compress_size for item in archive.infolist())
        expanded_bytes = sum(item.file_size for item in archive.infolist())
    hashes = [digest(body) for body in payloads.values()]
    report = dict(scope="SYNTHETIC_ONLY", gameCompatibility="NOT RUN", archiveBytes=len(package), archiveSha256=digest(package), archiveEntries=len(payloads) + 1, resourceCount=len(payloads), resourceBytes=sum(map(len, payloads.values())), compressedEntryBytes=stored_bytes, expandedEntryBytes=expanded_bytes, compressionRatio=expanded_bytes/stored_bytes, duplicateResourceCount=len(hashes)-len(set(hashes)), metadata=observations, topologicalOrder=ordered, manifest=manifest)
    return package, report


def create_fixtures(root):
    resources = root / "resources"
    resources.mkdir(parents=True, exist_ok=True)
    (resources / "triangle.obj").write_bytes(b"v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n")
    (resources / "checker.ppm").write_bytes(b"P3\n2 2\n255\n255 0 0  0 255 0  0 0 255  255 255 255\n")
    for filename, schema, refs in [("material.json", "synthetic-material-v1", ["checker"]), ("skin.json", "synthetic-skin-v1", ["triangle", "material", "tone"])]:
        (resources / filename).write_bytes(canonical(dict(schema=schema, name=filename, references=refs)))
    with wave.open(str(resources / "tone.wav"), "wb") as sound:
        sound.setparams((1, 2, 8000, 80, "NONE", "not compressed")); sound.writeframes(b"\0" * 160)
    recipe = dict(schema="asset-lab-recipe-v1", syntheticOnly=True, targetId="sandbox-demo", targetVersion="1.0.0", provenance=dict(creator="LunarMod Asset Lab", owner="LunarMod project", sourceUri="https://example.invalid/lunarmod/asset-lab", authorizationRef="self-created-phase-2.5-fixture"), license=dict(spdxId="CC0-1.0", termsUri="https://creativecommons.org/publicdomain/zero/1.0/"), resources=[dict(id=i, path="resources/"+p, type=t, dependencies=d) for i,p,t,d in [("triangle","triangle.obj","MODEL",[]),("checker","checker.ppm","TEXTURE",[]),("material","material.json","MATERIAL",["checker"]),("tone","tone.wav","AUDIO",[]),("skin","skin.json","METADATA",["triangle","material","tone"])]])
    (root / "recipe.json").write_bytes(canonical(recipe))
    return recipe


def main():
    OUTPUT.mkdir(parents=True, exist_ok=True)
    root = OUTPUT / "self-created"
    recipe = create_fixtures(root)
    package, report = build(root, recipe)
    (OUTPUT / "synthetic-asset-lab.lmpkg").write_bytes(package)
    evidence = REPO / "docs/research/phase-2.5/evidence"
    evidence.mkdir(parents=True, exist_ok=True)
    (evidence / "synthetic-package-analysis.json").write_bytes(canonical(report))
    print(json.dumps({key:report[key] for key in ["scope","archiveBytes","resourceCount","archiveEntries","archiveSha256","gameCompatibility"]}))


if __name__ == "__main__":
    main()
