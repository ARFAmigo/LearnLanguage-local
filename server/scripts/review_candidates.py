"""Inspect staged question packs. Publish only explicitly reviewed immutable drafts."""
import argparse
import json
import sqlite3
from datetime import datetime

from learnlang import db, repo, refill
from learnlang.config import get_settings
from learnlang.dictionary import Dictionary


def resolve(conn, dictionary, profile, key, raw, approve, directory=None):
    with conn:
        if not conn.execute("DELETE FROM settings WHERE key=? AND value_json=?", (key, raw)).rowcount:
            raise ValueError("Candidate changed or already resolved")
        token = key.split(":")[-1]
        conn.execute("INSERT INTO settings(key,value_json,updated_at) VALUES (?,?,?)",
                     (f"resolved:{profile}:{token}", json.dumps(approve), db.now_iso()))
        if approve:
            candidate = json.loads(raw)
            if "exercise" in candidate:
                refill.publish(conn, profile, candidate["exercise"], directory, candidate["model"])
                return
            if not repo.insert_pack(conn, dictionary, profile, "en", candidate["pack"],
                                    source="llm", model=candidate["model"]):
                raise ValueError("Duplicate slug")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--limit", type=int, default=10)
    parser.add_argument("--approve", nargs="+", default=[])
    parser.add_argument("--reject", nargs="+", default=[])
    args = parser.parse_args()
    settings = get_settings()
    profile = settings.default_profile
    conn = db.connect(settings.db_path)
    rows = conn.execute("SELECT key,value_json FROM settings WHERE key GLOB ? ORDER BY (key LIKE 'candidate:%:set%') DESC,updated_at,key",
                        (f"candidate:{profile}:*",)).fetchall()
    print("待審", len(rows))
    if not args.approve and not args.reject:
        for key, raw in rows[:args.limit]:
            print(key, raw)
        return
    selected = set(args.approve + args.reject)
    if selected - {r[0] for r in rows} or set(args.approve) & set(args.reject):
        parser.error("Unknown or conflicting keys")
    backup = str(settings.db_path) + datetime.now().strftime(".bak-%Y%m%d-%H%M%S-%f-review")
    with sqlite3.connect(backup) as dest:
        conn.backup(dest)
    dictionary = Dictionary(settings.dict_en_path)
    for key, raw in rows:
        if key in selected:
            resolve(conn, dictionary, profile, key, raw, key in args.approve, settings.db_path.parent/"audio")
            print(key, "已發布" if key in args.approve else "退件")


if __name__ == "__main__":
    main()
