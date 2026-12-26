"""Read only object and table metadata from the authorized Nakroth 1.64.1.15 snapshot."""

import argparse
from collections import Counter
from contextlib import redirect_stderr, redirect_stdout
import hashlib
import io
import json
from pathlib import Path
import re
import struct
import subprocess

import UnityPy
import zstandard


RESOURCES = "Resources/1.64.1/"
EXTRA = "Extra/2022.V3/"
REVISION = "1.64.1.15|1823833"
SKIN_ID = 15009
MAX_FILE_BYTES = 32 * 1024 * 1024
MSES_HEADER_BYTES = 140
CATALOG_FILES = (
    RESOURCES + "filelist.json",
    RESOURCES + "Android.manifest",
    RESOURCES + "apollo_reslist.flist",
    RESOURCES + "filelistcheck.res",
    RESOURCES + "assetbundle/skill_commoneffect4.assetbundle.manifest",
    RESOURCES + "Config/LocalizedPrefab.txt",
    EXTRA + "CurrentDLCFilesName.txt",
    EXTRA + "LastDLCFilesName.txt",
    EXTRA + "dlc_crclist.txt",
)
BANK_FILES = (
    "Hero_HanXin_Skin_15009_SFX.bnk",
    *(f"{locale}/Hero_HanXin_Skin_15009_{role}.bnk"
      for locale in ("Vietnamese", "English(US)") for role in ("VO", "Show")),
)
TABLE_FILES = (
    "Actor/BattleEffect.bytes", "Huanhua/ResSkinExclusiveBattleEffectCfg.bytes", "Motion/ResSkinMotionBaseCfg.bytes",
    "Sound/ACHeroBank.bytes", "Sound/BattleBank.bytes", "Sound/LobbyBank.bytes",
)
DLC_CATALOG_TABLES = (
    "DLCConfig", "DLCConfigRegion", "DLCConfigMajorType", "DLCDisplayConfig",
    "DLCDisplayConfigRegion", "DLCTimingConfig", "DeviceDLCConfig", "DownloadPackageConfig",
)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def read_file(root, relative):
    original = root / relative
    path = original.resolve(strict=True)
    if original.is_symlink() or not path.is_relative_to(root) or not path.is_file():
        raise ValueError(f"Unsafe sample path: {relative}")
    with path.open("rb") as stream:
        raw = stream.read(MAX_FILE_BYTES + 1)
    if not raw or len(raw) > MAX_FILE_BYTES:
        raise ValueError(f"Sample outside size limit: {relative}")
    return raw


def short_id(label):
    result = 2166136261
    for value in label.lower().encode("ascii"):
        result = ((result * 16777619) & 0xFFFFFFFF) ^ value
    return result


def event_actions(payload):
    count = 0
    for n, value in enumerate(payload[:5], 1):
        count = (count << 7) | (value & 0x7F)
        if value < 0x80:
            if n + count * 4 != len(payload):
                raise ValueError("Invalid Wwise Event action list size")
            return [item[0] for item in struct.iter_unpack("<I", payload[n:])]
    raise ValueError("Invalid Wwise Event action list header")


