"""Search candidate containers for Nakroth prefab and graphics object metadata."""

import argparse
from collections import Counter
from contextlib import redirect_stderr, redirect_stdout
import hashlib
import io
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET
from zipfile import ZipFile

import UnityPy
import zstandard

from inspect_nakroth_dependencies import (
    EXTRA, RESOURCES, REVISION, digest, probe_unity_archive, read_file, table_index, unwrap_databin,
)


INDEX_BUNDLES = ("resourcepackerinfosetall.assetbundle", "dlcconfig.assetbundle")
ADJACENT_BUNDLES = (
    RESOURCES + "assetbundle/icon/hero/150_hanxin_icon.assetbundle",
    *(EXTRA + "assetbundle/" + name for name in (
        "npc/charbattle_monster_for_heroskin_15009.assetbundle",
        "npc/charbattle_monster_for_heroskin_15009_raw.assetbundle",
        "personalbutton/personalbuttoneffect_15009.assetbundle",
        "personalbutton/personalbuttoneffect_15009_raw.assetbundle",
        "personalbutton/personalbuttonsprite_15009.assetbundle",
        "uisystem/atlas/dlc/personalbutton_15009.assetbundle",
    )),
)
RESOURCE_TYPES = {"AssetBundle", "GameObject", "Mesh", "SkinnedMeshRenderer", "Material", "Texture2D", "Sprite", "ResourceManager"}
INDEX_TEXT_ASSETS = {"Version", "LocalizedPrefab", "builtinResConfig", "custom15010", "custom15011"}
NEARBY_OBJECT_NAME = re.compile(r"hanxin|nakroth|(?<![0-9])(?:15009|15010)(?![0-9])", re.I)


def text_asset_metadata(obj, keys):
    raw = obj.read().m_Script
    if isinstance(raw, str):
        raw = raw.encode("utf-8", errors="surrogateescape")
    entry = {"bytes": len(raw), "sha256": digest(raw)}
    if raw.startswith(b"\x22\x4a\x67"):
        return {**entry, "status": "PROTECTED_MARKER"}
    text = raw.decode("utf-8-sig")
    entry["literalKeyHits"] = sorted(key for key in keys if key in text)
    name = obj.peek_name()
    if name == "Version":
        entry["declaredVersions"] = sorted(set(re.findall(r"\b1\.64\.\d+(?:\.\d+)?\b", text)))
    elif name == "builtinResConfig":
        entry["builtinEntries"] = sorted(item["path"] for package in json.loads(text) for item in package["list"])
    elif name == "LocalizedPrefab":
        entry["lineCount"] = len(text.splitlines())
    else:
        if "<!DOCTYPE" in text.upper():
            raise ValueError("XML DTD is outside the supported catalog audit")
        xml = ET.fromstring(text)
        entry["xmlRoot"] = xml.tag
        entry["hasCameraGroups"] = xml.find("./CameraGroups") is not None
    return entry


def split_metadata(apk, keys):
    object_types = Counter()
    named_candidates = []
    text_assets = []
    unreadable = []
    with ZipFile(apk) as archive:
        entries = sorted((entry for entry in archive.infolist()
                          if entry.filename.startswith("assets/bin/Data/") and not entry.is_dir()),
                         key=lambda entry: entry.filename)
        if not entries or len(entries) > 1000 or sum(entry.file_size for entry in entries) > 32 * 1024 * 1024:
            raise ValueError("Unexpected APK serialized data scope")
        for entry in entries:
            if entry.flag_bits & 1:
                unreadable.append({"member": entry.filename, "status": "ENCRYPTED_ZIP_ENTRY"})
                continue
            data = archive.read(entry)
            try:
                with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                    objects = UnityPy.load(data).objects
            except Exception:
                unreadable.append({"member": entry.filename, "status": "UNSUPPORTED"})
                continue
            for obj in objects:
                kind = obj.type.name
                object_types[kind] += 1
                if kind not in RESOURCE_TYPES and kind != "TextAsset":
                    continue
                name = obj.peek_name()
                if not name:
                    continue
                if kind in RESOURCE_TYPES and (name in keys or NEARBY_OBJECT_NAME.search(name)):
                    named_candidates.append({"member": entry.filename, "pathId": obj.path_id, "type": kind, "name": name})
                if kind == "TextAsset" and name in INDEX_TEXT_ASSETS:
                    text_assets.append({"member": entry.filename, "pathId": obj.path_id, "name": name,
                                        **text_asset_metadata(obj, keys)})
    with apk.open("rb") as stream:
        apk_hash = hashlib.file_digest(stream, "sha256").hexdigest()
    return {"sha256": apk_hash, "scope": "assets/bin/Data/", "memberCount": len(entries), "objectTypes": dict(sorted(object_types.items())),
            "namedGraphicsCandidates": named_candidates, "textAssets": text_assets, "unreadable": unreadable}


