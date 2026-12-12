"""Read-only lookups against the imported ECDICT database (dict_en.sqlite).

CLI:
    uv run python -m learnlang.dictionary decided invoice postpone
"""

from __future__ import annotations

import re
import sqlite3
import sys
from dataclasses import dataclass, field
from pathlib import Path

DEFAULT_DICT = Path(__file__).resolve().parents[2] / "data" / "dict_en.sqlite"

EXCHANGE_LABELS = {
    "p": "過去式",
    "d": "過去分詞",
    "i": "現在分詞",
    "3": "第三人稱單數",
    "r": "比較級",
    "t": "最高級",
    "s": "複數",
}

_POS_RE = re.compile(r"^([a-z]+\.)\s*(.*)$")
_MEANING_SPLIT_RE = re.compile(r"[；;]|, ")


@dataclass
class Sense:
    pos: str | None
    meanings: list[str]


@dataclass
class Entry:
    word: str
    phonetic: str | None
    senses: list[Sense]
    web_meanings: list[str]
    def_en: str | None
    collins: int | None
    oxford: bool
    tags: list[str]
    frq: int | None
    forms: dict[str, str] = field(default_factory=dict)


@dataclass
class LookupResult:
    query: str
    lemma: Entry | None  # the base form, which is what a word node is built on
    as_written: Entry | None  # the query's own entry when it differs (e.g. "decided" a. 確定的)


def parse_senses(def_zh: str | None) -> list[Sense]:
    senses = []
    for line in (def_zh or "").splitlines():
        m = _POS_RE.match(line.strip())
        pos, text = (m.group(1), m.group(2)) if m else (None, line.strip())
        meanings = [s.strip() for s in _MEANING_SPLIT_RE.split(text) if s.strip()]
        if meanings:
            senses.append(Sense(pos, meanings))
    return senses


class Dictionary:
    def __init__(self, path: Path = DEFAULT_DICT):
        if not path.exists():
            raise FileNotFoundError(f"{path} 不存在，請先執行 scripts/import_ecdict.py")
        self.conn = sqlite3.connect(f"file:{path}?mode=ro", uri=True, check_same_thread=False)
        self.conn.row_factory = sqlite3.Row

    def _entry(self, word: str) -> Entry | None:
        rows = self.conn.execute(
            "SELECT * FROM entries WHERE word_lc = ? ORDER BY word = ? DESC, frq IS NULL, frq LIMIT 1",
            (word.lower(), word),
        ).fetchall()
        if not rows:
            return None
        r = rows[0]
        forms = {}
        for part in (r["exchange"] or "").split("/"):
            kind, _, value = part.partition(":")
            if kind in EXCHANGE_LABELS and value:
                forms[EXCHANGE_LABELS[kind]] = value
        return Entry(
            word=r["word"],
            phonetic=r["phonetic"],
            senses=parse_senses(r["def_zh"]),
            web_meanings=[s for s in (r["def_zh_web"] or "").splitlines() if s],
            def_en=r["def_en"],
            collins=r["collins"],
            oxford=bool(r["oxford"]),
            tags=(r["tag"] or "").split(),
            frq=r["frq"],
            forms=forms,
        )

    def lemma_of(self, word: str) -> str | None:
        row = self.conn.execute("SELECT lemma FROM entries WHERE word_lc = ? AND lemma IS NOT NULL", (word.lower(),)).fetchone()
        if row:
            return row["lemma"]
        row = self.conn.execute(
            """SELECT f.lemma FROM forms f LEFT JOIN entries e ON e.word = f.lemma
               WHERE f.form_lc = ? ORDER BY e.frq IS NULL, e.frq LIMIT 1""",
            (word.lower(),),
        ).fetchone()
        return row["lemma"] if row else None

    def lookup(self, word: str) -> LookupResult:
        word = word.strip()
        own = self._entry(word)
        lemma_word = self.lemma_of(word)
        if lemma_word and lemma_word.lower() != word.lower():
            return LookupResult(word, self._entry(lemma_word), own)
        return LookupResult(word, own, None)


def _print_entry(e: Entry, indent: str = "") -> None:
    stars = "★" * (e.collins or 0)
    flags = " ".join(filter(None, [stars, "牛津3000" if e.oxford else "", " ".join(e.tags)]))
    print(f"{indent}{e.word}  /{e.phonetic or '-'}/  {flags}")
    for s in e.senses:
        print(f"{indent}  {s.pos or '  '} {'；'.join(s.meanings)}")
    if e.forms:
        print(f"{indent}  詞形：" + "、".join(f"{k} {v}" for k, v in e.forms.items()))
    if e.web_meanings:
        print(f"{indent}  [網路，僅供參考] {'；'.join(e.web_meanings)}")


def main(argv: list[str]) -> int:
    d = Dictionary()
    for word in argv:
        r = d.lookup(word)
        print(f"── {word} " + "─" * 30)
        if not r.lemma:
            print("  查無此字（之後交給模型補，標 🤖）")
            continue
        if r.as_written:
            print(f"  原形：{r.lemma.word}")
        _print_entry(r.lemma, "  ")
        if r.as_written:
            print("  本身也有獨立詞條：")
            _print_entry(r.as_written, "    ")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
