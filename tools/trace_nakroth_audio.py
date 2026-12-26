"""Trace Wwise v135 playback metadata without exporting audio."""

import argparse
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET

from inspect_nakroth_dependencies import EXTRA, RESOURCES, REVISION, digest, read_file


WWISER_COMMIT = "9412b38be555cc16c37e455f8393539de4013548"
INIT_BANKS = (RESOURCES + "Sound/Android/Init.bnk", EXTRA + "Sound_DLC/Android/Init.bnk")


def number(node, name):
    field = node.find(f"./field[@name='{name}']")
    if field is None:
        raise ValueError(f"Missing {name} in {node.get('name')}")
    return int(field.attrib["value"])


def values(node, path):
    return [int(field.attrib["value"]) for field in node.findall(path)]


def hirc_objects(document):
    items = document.findall("./object[@name='HircChunk']/list/object")
    by_id = {number(obj, "ulID"): obj for obj in items}
    if len(by_id) != len(items):
        raise ValueError("Duplicate scoped HIRC object ID")
    return by_id


def local_media(document):
    entries = document.findall("./object[@name='MediaIndex']/list/object[@name='MediaHeader']")
    result = {number(item, "id"): number(item, "uSize") for item in entries}
    if len(result) != len(entries):
        raise ValueError("Duplicate DIDX media ID")
    return result


def playback_node(object_id, objects, media):
    node = {"objectId": object_id}
    obj = objects.get(object_id)
    children = []
    if obj is None:
        return {**node, "status": "ABSENT_IN_BANK"}, children
    kind = obj.attrib["name"]
    node["type"] = kind
    if kind == "CAkRanSeqCntr":
        declared = values(obj, ".//object[@name='Children']/field[@name='ulChildID']")
        playlist = values(obj, ".//list[@name='pItems']/object/field[@name='ulPlayID']")
        node.update(declaredChildren=declared, playlist=playlist)
        if not playlist or set(playlist) != set(declared):
            node["status"] = "PLAYLIST_SCOPE_UNVERIFIED"
        return node, sorted(set(declared) | set(playlist))
    if kind == "CAkSwitchCntr":
        section = obj.find("./object[@name='SwitchCntrInitialValues']")
        declared = values(section, "./object[@name='Children']/field[@name='ulChildID']")
        mappings = [
            {"valueId": number(item, "ulSwitchID"),
             "children": values(item, "./object[@name='NodeList']/field[@name='NodeID']")}
            for item in section.findall("./list[@name='SwitchList']/object")
        ]
        children = sorted({child for item in mappings for child in item["children"]})
        default = number(section, "ulDefaultSwitch")
        node.update(groupType=number(section, "eGroupType"), groupId=number(section, "ulGroupID"),
                    defaultValue=default, declaredChildren=declared, mappings=mappings)
        if set(children) != set(declared) or sum(item["valueId"] == default for item in mappings) != 1:
            node["status"] = "SWITCH_SCOPE_UNVERIFIED"
        return node, sorted(set(children) | set(declared))
    if kind != "CAkSound":
        return {**node, "status": "OBJECT_TYPE_UNSUPPORTED"}, children

    source = obj.find(".//object[@name='AkBankSourceData']")
    media_info = source.find("./object[@name='AkMediaInformation']")
    plugin = number(source, "ulPluginID")
    media_id = number(media_info, "sourceID")
    size = number(media_info, "uInMemoryMediaSize")
    stream = number(source, "StreamType")
    if plugin == 0x00650002 and size == 0:
        return {**node, "pluginId": plugin, "status": "GENERATED_SILENCE"}, children
    node.update(pluginId=plugin, mediaId=media_id, streamType=stream, memorySize=size)
    if plugin & 15 == 1 and stream == 0 and size > 0 and media.get(media_id) == size:
        return {**node, "status": "EMBEDDED_MEDIA_VERIFIED"}, children
    return {**node, "status": "MEDIA_UNVERIFIED"}, children


def playback_tree(object_id, objects, media):
    resolved = {}
    visiting = set()
    cycles = set()

    def walk(current):
        if current in visiting:
            cycles.add(current)
            return
        if current in resolved:
            return
        if len(visiting) >= 100:
            raise ValueError("HIRC graph exceeds supported traversal depth")
        node, children = playback_node(current, objects, media)
        resolved[current] = node
        visiting.add(current)
        for child in children:
            walk(child)
        visiting.remove(current)

    walk(object_id)
    for current in cycles:
        resolved[current]["status"] = "CYCLE"
    return list(resolved.values())