def bank_index(raw, event_names):
    data = io.BytesIO(raw)
    chunks = {}
    while data.tell() < len(raw):
        tag, size = struct.unpack("<4sI", data.read(8))
        offset = data.tell()
        if tag in chunks or offset + size > len(raw):
            raise ValueError("Invalid Wwise section framing")
        chunks[tag] = (offset, size)
        data.seek(size, io.SEEK_CUR)
    if next(iter(chunks), None) != b"BKHD" or chunks[b"BKHD"][1] < 8:
        raise ValueError("Missing Wwise header")
    version, bank_id = struct.unpack_from("<II", raw, chunks[b"BKHD"][0])
    if version != 135:
        raise ValueError(f"Unsupported Wwise version: {version}")
    offset, size = chunks[b"HIRC"]
    index = io.BytesIO(raw[offset:offset + size])
    (count,) = struct.unpack("<I", index.read(4))
    if count > (size - 4) // 9:
        raise ValueError("Invalid Wwise object count")
    objects = {}
    for _ in range(count):
        kind, item_size, object_id = struct.unpack("<BII", index.read(9))
        if item_size < 4 or index.tell() + item_size - 4 > size or object_id in objects:
            raise ValueError("Invalid or duplicate Wwise object")
        objects[object_id] = (kind, index.read(item_size - 4))
    if index.tell() != size:
        raise ValueError("Trailing Wwise object bytes")
    media_sizes = {}
    if b"DIDX" in chunks:
        offset, index_size = chunks[b"DIDX"]
        data_size = chunks[b"DATA"][1]
        for media_id, start, length in struct.iter_unpack("<III", raw[offset:offset + index_size]):
            if media_id in media_sizes or length == 0 or start + length > data_size:
                raise ValueError("Invalid Wwise media index")
            media_sizes[media_id] = length

    matched = []
    for name in event_names:
        event_id = short_id(name)
        kind, payload = objects.get(event_id, (None, b""))
        if kind != 4:
            continue
        links = []
        for action_id in event_actions(payload):
            action_kind, action = objects.get(action_id, (None, b""))
            link = {"actionId": action_id, "actionPresent": action_kind == 3}
            if action_kind == 3 and len(action) >= 7:
                action_type, target, flags = struct.unpack_from("<HIB", action)
                target_kind, sound = objects.get(target, (None, b""))
                link.update(actionType=action_type, targetId=target, targetHircType=target_kind)
                # Wwise v135 play action with a direct, non-bus Sound target.
                if action_type >> 8 == 4 and flags & 1 == 0 and target_kind == 2 and len(sound) >= 14:
                    plugin, stream_type, media_id, memory_size, _ = struct.unpack_from("<IBIIB", sound)
                    if plugin & 0xF == 1:
                        link.update(mediaId=media_id, streamType=stream_type,
                                    embeddedIndexMatch=stream_type == 0 and media_sizes.get(media_id) == memory_size)
            links.append(link)
        matched.append({"name": name, "shortId": event_id, "actions": links})
    return {
        "version": version, "bankId": bank_id,
        "chunks": {tag.decode("ascii"): length for tag, (_, length) in chunks.items()},
        "hircObjectCount": count, "hircEventCount": sum(kind == 4 for kind, _ in objects.values()),
        "embeddedMediaIndexCount": len(media_sizes), "matchedEvents": matched,
    }


def unwrap_databin(raw, decoder):
    if raw.startswith(b"\x22\x4a\x00\xef"):
        expected, = struct.unpack_from("<I", raw, 4)
        if not 0 < expected <= MAX_FILE_BYTES:
            raise ValueError("Invalid Databin decoded size")
        data = decoder.decompress(raw[8:], max_output_size=expected)
        if len(data) != expected:
            raise ValueError("Wrong Databin decoded size")
        return data
    return raw


def table_index(raw, path, decoder):
    data = unwrap_databin(raw, decoder)
    if (len(data) < MSES_HEADER_BYTES or data[:8] != b"MSES\x07\x00\x00\x00"
            or struct.unpack_from("<I", data, 132)[0] != MSES_HEADER_BYTES):
        raise ValueError(f"Unsupported Databin: {path}")
    count, = struct.unpack_from("<I", data, 12)
    rows = io.BytesIO(data[MSES_HEADER_BYTES:])
    payload_size = len(data) - MSES_HEADER_BYTES
    if count > payload_size // 8:
        raise ValueError("Invalid Databin row count")
    bank_table = path.endswith("Bank.bytes")
    components = Counter()
    selected = []
    for _ in range(count):
        size, = struct.unpack("<I", rows.read(4))
        if size < 4 or size > payload_size - rows.tell():
            raise ValueError("Invalid Databin row size")
        row = rows.read(size)
        key, = struct.unpack_from("<I", row)
        if bank_table:
            parts, = struct.unpack_from("<I", row, 4)
            components[str(parts)] += 1
            if parts == 1 and len(row) >= 35 and struct.unpack_from("<I", row, 9)[0] == SKIN_ID:
                length, = struct.unpack_from("<I", row, 31)
                if not 2 <= length <= len(row) - 35 or row[34 + length] != 0:
                    raise ValueError("Invalid verified Databin bank label field")
                selected.append({"rowKey": key, "label": row[35:34 + length].decode("utf-8")})
        elif path.endswith("ResSkinExclusiveBattleEffectCfg.bytes") and key == SKIN_ID:
            selected.append({"rowKey": key, "rowBytes": size})
    if rows.tell() != payload_size:
        raise ValueError("Trailing Databin bytes")
    return {"rows": count, "componentCounts": dict(sorted(components.items())), "observedSkinRows": selected}


