"""Write helpers shared by seed scripts, the API and (later) the nightly batch."""

from __future__ import annotations

import json
import sqlite3
from dataclasses import asdict
from datetime import date

from learnlang import db
from learnlang.dictionary import Dictionary
from learnlang.validate import fingerprint


def ensure_word(conn: sqlite3.Connection, d: Dictionary, lang: str, word: str) -> int | None:
    """Return the id of the word node for `word` (resolved to its lemma), creating it from ECDICT.

    Returns None when the dictionary does not know the word (the nightly batch handles those).
    """
    entry = d.lookup(word).lemma
    if entry is None:
        return None
    row = conn.execute("SELECT id FROM words WHERE lang = ? AND lemma = ?", (lang, entry.word)).fetchone()
    if row:
        return row["id"]
    now = db.now_iso()
    senses = [asdict(s) for s in entry.senses]
    return conn.execute(
        """INSERT INTO words (lang, lemma, pos, phonetic, senses_json, def_source, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, 'ecdict', ?, ?)""",
        (lang, entry.word, senses[0]["pos"] if senses else None, entry.phonetic,
         json.dumps(senses, ensure_ascii=False), now, now),
    ).lastrowid


def ensure_edge(conn: sqlite3.Connection, word_id: int, t: dict, example: str | None, source: str) -> int:
    key = (word_id, t["edge_type"], t["edge_target"], t.get("edge_target_pos", ""))
    row = conn.execute(
        "SELECT id FROM edges WHERE word_id = ? AND type = ? AND target = ? AND target_pos = ?", key
    ).fetchone()
    if row:
        return row["id"]
    now = db.now_iso()
    edge_id = conn.execute(
        """INSERT INTO edges (word_id, type, target, target_pos, note_zh, example, source, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
        (*key, t.get("note_zh"), example, source, now),
    ).lastrowid
    conn.execute("UPDATE words SET updated_at = ? WHERE id = ?", (now, word_id))  # so GET /words?since= sees it
    return edge_id


def ensure_review_item(conn: sqlite3.Connection, d: Dictionary, lang: str, t: dict,
                       context: str | None, source: str) -> int:
    word_id = ensure_word(conn, d, lang, t["lemma"])
    if word_id is None:
        raise ValueError(f"字典查不到 {t['lemma']}")
    review = t["review"]
    if t["kind"] == "edge":
        edge_id = ensure_edge(conn, word_id, t, review["cloze"].replace("____", review["answer"]), source)
        sense_idx = None
        row = conn.execute("SELECT id FROM review_items WHERE kind = 'edge' AND edge_id = ?", (edge_id,)).fetchone()
    else:
        edge_id = None
        sense_idx = t["sense_idx"]
        row = conn.execute(
            "SELECT id FROM review_items WHERE kind = 'sense' AND word_id = ? AND sense_idx = ?", (word_id, sense_idx)
        ).fetchone()
    if row:
        return row["id"]
    now = db.now_iso()
    return conn.execute(
        """INSERT INTO review_items (word_id, kind, sense_idx, edge_id, cloze, answer, context_sentence,
                                     due_at, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        (word_id, t["kind"], sense_idx, edge_id, review["cloze"], review["answer"], context,
         date.today().isoformat(), now, now),
    ).lastrowid


_HIDDEN = """EXISTS (SELECT 1 FROM questions q WHERE q.target_item_id = r.id AND q.status != 'active'
                     AND q.stem = r.cloze)"""   # the sync hides these cards: their sentence was taken down


def refresh_review_cards(conn: sqlite3.Connection) -> int:
    """Give every hidden card the sentence of an active question on the same word (#34). Progress (reps, due date)
    stays; updated_at moves so the phone downloads the card again. Returns how many cards changed."""
    changed = 0
    for r in conn.execute(f"SELECT r.id FROM review_items r WHERE {_HIDDEN}").fetchall():
        q = conn.execute("""SELECT stem, options_json, answer, evidence FROM questions
                            WHERE target_item_id = ? AND status = 'active' AND qtype = 'form_cloze'
                            ORDER BY id DESC LIMIT 1""", (r["id"],)).fetchone()
        if q is None or q["stem"].count("____") != 1:
            continue
        answer = json.loads(q["options_json"])["ABCD".index(q["answer"])]["text"]
        conn.execute("UPDATE review_items SET cloze = ?, answer = ?, context_sentence = ?, updated_at = ? WHERE id = ?",
                     (q["stem"], answer, q["evidence"], db.now_iso(), r["id"]))
        changed += 1
    return changed


def words_without_card(conn: sqlite3.Connection) -> list[str]:
    """Words being learned whose card is hidden because no good question exists yet: write those first."""
    return [r[0] for r in conn.execute(
        f"""SELECT DISTINCT w.lemma FROM review_items r JOIN words w ON w.id = r.word_id
            WHERE w.status = 'learning' AND r.kind = 'sense' AND {_HIDDEN} ORDER BY r.reps DESC, r.id""")]


def insert_pack(conn: sqlite3.Connection, d: Dictionary, profile_id: str, lang: str, pack: dict,
                source: str = "manual", model: str | None = None) -> bool:
    """Insert a validated pack. Returns False when a pack with the same slug already exists."""
    if conn.execute("SELECT 1 FROM packs WHERE slug = ?", (pack["slug"],)).fetchone():
        return False
    now = db.now_iso()
    edge_source = "manual" if source == "manual" else "llm"
    for w in [pack.get("core_word"), *pack.get("review_words", [])]:
        if w:
            ensure_word(conn, d, lang, w)
    pack_id = conn.execute(
        """INSERT INTO packs (slug, profile, genre, scene, core_word, level, title, passage, source, model, status,
                               created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ready', ?)""",
        (pack["slug"], profile_id, pack["genre"], pack.get("scene"), pack["core_word"], pack.get("level"),
         pack.get("title"),
         pack["passage"], source, model, now),
    ).lastrowid
    for q in pack["questions"]:
        t = q.get("target")
        item_id = ensure_review_item(conn, d, lang, t, q.get("evidence"), edge_source) if t else None
        conn.execute(
            """INSERT INTO questions (pack_id, qtype, stem, options_json, answer, explanation_zh, evidence,
                                      target_item_id, fingerprint, created_at, stem_zh)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            (pack_id, q["qtype"], q["stem"], json.dumps(q["options"], ensure_ascii=False), q["answer"],
             q["explanation_zh"], q.get("evidence"), item_id, fingerprint(q["stem"], q["options"]), now,
             q.get("stem_zh")),
        )
    return True


# ── user level ──────────────────────────────────────────────────────────────

def get_level(conn: sqlite3.Connection, profile_id: str) -> dict | None:
    """{"level": "B1", "source": "placement" | "manual", "set_at": iso} or None if never set."""
    row = conn.execute("SELECT value_json FROM settings WHERE key = ?", (f"level:{profile_id}",)).fetchone()
    return json.loads(row[0]) if row else None


def set_level(conn: sqlite3.Connection, profile_id: str, level: str, source: str, set_at: str) -> bool:
    """Store the level unless a newer one is already stored (phone and server may both change it)."""
    current = get_level(conn, profile_id)
    if current and current["set_at"] >= set_at:
        return False
    value = json.dumps({"level": level, "source": source, "set_at": set_at})
    conn.execute(
        """INSERT INTO settings (key, value_json, updated_at) VALUES (?, ?, ?)
           ON CONFLICT(key) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at""",
        (f"level:{profile_id}", value, db.now_iso()))
    return True


# ── user word status ────────────────────────────────────────────────────────

def set_word_status(conn: sqlite3.Connection, word_id: int, status: str, set_at_utc: str, local_day: str,
                    server_time: str) -> bool:
    """'known' takes the word out of review; 'learning' puts it back and makes its items due on local_day.
    The newest change wins (the phone may send an older one late)."""
    row = conn.execute("SELECT status_at FROM words WHERE id = ?", (word_id,)).fetchone()
    if row is None or (row["status_at"] and row["status_at"] >= set_at_utc):
        return False
    conn.execute("UPDATE words SET status = ?, status_at = ?, updated_at = ? WHERE id = ?",
                 (status, set_at_utc, server_time, word_id))
    if status == "learning":
        conn.execute("""UPDATE review_items SET due_at = ?, streak = 0, familiar = 0, interval_days = 0,
                               updated_at = ? WHERE word_id = ?""", (local_day, server_time, word_id))
    return True