def trace_bank(document, previous, init_groups):
    objects = hirc_objects(document)
    media = local_media(document)
    header = document.find("./object[@name='BankHeader']/object[@name='AkBankHeader']")
    if number(header, "dwSoundBankID") != previous["bankId"] or len(media) != previous["embeddedMediaIndexCount"]:
        raise ValueError("Wwiser disagrees with independent bank index")

    events = []
    for event in previous["matchedEvents"]:
        target = objects[event["shortId"]]
        action_ids = values(target, ".//list[@name='actions']/object/field[@name='ulActionID']")
        if target.attrib["name"] != "CAkEvent" or action_ids != [link["actionId"] for link in event["actions"]]:
            raise ValueError("Wwiser disagrees with independent Event action list")
        traced = []
        for action_id, previous_link in zip(action_ids, event["actions"], strict=True):
            action = objects[action_id]
            kind = action.attrib["name"]
            action_values = action.find("./object[@name='ActionInitialValues']")
            if (number(action, "ulActionType") != previous_link.get("actionType")
                    or number(action_values, "idExt") != previous_link.get("targetId")):
                raise ValueError("Wwiser disagrees with independent Action target index")
            row = {"actionId": action_id, "type": kind}
            if kind == "CAkActionPlay":
                target_id = number(action_values, "idExt")
                row.update(targetId=target_id, nodes=playback_tree(target_id, objects, media))
                for node in row["nodes"]:
                    if node.get("type") == "CAkSwitchCntr" and node["groupType"] == 1:
                        node["declaredInInit"] = [path for path, groups in init_groups.items() if node["groupId"] in groups]
            elif kind == "CAkActionSetState":
                settings = action_values.find("./object[@name='StateActionParams']")
                group = number(settings, "ulStateGroupID")
                row.update(stateGroupId=group, stateValueId=number(settings, "ulTargetStateID"),
                           declaredInInit=[path for path, groups in init_groups.items() if group in groups])
            else:
                row["status"] = "ACTION_UNSUPPORTED"
            traced.append(row)
        events.append({"event": event["name"], "shortId": event["shortId"], "actions": traced})
    return events


def load_dump(wwiser, path, work):
    subprocess.run([sys.executable, str(wwiser / "wwiser.py"), "-d", "xml", "-dn", "bank", str(path)],
                   cwd=work, capture_output=True, check=True)
    dump = work / "bank.xml"
    document = ET.parse(dump).getroot()
    dump.unlink()
    if document.get("version") != "135" or document.get("filename") != path.name or document.findall(".//error"):
        raise ValueError("Wwiser did not produce a complete v135 metadata dump")
    return document


def inspect(snapshot, wwiser, audit):
    marker = read_file(snapshot, RESOURCES + "version.txt")
    if marker.decode("ascii").strip() != REVISION or digest(marker) != audit["markerSha256"]:
        raise ValueError("Snapshot marker disagrees with the source audit")
    revision = subprocess.check_output(["git", "-C", str(wwiser), "rev-parse", "HEAD"], text=True).strip()
    if revision != WWISER_COMMIT:
        raise ValueError(f"Expected Wwiser {WWISER_COMMIT}, found {revision}")
    init, traces = {}, []
    with TemporaryDirectory() as temp:
        work = Path(temp)
        for path in INIT_BANKS:
            raw = read_file(snapshot, path)
            document = load_dump(wwiser, snapshot / path, work)
            groups = sorted({number(node, "ulStateGroupID") for node in document.findall(
                "./object[@name='GlobalSettingsChunk']//object[@name='AkStateGroup']",
            )})
            if not groups:
                raise ValueError(f"No declared state groups found in {path}")
            init[path] = {"sha256": digest(raw), "groups": groups}
        for bank in audit["banks"]:
            if not bank["matchedEvents"]:
                continue
            path = bank["path"]
            if digest(read_file(snapshot, path)) != bank["sha256"]:
                raise ValueError(f"Bank hash disagrees with the source audit: {path}")
            document = load_dump(wwiser, snapshot / path, work)
            traces.append({"path": path, "sha256": bank["sha256"],
                           "events": trace_bank(document, bank, {key: item["groups"] for key, item in init.items()})})
    return {"schemaVersion": 1, "marker": REVISION, "markerSha256": audit["markerSha256"],
            "wwiserCommit": revision, "initBanks": init, "traces": traces}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("--wwiser", required=True, type=Path)
    parser.add_argument("--audit", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    snapshot = args.snapshot.resolve(strict=True)
    if args.output.resolve().is_relative_to(snapshot):
        parser.error("Choose an evidence destination outside the snapshot")
    report = inspect(snapshot, args.wwiser.resolve(strict=True), json.loads(args.audit.read_bytes()))
    args.output.write_bytes((json.dumps(report, indent=2) + "\n").encode("utf-8"))
