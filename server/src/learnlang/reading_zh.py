"""Chinese for Part 6/7 passages, questions and options (#25).

The phone sends the English it shows on an answer page: passage lines and questions (texts) and answer options
(words). An option of up to three words gets a 📖 dictionary meaning right away; everything else gets a 🤖
translation from the cache, or is queued for the nightly batch.
Cache and queue live in the settings table ("zh:<sha1>", "zhq:<sha1>"), so the schema does not change.
"""
from __future__ import annotations

import hashlib
import json
import re

from learnlang import part5 as part5_mod
from learnlang.db import now_iso

SHORT_WORDS = 3   # options like "however" or "in addition": a dictionary meaning is better than a translation


def norm(text: str) -> str:
    return " ".join(text.split())


def key(text: str) -> str:
    return hashlib.sha1(norm(text).encode()).hexdigest()


def gloss(d, text: str) -> str:
    """📖 Up to two parts of speech, so "while" shows its conjunction too: "n. 一會兒；(一段)時間 · conj. 當...的時候；雖然"."""
    words = text.split()
    for query in ([text] if len(words) > 1 else []) + words[-1:]:
        r = d.lookup(query.strip(".,;:!?\"'"))
        entry = r.as_written or r.lemma
        senses, seen = [], set()
        for s in (entry.senses if entry else []):
            if s.meanings and s.pos not in seen:
                seen.add(s.pos)
                meanings = [re.sub(r"^\[[^\]]*\]\s*", "", m) for m in s.meanings[:2]]   # "[經] 貼標籤" → "貼標籤"
                senses.append((f"{s.pos.rstrip('.')}. " if s.pos else "") + "；".join(m for m in meanings if m))
        if senses:
            return " · ".join(senses[:2])
    return ""


def notes(conn, d, texts: list[str], words: list[str] = ()) -> list[dict]:
    """{"text", "zh", "src"} for each text and option: zh None = queued for tonight, "" = none can be made."""
    out = []
    short = {norm(w) for w in words if len(w.split()) <= SHORT_WORDS}
    for raw in dict.fromkeys(norm(t) for t in [*texts, *words] if t.strip()):
        if raw in short:
            out.append({"text": raw, "zh": gloss(d, raw) if d else None, "src": "📖"})
            continue
        k = key(raw)
        row = conn.execute("SELECT value_json FROM settings WHERE key = ?", (f"zh:{k}",)).fetchone()
        if row:
            out.append({"text": raw, "zh": json.loads(row[0])["zh"], "src": "🤖"})
            continue
        conn.execute("INSERT OR IGNORE INTO settings(key, value_json, updated_at) VALUES (?, ?, ?)",
                     (f"zhq:{k}", json.dumps({"text": raw}, ensure_ascii=False), now_iso()))
        out.append({"text": raw, "zh": None, "src": "🤖"})
    return out


def queued(conn, limit: int) -> list[tuple[str, str]]:
    """(key, text) waiting for a translation, oldest first."""
    rows = conn.execute("SELECT key, value_json FROM settings WHERE key GLOB 'zhq:*' ORDER BY updated_at LIMIT ?",
                        (limit,))
    return [(k[4:], json.loads(v)["text"]) for k, v in rows]


def save(conn, k: str, zh: str) -> None:
    conn.execute("INSERT OR REPLACE INTO settings(key, value_json, updated_at) VALUES (?, ?, ?)",
                 (f"zh:{k}", json.dumps({"zh": zh}, ensure_ascii=False), now_iso()))
    conn.execute("DELETE FROM settings WHERE key = ?", (f"zhq:{k}",))


def word_meaning(d, word: str) -> str | None:
    """The first dictionary meaning of a word ("technician" → "技術員"), for a word the model left in English."""
    r = d.lookup(word.lower())
    entry = r.as_written or r.lemma
    for s in (entry.senses if entry else []):
        for m in s.meanings:
            m = re.sub(r"^\[[^\]]*\]\s*|（.*?）|\(.*?\)", "", m).strip()
            if m:
                return m
    return None


def translate_queued(conn, llm, limit: int, until=None, d=None) -> int:
    """Translate what is queued; `until()` returning True stops early. Returns how many were done."""
    done = 0
    fix = (lambda w: word_meaning(d, w)) if d else None
    for k, text in queued(conn, limit):
        if until and until():
            break
        zh = part5_mod.translate(llm, text, passage=True, word_zh=fix)
        with conn:
            save(conn, k, zh)
        done += 1
    return done
