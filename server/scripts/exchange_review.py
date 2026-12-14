"""Export only candidate material and validate offline second opinions. Never publishes."""
import argparse
import hashlib
import json
from pathlib import Path

from learnlang import db
from learnlang.config import get_settings


def packet(rows):
    return {key: {"sha256": hashlib.sha256(raw.encode()).hexdigest(),
                  "material": json.loads(raw).get("pack") or json.loads(raw)["exercise"]}
            for key, raw in rows}


def compare(current, votes):
    if not isinstance(votes, list) or not votes:
        raise ValueError("Expected a nonempty JSON list")
    seen = set()
    for vote in votes:
        key = vote["key"]
        if key in seen or key not in current or vote["sha256"] != current[key]["sha256"]:
            raise ValueError("Unknown, repeated or changed draft")
        seen.add(key)
        if vote["decision"] not in ("pass", "hold", "reject") or not str(vote["reason"]).strip():
            raise ValueError("Missing decision or reason")
    return votes


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--limit", type=int, default=20)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--export", type=Path)
    group.add_argument("--import-review", type=Path, nargs="+")
    args = parser.parse_args()
    s = get_settings()
    conn = db.connect(s.db_path)
    rows = conn.execute("SELECT key,value_json FROM settings WHERE key GLOB ? ORDER BY updated_at,key",
                        (f"candidate:{s.default_profile}:*",)).fetchall()
    if args.export:
        with args.export.open("x", encoding="utf8") as f:
            json.dump({"request": "Check English, unique answer, distractors, evidence and Chinese explanations. "
                       "Return JSON list only. Each item must include key, sha256, decision (pass/hold/reject), reason.",
                       "drafts": packet(rows[:max(0,args.limit)])}, f, ensure_ascii=False, indent=2)
    else:
        current = packet(rows)
        reports = [compare(current, json.loads(path.read_text(encoding="utf8"))) for path in args.import_review]
        for key in sorted({vote["key"] for report in reports for vote in report}):
            opinions = [vote for group in reports for vote in group if vote["key"] == key]
            unanimous = len(opinions) == len(reports) and all(v["decision"] == "pass" for v in opinions)
            print(json.dumps(dict(key=key, status="仍需複核" if unanimous else "保留待審", reviews=opinions),
                             ensure_ascii=False))
