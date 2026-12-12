"""Import ECDICT (https://github.com/skywind3000/ECDICT, MIT) into a read-only SQLite file.

- Simplified Chinese translations are converted to Taiwan Traditional (OpenCC s2twp).
- Lines tagged "[网络]" (web-sourced, lower confidence) are kept apart in def_zh_web.
- A `forms` table maps inflected forms back to their lemma (decided -> decide).

Usage:
    uv run python scripts/import_ecdict.py [--csv data/raw/ecdict.csv] [--out data/dict_en.sqlite]
"""

from __future__ import annotations

import argparse
import csv
import sqlite3
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

import opencc

SERVER_DIR = Path(__file__).resolve().parent.parent
DEFAULT_CSV = SERVER_DIR / "data" / "raw" / "ecdict.csv"
DEFAULT_OUT = SERVER_DIR / "data" / "dict_en.sqlite"

# Exchange kinds that point from a lemma to one of its inflected forms.
FORM_KINDS = {"p", "d", "i", "3", "r", "t", "s"}

SCHEMA = """
CREATE TABLE entries (
    word        TEXT PRIMARY KEY,
    word_lc     TEXT NOT NULL,
    phonetic    TEXT,
    def_en      TEXT,
    def_zh      TEXT,      -- dictionary senses, Traditional Chinese, one "pos. meaning" per line
    def_zh_web  TEXT,      -- "[網路]" lines: web-sourced, lower confidence
    collins     INTEGER,
    oxford      INTEGER,
    tag         TEXT,
    bnc         INTEGER,
    frq         INTEGER,
    exchange    TEXT,
    lemma       TEXT       -- from exchange "0:" when this entry is itself an inflected form
);
CREATE INDEX idx_entries_word_lc ON entries(word_lc);

CREATE TABLE forms (
    form_lc TEXT NOT NULL,
    lemma   TEXT NOT NULL,
    kinds   TEXT NOT NULL,  -- exchange kind codes, e.g. "pd"
    PRIMARY KEY (form_lc, lemma)
);

CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT);
"""


def to_int(value: str) -> int | None:
    value = value.strip()
    return int(value) if value.isdigit() else None


def parse_exchange(raw: str) -> dict[str, str]:
    result: dict[str, str] = {}
    for part in raw.split("/"):
        kind, sep, value = part.partition(":")
        if sep and value:
            result[kind] = value
    return result


def split_translation(raw: str, cc: opencc.OpenCC) -> tuple[str, str]:
    """Return (dictionary lines, web lines), both converted to Traditional Chinese."""
    dict_lines: list[str] = []
    web_lines: list[str] = []
    for line in raw.replace("\\n", "\n").splitlines():
        line = line.strip()
        if not line:
            continue
        if line.startswith("[网络]"):
            web_lines.append(line.removeprefix("[网络]").strip())
        else:
            dict_lines.append(line)
    return cc.convert("\n".join(dict_lines)), cc.convert("\n".join(web_lines))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--csv", type=Path, default=DEFAULT_CSV)
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    args = parser.parse_args()

    if not args.csv.exists():
        print(f"找不到 {args.csv}，請先下載 ECDICT 的 ecdict.csv", file=sys.stderr)
        return 1

    tmp = args.out.with_suffix(".tmp")
    tmp.unlink(missing_ok=True)
    conn = sqlite3.connect(tmp)
    conn.executescript(SCHEMA)
    cc = opencc.OpenCC("s2twp")

    started = time.time()
    entries: list[tuple] = []
    forms: dict[tuple[str, str], set[str]] = {}

    with args.csv.open(encoding="utf-8", newline="") as f:
        for row in csv.DictReader(f):
            word = row["word"].strip()
            if not word:
                continue
            def_zh, def_zh_web = split_translation(row["translation"], cc)
            exchange = parse_exchange(row["exchange"])
            entries.append((
                word,
                word.lower(),
                row["phonetic"].strip() or None,
                row["definition"].replace("\\n", "\n").strip() or None,
                def_zh or None,
                def_zh_web or None,
                to_int(row["collins"]),
                to_int(row["oxford"]),
                row["tag"].strip() or None,
                to_int(row["bnc"]),
                to_int(row["frq"]),
                row["exchange"].strip() or None,
                exchange.get("0"),
            ))
            # lemma entry -> its inflected forms
            for kind, form in exchange.items():
                if kind in FORM_KINDS and form.lower() != word.lower():
                    forms.setdefault((form.lower(), word), set()).add(kind)
            # inflected entry -> its lemma
            if "0" in exchange:
                forms.setdefault((word.lower(), exchange["0"]), set()).update(exchange.get("1", ""))

            if len(entries) >= 50_000:
                conn.executemany("INSERT OR IGNORE INTO entries VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", entries)
                entries.clear()

    conn.executemany("INSERT OR IGNORE INTO entries VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", entries)
    conn.executemany(
        "INSERT INTO forms VALUES (?,?,?)",
        ((form_lc, lemma, "".join(sorted(kinds))) for (form_lc, lemma), kinds in forms.items()),
    )
    conn.executemany("INSERT INTO meta VALUES (?,?)", [
        ("source", "ECDICT https://github.com/skywind3000/ECDICT"),
        ("license", "MIT"),
        ("opencc", "s2twp"),
        ("imported_at", datetime.now(timezone.utc).isoformat(timespec="seconds")),
    ])
    conn.commit()
    n_entries = conn.execute("SELECT COUNT(*) FROM entries").fetchone()[0]
    n_forms = conn.execute("SELECT COUNT(*) FROM forms").fetchone()[0]
    conn.execute("VACUUM")
    conn.close()
    tmp.replace(args.out)

    size_mb = args.out.stat().st_size / 1_048_576
    print(f"完成：{n_entries:,} 個詞條、{n_forms:,} 筆詞形對應，{size_mb:.0f} MB，耗時 {time.time() - started:.0f} 秒")
    print(f"輸出：{args.out}")
    from add_levels import add_levels  # same scripts/ folder
    counts = add_levels(args.out)
    print("估計 CEFR 級別：" + "  ".join(f"{k} {counts[k]:,}" for k in sorted(counts)))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
