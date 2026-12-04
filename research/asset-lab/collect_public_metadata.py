"""Recapture public YouTube metadata only; never download media or mod files."""
import argparse
import concurrent.futures
import datetime
import hashlib
import html
import json
import re
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
EVIDENCE = ROOT / "docs/research/phase-2.5/evidence"


def collect(video_id):
    if not re.fullmatch(r"[A-Za-z0-9_-]{11}", video_id):
        raise ValueError("Invalid video ID")
    url = "https://www.youtube.com/watch?v=" + video_id
    record = dict(video_id=video_id,url=url,accessed_at=datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=7))).isoformat())
    try:
        request = urllib.request.Request(url, headers={"User-Agent":"LunarMod-Research/1.0"})
        with urllib.request.urlopen(request,timeout=15) as response:
            body = response.read(3_000_001)
            if len(body)>3_000_000:
                raise ValueError("Public page size limit")
        text = body.decode("utf-8")
        descriptions = re.findall(r'"shortDescription":"((?:[^"\\]|\\.)*)"',text)
        description = json.loads('"'+descriptions[0]+'"') if descriptions else ""
        dates = re.findall(r'"(?:publishDate|uploadDate)":"([^"]+)"',text)
        titles = re.findall(r"<title>(.*?)</title>",text)
        credits = "\n".join(line for line in description.splitlines() if any(token in line.lower() for token in ["mod by","share by","files by","tác giả","copyright by","nguồn mod"]))
        handles = list(dict.fromkeys(re.findall(r'https?://(?:www\.)?youtube\.com/@[^\s)]+',credits)))
        record.update(title=html.unescape(titles[0]) if titles else None,published_at=dates[0] if dates else None,authors=list(dict.fromkeys(re.findall(r'"author":"((?:[^"\\]|\\.)*)"',text))),declared_credit_handles=handles,credit_mentions_sinon="sinon" in credits.lower(),credit_mentions_dnturbo="dnturbo" in credits.lower() or "dn turbo" in credits.lower(),watch_page_sha256=hashlib.sha256(body).hexdigest(),description_sha256=hashlib.sha256(description.encode()).hexdigest(),status="VERIFIED" if titles and dates else "UNKNOWN",limitation="Chỉ xác nhận metadata/credit công bố; không xác nhận byte, quyền hoặc compatibility. Không thấy credit không chứng minh không có quan hệ.")
    except Exception as error:
        record.update(status="BLOCKED",error=str(error))
    return record


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--output",type=Path,required=True)
    args=parser.parse_args()
    output=args.output.resolve()
    if not output.is_relative_to(EVIDENCE.resolve()) or output.exists():
        raise ValueError("Use a new evidence file inside the research evidence directory")
    ids=[item["video_id"] for item in json.loads((EVIDENCE/"public-videos.json").read_text(encoding="utf-8"))]
    with concurrent.futures.ThreadPoolExecutor(max_workers=5) as executor:
        records=list(executor.map(collect,ids))
    output.write_text(json.dumps(records,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(json.dumps({"captured":len(records),"output":str(output.relative_to(ROOT))}))


if __name__=="__main__": main()
