"""Validate hand-written packs and load them into app.sqlite.

Usage:
    uv run python scripts/load_gold_packs.py --check     # validate only
    uv run python scripts/load_gold_packs.py             # validate, then insert (packs already loaded are skipped)
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from learnlang import db
from learnlang.dictionary import Dictionary
from learnlang.profiles import load_profile
from learnlang.repo import insert_pack
from learnlang.validate import check_pack

SERVER_DIR = Path(__file__).resolve().parent.parent
DEFAULT_SEED = SERVER_DIR / "seed" / "gold_packs_en.json"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--seed", type=Path, default=DEFAULT_SEED)
    parser.add_argument("--check", action="store_true", help="只檢查，不寫入資料庫")
    args = parser.parse_args()

    data = json.loads(args.seed.read_text(encoding="utf-8"))
    profile = load_profile(data["profile"])
    d = Dictionary()

    failed = False
    for pack in data["packs"]:
        report = check_pack(pack, profile, d)
        for n in report.notes:
            print(f"  · {n}")
        for e in report.errors:
            print(f"  ✗ {e}")
        print(f"{'✓' if report.ok else '✗'} {pack.get('slug')}：{'通過' if report.ok else '未通過'}")
        failed |= not report.ok
    if failed:
        print("有題包未通過檢查，未寫入資料庫。", file=sys.stderr)
        return 1
    if args.check:
        return 0

    conn = db.connect()
    with conn:  # one transaction for everything
        added = [p["slug"] for p in data["packs"] if insert_pack(conn, d, data["profile"], profile.lang, p)]
    counts = {t: conn.execute(f"SELECT COUNT(*) FROM {t}").fetchone()[0]
              for t in ("words", "edges", "review_items", "packs", "questions")}
    print(f"新增題包：{added or '無（都已存在）'}")
    print("資料庫現況：" + "、".join(f"{k} {v}" for k, v in counts.items()))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
