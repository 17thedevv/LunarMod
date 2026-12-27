"""Prepare and inspect a prototype trial with the pinned public UnityDataTools prefab."""

import argparse
import json
from pathlib import Path

from PIL import Image, ImageDraw

from resolve_unity_resources import inspect
from unity_bundle_checks import inventory, read_bundle, sha256
from unity_texture_adapter import TextureBundle


SOURCE_SHA = "b55952144c8923ac3de5b684e062a93c58657da6e9a402b2bf79a89b8a8371cc"
CAB = "CAB-c5053efeda8860d7e7b7ce4b4c66705b"
TARGET = (CAB, -2411383819727723289, "Texture2D")
MESH = (CAB, 7446037834339268157, "Mesh")
MATERIAL = (CAB, -1531556653876773954, "Material")
RENDERER = (CAB, 1084772662558229538, "SkinnedMeshRenderer")
ADDRESS = "assets/aliengreyfinal/alienexport002.prefab"
RESOURCE_PATH = "Resources/1.0.0/assetbundle/preview.assetbundle"


def prepare(source, directory):
    data = source.read_bytes()
    if sha256(data) != SOURCE_SHA:
        raise ValueError("Expected the public UnityDataTools alienprefab fixture.")
    directory.mkdir(parents=True, exist_ok=False)
    bundle = read_bundle(data)
    texture = inventory(bundle)[TARGET].parse_as_object()
    pixels = texture.image.copy()
    # Give the test prefab a supported baseline. This is test preparation, not an editor profile.
    texture.set_image(pixels, target_format=texture.m_TextureFormat, mipmap_count=1)
    texture.save()
    baseline = directory / "preview.assetbundle"
    baseline.write_bytes(bundle.save("lz4"))

    size = pixels.size
    replacement = Image.new("RGB", size, "#0040ff")
    draw = ImageDraw.Draw(replacement)
    draw.rectangle((0, 0, size[0] // 2 - 1, size[1] - 1), fill="#ff3800")
    draw.rectangle((0, size[1] // 2, size[0] - 1, size[1] * 3 // 4 - 1), fill="#30ff20")
    png = directory / "replacement.png"
    replacement.save(png)
    receipt = TextureBundle(baseline).export(TARGET, png, directory / "edited", RESOURCE_PATH)
    return receipt


def extract(source, output):
    objects = inventory(read_bundle(source.read_bytes()))
    graph = inspect(source.parent.resolve(), [source.name], ADDRESS)["graph"]
    if graph["status"] != "RESOLVED":
        raise RuntimeError("Prefab address did not resolve.")
    ids = {tuple(node["id"][1:]) for node in graph["nodes"]}
    if any(identity[:2] not in ids for identity in (RENDERER, MATERIAL, MESH, TARGET)):
        raise RuntimeError("The prefab does not reach the expected renderer, mesh, material and texture.")

    renderer = objects[RENDERER].parse_as_object()
    material = objects[MATERIAL].parse_as_object()
    slot = dict(material.m_SavedProperties.m_TexEnvs)["_MainTex"]
    if (renderer.m_Mesh.file_id, renderer.m_Mesh.path_id) != (0, MESH[1]) or (
        len(renderer.m_Materials) != 1 or (renderer.m_Materials[0].file_id, renderer.m_Materials[0].path_id) != (0, MATERIAL[1])
    ) or (slot.m_Texture.file_id, slot.m_Texture.path_id) != (0, TARGET[1]):
        raise RuntimeError("Prefab mesh, material or _MainTex binding changed.")

    output.mkdir(parents=True, exist_ok=False)
    obj = objects[MESH].parse_as_object().export("obj")
    (output / "mesh.obj").write_text(obj, encoding="utf-8")
    pixels = objects[TARGET].parse_as_object().image.convert("RGBA")
    pixels.save(output / "diffuse.png")
    result = {
        "bundleSha256": sha256(source.read_bytes()), "prefab": ADDRESS, "renderer": RENDERER, "mesh": MESH,
        "material": MATERIAL, "texture": TARGET, "slot": "_MainTex", "materialName": material.m_Name,
        "uvOffset": [slot.m_Offset.x, slot.m_Offset.y], "uvScale": [slot.m_Scale.x, slot.m_Scale.y],
        "meshSha256": sha256(obj.encode()), "decodedPixelSha256": sha256(pixels.tobytes()),
    }
    (output / "binding.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("prepare", "extract"))
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    source = args.source.resolve(strict=True)
    if args.action == "prepare":
        print(json.dumps(prepare(source, args.output), indent=2))
    else:
        extract(source, args.output)
