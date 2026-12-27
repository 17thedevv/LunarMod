"""Measure a native UnityPy texture edit on a pinned, permitted UnityFS sample."""

import argparse
import hashlib
import json
from collections import Counter
from importlib.metadata import version
from pathlib import Path

import UnityPy
from PIL import Image, ImageChops, ImageDraw
from UnityPy.files import BundleFile, SerializedFile

from resolve_unity_resources import inspect, pointer_fields


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def read_bundle(data):
    bundle, = UnityPy.load(data).files.values()
    if not isinstance(bundle, BundleFile):
        raise ValueError("Expected a single Unity AssetBundle")
    return bundle


def inventory(bundle):
    return {
        (name, obj.path_id, obj.type.name): obj
        for name, entry in bundle.files.items()
        if isinstance(entry, SerializedFile)
        for obj in entry.objects.values()
    }


def external_tables(bundle):
    return {
        name: [(item.path, item.type, item.guid) for item in entry.externals]
        for name, entry in bundle.files.items() if isinstance(entry, SerializedFile)
    }


def member_hashes(bundle):
    return {
        name: sha256(entry.bytes) for name, entry in bundle.files.items()
        if not isinstance(entry, SerializedFile)
    }


def describe(texture):
    stream = texture.m_StreamData
    return {
        "name": texture.m_Name, "width": texture.m_Width, "height": texture.m_Height,
        "format": int(texture.m_TextureFormat), "mipCount": texture.m_MipCount,
        "completeImageSize": texture.m_CompleteImageSize,
        "inlineBytes": len(texture.image_data),
        "stream": {"path": stream.path, "offset": stream.offset, "size": stream.size} if stream else None,
    }


def graphic_edges(graph):
    nodes = {tuple(node["id"]): node["type"] for node in graph["nodes"]}
    return [
        edge for edge in graph["edges"] if edge["from"] and edge["to"]
        and (nodes[tuple(edge["from"])], nodes[tuple(edge["to"])]) in {
            ("Material", "Texture2D"), ("SkinnedMeshRenderer", "Material"),
            ("SkinnedMeshRenderer", "Mesh"), ("Animator", "AnimatorController"),
            ("AnimatorController", "AnimationClip"),
        }
    ]


