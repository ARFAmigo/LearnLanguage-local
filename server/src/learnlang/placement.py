"""Vocabulary placement test: English word → pick its dictionary meaning (or "不認識").

All content comes from ECDICT (no model), so a test is built instantly and the meanings are exact.
Scoring: walk up from A1; a level is passed with >= PASS_MIN correct out of PER_LEVEL. The result is the
highest level passed before the first failed one (one failed level above is allowed if the next passes, which
smooths out an unlucky item).
"""

from __future__ import annotations

import random
import re
import sqlite3
from dataclasses import dataclass

from learnlang.dictionary import parse_senses
from learnlang.levels import TESTED_LEVELS

PER_LEVEL = 4
PASS_MIN = 3
_POS_OK = {"n.", "v.", "vt.", "vi.", "a.", "adj.", "adv."}
_POS_GROUP = {"n.": "n", "v.": "v", "vt.": "v", "vi.": "v", "a.": "a", "adj.": "a", "adv.": "adv"}
_BRACKET_RE = re.compile(r"[（(\[【<《].*?[）)\]】>》]")


@dataclass
class Candidate:
    word: str
    phonetic: str | None
    pos: str
    meaning: str


def _meaning(def_zh: str) -> tuple[str, str] | None:
    senses = parse_senses(def_zh)
    if not senses or senses[0].pos not in _POS_OK:
        return None
    parts = [_BRACKET_RE.sub("", m).strip() for m in senses[0].meanings]
    parts = [p for p in parts if p and not re.search(r"[A-Za-z]", p)]
    if not parts:
        return None
    text = "、".join(parts[:2])
    return (_POS_GROUP[senses[0].pos], text) if len(text) <= 14 else None


def _candidates(conn: sqlite3.Connection, level: str, rng: random.Random, n: int = 60) -> list[Candidate]:
    rows = conn.execute(
        """SELECT word, phonetic, def_zh FROM entries
           WHERE level = ? AND lemma IS NULL AND length(word) >= 3 AND word NOT GLOB '*[^a-z]*'
             AND def_zh IS NOT NULL AND frq > 0
           ORDER BY frq LIMIT 600""", (level,)).fetchall()
    rows = list(rows)
    rng.shuffle(rows)
    out = []
    for r in rows:
        m = _meaning(r["def_zh"] if isinstance(r, sqlite3.Row) else r[2])
        if m:
            out.append(Candidate(r[0], r[1], m[0], m[1]))
        if len(out) >= n:
            break
    return out


def _distinct(a: str, b: str) -> bool:
    """Two meanings are distinct when they share no 2-character chunk (avoids 預定 vs 預訂)."""
    if a == b:
        return False
    grams = lambda s: {s[i:i + 2] for i in range(len(s) - 1)} or {s}
    return not (grams(a) & grams(b))


def build_test(conn: sqlite3.Connection, rng: random.Random | None = None) -> list[dict]:
    rng = rng or random.Random()
    items, used = [], set()
    for level in TESTED_LEVELS:
        pool = _candidates(conn, level, rng)
        targets = []
        for c in pool:
            if len(targets) == PER_LEVEL:
                break
            if c.word in used:  # already shown as an option elsewhere: would leak its own answer
                continue
            distractors = []
            for o in pool:
                if o.word in used or o.word == c.word or o.pos != c.pos:
                    continue
                if all(_distinct(o.meaning, x) for x in [c.meaning] + [d.meaning for d in distractors]):
                    distractors.append(o)
                if len(distractors) == 3:
                    break
            if len(distractors) < 3:
                continue
            used |= {c.word} | {d.word for d in distractors}
            options = [c.meaning] + [d.meaning for d in distractors]
            rng.shuffle(options)
            targets.append({"level": level, "word": c.word, "phonetic": c.phonetic, "options": options,
                            "answer": options.index(c.meaning)})
        items.extend(targets)
    return items


def score(results: list[tuple[str, bool]]) -> tuple[str, dict[str, int]]:
    """results: (level, correct) per item. Returns (placed level, correct count per level)."""
    correct = {lv: 0 for lv in TESTED_LEVELS}
    for level, ok in results:
        if ok and level in correct:
            correct[level] += 1
    placed, misses = "A1", 0
    for lv in TESTED_LEVELS:
        if correct[lv] >= PASS_MIN:
            placed, misses = lv, 0
        else:
            misses += 1
            if misses == 2:
                break
    return placed, correct
