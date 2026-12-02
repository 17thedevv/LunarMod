#!/usr/bin/env python3
"""Build deterministic synthetic LunarMod package fixtures; no third-party assets."""
import hashlib
import json
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VALID = ROOT / "fixtures" / "valid"
INVALID = ROOT / "fixtures" / "invalid"
ASSETS = {
    "resources/blue.texture": b"synthetic-texture-blue-v1\n",
    "resources/blue.material": b"synthetic-material-blue-v1\n",
}


def resource(identifier, path, kind, content, dependencies):
    return {"id": identifier, "path": path, "type": kind, "sizeBytes": len(content),
            "sha256": hashlib.sha256(content).hexdigest(), "dependencies": dependencies}


def manifest(schema=1, resources=None):
    return {
        "packageId": "synthetic.blue",
        "schemaVersion": schema,
        "packageVersion": "1.0.0",
        "targetId": "sandbox-demo",
        "compatibleTargetVersions": ["1.0.0"],
        "minimumAndroidApi": 23,
        "resources": resources or [
            resource("texture-blue", "resources/blue.texture", "TEXTURE", ASSETS["resources/blue.texture"], []),
            resource("material-blue", "resources/blue.material", "MATERIAL", ASSETS["resources/blue.material"], ["texture-blue"]),
        ],
        "provenance": {"creator": "LunarMod fixture generator", "owner": "LunarMod project",
                       "sourceUri": "https://example.invalid/synthetic", "authorizationRef": "self-created-fixture"},
        "license": {"spdxId": "CC0-1.0", "termsUri": "https://creativecommons.org/publicdomain/zero/1.0/"},
    }


def write(path, doc, assets):
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("manifest.json", json.dumps(doc, separators=(",", ":"), sort_keys=True))
        for name, content in assets.items():
            archive.writestr(name, content)


def main():
    write(VALID / "synthetic-valid.lmpkg", manifest(), ASSETS)
    write(INVALID / "invalid-manifest.lmpkg", {"packageId": "broken"}, ASSETS)
    write(INVALID / "unsupported-schema.lmpkg", manifest(schema=99), ASSETS)
    wrong = manifest()
    wrong["resources"][0]["sha256"] = "0" * 64
    write(INVALID / "incorrect-checksum.lmpkg", wrong, ASSETS)
    traversal = manifest()
    traversal["resources"][0]["path"] = "resources/../../escape.txt"
    write(INVALID / "path-traversal.lmpkg", traversal,
          {"resources/../../escape.txt": ASSETS["resources/blue.texture"], "resources/blue.material": ASSETS["resources/blue.material"]})
    missing = manifest()
    missing["resources"][1]["dependencies"] = ["missing-id"]
    write(INVALID / "missing-dependency.lmpkg", missing, ASSETS)
    missing_entry = manifest()
    write(INVALID / "missing-resource.lmpkg", missing_entry, {"resources/blue.texture": ASSETS["resources/blue.texture"]})


if __name__ == "__main__":
    main()