def verify(source, expected_sha, path_id, address, directory):
    source = source.resolve(strict=True)
    directory = directory.resolve()
    if source.is_relative_to(directory):
        raise ValueError("Use a new output directory separate from the source")
    if not 0 < source.stat().st_size <= 64 * 1024 * 1024:
        raise ValueError("Expected a sample of at most 64 MiB")
    raw = source.read_bytes()
    if not raw.startswith(b"UnityFS\0") or sha256(raw) != expected_sha:
        raise ValueError("Expected the pinned UnityFS sample")

    before = read_bundle(raw)
    objects = inventory(before)
    key, = [identity for identity in objects if identity[1:] == (path_id, "Texture2D")]
    reader = objects[key]
    original_hashes = {identity: sha256(obj.get_raw_data()) for identity, obj in objects.items()}
    original_external_tables = external_tables(before)
    original_members = member_hashes(before)
    texture = reader.parse_as_object()
    original = describe(texture)
    original_tree = reader.parse_as_dict()
    initial_image = texture.image.convert("RGBA")
    if original["format"] != 10 or any(size < 8 or size % 8 for size in initial_image.size):
        raise ValueError("The lossless color comparison expects BC1 and 8-aligned dimensions")
    custom_image = Image.new("RGBA", initial_image.size, "red")
    width, height = custom_image.size
    draw = ImageDraw.Draw(custom_image)
    draw.rectangle((width // 2, 0, width - 1, height - 1), fill="blue")
    draw.rectangle((0, height // 2, width // 2 - 1, height - 1), fill="lime")

    directory.mkdir(parents=True, exist_ok=False)
    initial_image.save(directory / "before.png")
    custom_image.save(directory / "authored.png")
    texture.set_image(custom_image, target_format=texture.m_TextureFormat, mipmap_count=texture.m_MipCount)
    texture.save()
    output = directory / source.name
    output.write_bytes(before.save("lz4"))

    result_bytes = output.read_bytes()
    after = read_bundle(result_bytes)
    result_objects = inventory(after)
    if objects.keys() != result_objects.keys():
        raise RuntimeError("SerializedFile, PathID or object type changed")
    changed = sorted(identity for identity, obj in result_objects.items()
                     if original_hashes[identity] != sha256(obj.get_raw_data()))
    result_reader = result_objects[key]
    edited = result_reader.parse_as_object()
    edited_description = describe(edited)
    result_tree = result_reader.parse_as_dict()
    edited_image = edited.image.convert("RGBA")
    edited_image.save(directory / "reopened.png")
    graph_before = inspect(source.parent, [source.name], address)["graph"]
    graph_after = inspect(directory, [output.name], address)["graph"]
    if graph_before.get("rootObject") is None or graph_after.get("rootObject") is None:
        raise RuntimeError("Expected a resolvable prefab address")

    mesh_readers = [(identity, obj) for identity, obj in result_objects.items() if identity[2] == "Mesh"]
    mesh_identity, mesh_reader = next(iter(mesh_readers))
    exported_mesh = mesh_reader.parse_as_object().export("obj")
    mesh_lines = Counter(line.split(" ", 1)[0] for line in exported_mesh.splitlines())
    tests = {
        "onlyTargetObjectChanged": changed == [key],
        "pixelDataMatchesAuthoredImage": not any(maximum for _, maximum in ImageChops.difference(
            custom_image, edited_image).getextrema()),
        "imageChanged": sha256(initial_image.tobytes()) != sha256(edited_image.tobytes()),
        "objectIdentityAndTypesUnchanged": True,
        "externalTablesUnchanged": original_external_tables == external_tables(after),
        "nonSerializedMembersUnchanged": original_members == member_hashes(after),
        "prefabEdgesAndPreloadUnchanged": all(graph_before[field] == graph_after[field]
                                               for field in ("edges", "preload", "rootObject")),
        "targetPPtrsUnchanged": list(pointer_fields(original_tree)) == list(pointer_fields(result_tree)),
        "nameSizeAndFormatPreserved": all(original[field] == edited_description[field]
                                          for field in ("name", "width", "height", "format")),
        "nonImageTextureFieldsPreserved": original_tree.keys() == result_tree.keys() and all(
            original_tree[field] == result_tree[field] for field in original_tree
            if field not in {"image data", "m_CompleteImageSize", "m_MipCount", "m_MipMap", "m_StreamData"}
        ),
        "mipCountPreserved": original["mipCount"] == edited_description["mipCount"],
        "streamRoutingPreserved": original["stream"] == edited_description["stream"],
        "meshObjContainsGeometry": mesh_lines["v"] > 0 and mesh_lines["f"] > 0,
    }
    report = {
        "unityPy": version("UnityPy"), "pillow": version("Pillow"),
        "bundleEngineVersion": before.version_engine, "inputSha256": expected_sha,
        "outputSha256": sha256(result_bytes), "target": key, "before": original, "after": edited_description,
        "objectCount": len(objects), "changedObjects": changed,
        "catalogAddress": address, "rootObject": graph_before["rootObject"],
        "prefabEdgeCount": len(graph_before["edges"]),
        "prefabEdgeStates": dict(sorted(Counter(edge["status"] for edge in graph_before["edges"]).items())),
        "selectedGraphEdges": graphic_edges(graph_before),
        "nonSerializedMembers": member_hashes(after),
        "meshExport": {"object": mesh_identity, "vertexLines": mesh_lines["v"], "faceLines": mesh_lines["f"]},
        "tests": tests, "result": "VERIFIED" if all(tests.values()) else "PARTIAL",
    }
    (directory / "evidence.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"{report['result']} {key}: {len(objects)} objects, failed checks: "
          f"{', '.join(name for name, passed in tests.items() if not passed) or 'none'}")
    return int(not all(tests.values()))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path)
    parser.add_argument("--sha256", required=True)
    parser.add_argument("--path-id", required=True, type=int)
    parser.add_argument("--address", required=True)
    parser.add_argument("--output-dir", required=True, type=Path)
    args = parser.parse_args()
    raise SystemExit(verify(args.input, args.sha256, args.path_id, args.address, args.output_dir))