def unity_index(raw, keys):
    try:
        with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            env = UnityPy.load(raw)
            entries = []
            for record in env.objects:
                if record.type.name != "AssetBundle":
                    continue
                for address, entry in record.read().m_Container:
                    if address not in keys:
                        continue
                    pointer = entry.asset
                    item = {"address": address, "serializedFile": pointer.assetsfile.name,
                            "fileId": pointer.file_id, "pathId": pointer.path_id}
                    if pointer.file_id == 0 and pointer.path_id in pointer.assetsfile.objects:
                        item["objectType"] = pointer.deref().type.name
                    entries.append(item)
            return {"status": "READABLE" if env.objects else "NO_SERIALIZED_OBJECTS",
                    "containerKeyCount": len(env.container), "exactEntries": entries}
    except Exception as error:
        message = str(error).lower()
        protected = any(term in message for term in ("encrypted", "no key", "decryption"))
        return {"status": "PROTECTED" if protected else "UNSUPPORTED"}


def catalog_index(path, data, keys):
    result = {"exactLogicalKeys": []}
    if path.endswith("filelist.json"):
        result["declaredVersions"] = sorted({item["ver"] for item in json.loads(data)["filelist"]})
    elif path.endswith("FilesName.txt"):
        lines = data.decode("utf-8-sig").splitlines()
        result.update(revision=lines[0], itemCount=len(lines) - 1, numericItems=all(line.isdecimal() for line in lines))
    elif path.endswith("dlc_crclist.txt"):
        lines = data.decode("utf-8-sig").splitlines()
        result.update(itemCount=len(lines), numericPairs=all(re.fullmatch(r"-?\d+@\d+", line) for line in lines))
    elif path.endswith(".manifest"):
        lines = data.decode("utf-8-sig").splitlines()
        result["linkedBundles"] = [line.strip().split("Name: ", 1)[1] for line in lines if line.strip().startswith("Name: ")]
        assets = {line.split("- ", 1)[1] for line in lines if line.lstrip().startswith("- ")}
        result["exactLogicalKeys"] = sorted(assets & keys)
    elif data.startswith(b"\x22\x4a\x67"):
        result["status"] = "PROTECTED_MARKER"
    else:
        result["status"] = "OPAQUE_NO_OBJECT_SCHEMA"
    return result


def inspect(root, graph, dictionary):
    marker = read_file(root, RESOURCES + "version.txt")
    if marker.decode("ascii").strip() != REVISION or graph["version"] != REVISION.split("|")[0] or graph["skinId"] != SKIN_ID:
        raise ValueError("Inputs are not the requested Nakroth revision")
    keys = {node["key"]["logicalPath"] for node in graph["nodes"]
            if node["key"]["kind"] in {"PREFAB", "SKILL_EFFECT", "RESOURCE_REFERENCE"}}
    events = sorted({node["key"]["logicalPath"] for node in graph["nodes"] if node["key"]["kind"] == "SOUND_EVENT"})
    decoder = zstandard.ZstdDecompressor(dict_data=zstandard.ZstdCompressionDict(dictionary))

    def entries(paths, parser):
        result = []
        for path in paths:
            data = read_file(root, path)
            result.append({"path": path, "bytes": len(data), "sha256": digest(data), **parser(path, data)})
        return result

    low_bundles = [f"{EXTRA}assetbundle/{part}/skin/15010_hanxin_{part}{suffix}.assetbundle"
                   for part in ("battle", "show") for suffix in ("_low", "_low_raw_h", "_low_raw_mat")]
    tables = entries([RESOURCES + "Databin/Client/" + name for name in TABLE_FILES],
                     lambda path, data: table_index(data, path, decoder))
    banks = entries([EXTRA + "Sound_DLC/Android/" + name for name in BANK_FILES],
                    lambda _, data: bank_index(data, events))
    labels = {row["label"] for table in tables for row in table["observedSkinRows"] if "label" in row}
    for bank in banks:
        label = Path(bank["path"]).stem
        bank["matchesTypedBankLabelAndId"] = label in labels and short_id(label) == bank["bankId"]

    return {
        "schemaVersion": 1, "skinId": SKIN_ID, "marker": REVISION, "markerSha256": digest(marker),
        "unityPyVersion": UnityPy.__version__, "zstandardVersion": zstandard.__version__,
        "logicalGraphicsKeyCount": len(keys), "queriedAudioEvents": events, "tables": tables, "banks": banks,
        "catalogFiles": entries(CATALOG_FILES, lambda path, data: catalog_index(path, data, keys)),
        "unityCandidates": entries(
            [RESOURCES + "Android", RESOURCES + "assetbundle/resourceverificationinfosetall.assetbundle", *low_bundles],
            lambda _, data: unity_index(data, keys),
        ),
    }


