"""Verify evidence structure, local links and research-only change scope."""
import datetime
import hashlib
import json
import re
import subprocess
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
DOCS=ROOT/"docs/research/phase-2.5"
EXPECTED={"README","EXECUTIVE_SUMMARY","COMPETITOR_INTELLIGENCE","COMPETITOR_MATRIX","SUPPLY_CHAIN_MAP","EDRAS_CASE_STUDY","CROSS_GAME_CASE_STUDIES","TOOLCHAIN_AUDIT","ASSET_FORMAT_MATRIX","ASSET_DEPENDENCY_MODEL","ASSET_DISTRIBUTION","SKIN_PACK_ANALYSIS","AUTOMATION_FEASIBILITY","POC_REPORT","BUSINESS_AND_RISKS","EVIDENCE_INDEX","FINAL_RECOMMENDATION"}


def main():
    missing=sorted(name for name in EXPECTED if not (DOCS/(name+".md")).is_file())
    broken=[]
    for file in [*DOCS.glob("*.md"),ROOT/"research/asset-lab/README.md"]:
        for link in re.findall(r"\]\(([^)]+)\)",file.read_text(encoding="utf-8")):
            if "://" in link:
                continue
            target,_,anchor=link.partition("#")
            destination=(file.parent/target).resolve() if target else file
            if destination == DOCS/"evidence/research-checks.json":
                continue  # This verifier creates its own report after all checks pass.
            if not destination.exists():broken.append({"file":file.name,"target":link})
            elif anchor and ('id="'+anchor+'"') not in destination.read_text(encoding="utf-8"):
                broken.append({"file":file.name,"anchor":link})
    videos=json.loads((DOCS/"evidence/public-videos.json").read_text(encoding="utf-8"))
    assert len(videos)==len({item["video_id"] for item in videos})
    assert all(item.get("url") and item.get("accessed_at") and item.get("title") for item in videos)
    tests=json.loads((DOCS/"evidence/python-tests.json").read_text())
    engine=json.loads((DOCS/"evidence/engine-check.json").read_text())
    assert tests["result"]=="PASS" and engine["result"]=="PASS"
    changes=subprocess.check_output(["git","diff","--name-only","5aa40186ddb6857f4efe674539e8a73d4606def9"],cwd=ROOT,text=True).splitlines()
    changes+=subprocess.check_output(["git","ls-files","--others","--exclude-standard"],cwd=ROOT,text=True).splitlines()
    unexpected=sorted({file for file in changes if file not in {".gitignore", ".gitattributes"} and not file.startswith(("docs/research/phase-2.5/","research/asset-lab/"))})
    hashes={str(file.relative_to(DOCS)).replace("\\","/"):hashlib.sha256(file.read_bytes()).hexdigest() for file in (DOCS/"evidence").iterdir() if file.is_file() and file.name!="research-checks.json"}
    assert not missing and not broken and not unexpected,(missing,broken,unexpected)
    output=dict(checked_at=datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=7))).isoformat(),result="PASS",documents=len(EXPECTED),video_records=len(videos),missing_documents=missing,broken_local_links=broken,unexpected_changed_paths=unexpected,evidence_sha256=hashes,limitations="Chỉ kiểm tra hồ sơ, liên kết và phạm vi thay đổi; không xác thực độc lập mọi tuyên bố hoặc game compatibility.")
    (DOCS/"evidence/research-checks.json").write_text(json.dumps(output,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(json.dumps({key:output[key] for key in ["result","documents","video_records","missing_documents","broken_local_links","unexpected_changed_paths"]}))


if __name__=="__main__":main()