def inspect(snapshot, apk, seeds, dictionary, unity_tool):
    marker = read_file(snapshot, RESOURCES + "version.txt")
    if marker.decode("ascii").strip() != REVISION or seeds["marker"] != REVISION or seeds["skinId"] != 15009:
        raise ValueError("Inputs are not the expected prefab seeds and patch")
    for field, path in (
        ("heroSkinSha256", "Databin/Client/Actor/heroSkin.bytes"),
        ("actorInfoSha256", "Prefab_Characters/Actor_150_Infos.pkg.bytes"),
    ):
        if seeds[field] != digest(read_file(snapshot, RESOURCES + path)):
            raise ValueError(f"Prefab seeds refer to different baseline bytes: {path}")
    keys = set(seeds["battlePrefabKeys"] + seeds["lobbyPrefabKeys"])
    tables = []
    decoder = zstandard.ZstdDecompressor(dict_data=zstandard.ZstdCompressionDict(dictionary))
    for part in ("Prefab", "Mesh", "Anim"):
        path = RESOURCES + f"Databin/Client/Actor/ResComponent{part}Replace.bytes"
        raw = read_file(snapshot, path)
        row = {"path": path, "sha256": digest(raw), "bytes": len(raw)}
        if raw.startswith(b"\x22\x4a\x67"):
            row["status"] = "PROTECTED_MARKER"
        else:
            data = unwrap_databin(raw, decoder)
            row.update(status="MSES_FRAMING_VERIFIED", rowCount=table_index(data, path, decoder)["rows"],
                       literalKeyHits=sorted(key for key in keys if key.encode("utf-8") in data))
        tables.append(row)
    return {
        "schemaVersion": 1, "marker": REVISION, "markerSha256": digest(marker), "stockPrefabSeeds": seeds,
        "unityPyVersion": UnityPy.__version__,
        "unityDataToolSha256": digest(unity_tool.read_bytes()),
        "catalogBundleCandidates": [probe_unity_archive(snapshot, RESOURCES + "assetbundle/" + name, keys, unity_tool)
                                    for name in INDEX_BUNDLES],
        "adjacentBundleCandidates": [probe_unity_archive(snapshot, name, keys) for name in ADJACENT_BUNDLES],
        "componentTables": tables,
        "apkSerializedMetadata": split_metadata(apk, keys),
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--seeds", required=True, type=Path)
    parser.add_argument("--dictionary", required=True, type=Path)
    parser.add_argument("--unity-data-tool", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    snapshot = args.snapshot.resolve(strict=True)
    output_path = args.output.resolve()
    if output_path.is_relative_to(snapshot) or output_path in {
        path.resolve() for path in (args.apk, args.seeds, args.dictionary, args.unity_data_tool)
    }:
        parser.error("Choose an evidence destination separate from the inputs")
    output = inspect(snapshot, args.apk, json.loads(args.seeds.read_bytes()), args.dictionary.read_bytes(),
                     args.unity_data_tool.resolve(strict=True))
    args.output.write_bytes((json.dumps(output, indent=2, ensure_ascii=False) + "\n").encode("utf-8"))
