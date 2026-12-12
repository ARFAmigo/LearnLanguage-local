"""Add/refresh the estimated CEFR level column in data/dict_en.sqlite (run after import_ecdict.py)."""

import sqlite3
import sys
from collections import Counter
from pathlib import Path

from learnlang.levels import estimate_level

DICT = Path(__file__).resolve().parent.parent / "data" / "dict_en.sqlite"


def add_levels(path: Path = DICT) -> Counter:
    conn = sqlite3.connect(path)
    cols = [r[1] for r in conn.execute("PRAGMA table_info(entries)")]
    if "level" not in cols:
        conn.execute("ALTER TABLE entries ADD COLUMN level TEXT")
    rows = conn.execute("SELECT word, tag, frq, oxford, collins FROM entries WHERE lemma IS NULL").fetchall()
    updates = [(estimate_level(t, f, bool(o), c), w) for w, t, f, o, c in rows]
    conn.executemany("UPDATE entries SET level = ? WHERE word = ?", updates)
    conn.execute("CREATE INDEX IF NOT EXISTS idx_entries_level ON entries(level)")
    conn.commit()
    conn.close()
    return Counter(level for level, _ in updates if level)


if __name__ == "__main__":
    counts = add_levels(Path(sys.argv[1]) if len(sys.argv) > 1 else DICT)
    print("  ".join(f"{k}: {counts[k]}" for k in sorted(counts)))