def inspect_catalog_followup(root, graph, dictionary, unity_tool):
    marker = read_file(root, RESOURCES + "version.txt")
    if marker.decode("ascii").strip() != REVISION or graph["version"] != REVISION.split("|")[0] or graph["skinId"] != SKIN_ID:
        raise ValueError("Inputs are not the requested Nakroth revision")
    keys = {node["key"]["logicalPath"] for node in graph["nodes"]
            if node["key"]["kind"] in {"PREFAB", "SKILL_EFFECT", "RESOURCE_REFERENCE"}}
    decoder = zstandard.ZstdDecompressor(dict_data=zstandard.ZstdCompressionDict(dictionary))
    rows = []
    for name in DLC_CATALOG_TABLES:
        path = RESOURCES + f"Databin/Client/Global/{name}.bytes"
        raw = read_file(root, path)
        row = {"path": path, "sha256": digest(raw), "bytes": len(raw)}
        if raw.startswith(b"\x22\x4a\x67"):
            row["status"] = "PROTECTED_MARKER"
        else:
            decoded = unwrap_databin(raw, decoder)
            table = table_index(decoded, path, decoder)
            row.update(status="MSES_FRAMING_VERIFIED", rowCount=table["rows"],
                       literalKeyHits=sorted(key for key in keys if key.encode("utf-8") in decoded))
        rows.append(row)

    containers = [
        probe_unity_archive(root, path, keys, unity_tool) for path in (
            RESOURCES + "Android", RESOURCES + "assetbundle/resourceverificationinfosetall.assetbundle",
            RESOURCES + "assetbundle/prefab_hero/componentinfos.assetbundle",
        )
    ]
    return {
        "schemaVersion": 1, "marker": REVISION, "markerSha256": digest(marker),
        "logicalGraphicsKeyCount": len(keys), "unityPyVersion": UnityPy.__version__,
        "zstandardVersion": zstandard.__version__,
        "unityDataToolSha256": digest(unity_tool.read_bytes()) if unity_tool is not None else None,
        "tables": rows, "containers": containers,
    }


def probe_unity_archive(root, path, keys, unity_tool=None):
    raw = read_file(root, path)
    row = {"path": path, "sha256": digest(raw), "bytes": len(raw), **unity_index(raw, keys)}
    if unity_tool is not None:
        result = subprocess.run([str(unity_tool), "archive", "list", str(root / path)], capture_output=True,
                                timeout=60, check=False)
        message = (result.stdout + result.stderr).lower()
        if b"overflowexception" in message:
            status = "METADATA_OVERFLOW"
        elif b"beyond the end of the stream" in message:
            status = "METADATA_TRUNCATED_OR_UNSUPPORTED"
        else:
            status = "LISTED" if result.returncode == 0 else "UNSUPPORTED"
        row["unityDataTool"] = {"exitCode": result.returncode, "status": status}
    return row


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("--graph", required=True, type=Path)
    parser.add_argument("--dictionary", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--catalog-followup", action="store_true")
    parser.add_argument("--unity-data-tool", type=Path)
    args = parser.parse_args()
    root = args.snapshot.resolve(strict=True)
    if args.output.resolve().is_relative_to(root):
        parser.error("Choose an evidence destination outside the snapshot")
    graph_json = args.graph.read_text(encoding="utf-8")
    graph, = json.loads(graph_json)["graphs"]
    if args.catalog_followup:
        unity_tool = args.unity_data_tool.resolve(strict=True) if args.unity_data_tool else None
        report = inspect_catalog_followup(root, graph, args.dictionary.read_bytes(), unity_tool)
    else:
        report = inspect(root, graph, args.dictionary.read_bytes())
    report["sourceGraphSha256"] = digest(graph_json.encode("utf-8"))
    args.output.write_bytes((json.dumps(report, ensure_ascii=False, indent=2) + "\n").encode("utf-8"))
