"""Question stock: how many questions are waiting to be done, and the cap the nightly batch fills up to.

The cap counts *unanswered* questions: answering 50 makes room for 50 new ones the next night.
"""

from __future__ import annotations

import json
import sqlite3

from learnlang import db

DEFAULT_CAP = 1000
CAP_CHOICES = (300, 1000, 2000, 0)  # 0 = no cap
QTYPES = {"form_cloze": "Part 5 詞性／搭配", "context_cloze": "Part 6 段落填空", "comprehension": "Part 7 閱讀理解"}

_UNANSWERED = """q.status = 'active' AND NOT EXISTS (SELECT 1 FROM attempts a WHERE a.question_id = q.id)"""


def get_cap(conn: sqlite3.Connection, profile_id: str) -> dict:
    row = conn.execute("SELECT value_json FROM settings WHERE key = ?", (f"stock_cap:{profile_id}",)).fetchone()
    return json.loads(row[0]) if row else {"cap": DEFAULT_CAP, "set_at": ""}


def set_cap(conn: sqlite3.Connection, profile_id: str, cap: int, set_at_utc: str) -> bool:
    """Newest change wins (the phone may upload an old change late)."""
    if get_cap(conn, profile_id)["set_at"] >= set_at_utc:
        return False
    conn.execute(
        """INSERT INTO settings (key, value_json, updated_at) VALUES (?, ?, ?)
           ON CONFLICT(key) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at""",
        (f"stock_cap:{profile_id}", json.dumps({"cap": cap, "set_at": set_at_utc}), db.now_iso()))
    return True


def unanswered(conn: sqlite3.Connection, profile_id: str | None = None) -> int:
    sql = f"SELECT COUNT(*) FROM questions q JOIN packs p ON p.id = q.pack_id WHERE {_UNANSWERED}"
    args: tuple = ()
    if profile_id:
        sql += " AND p.profile = ?"
        args = (profile_id,)
    return conn.execute(sql, args).fetchone()[0]


def room(conn: sqlite3.Connection, profile_id: str) -> int | None:
    """How many more questions fit under the cap (None = no cap)."""
    cap = get_cap(conn, profile_id)["cap"]
    return None if cap == 0 else max(0, cap - unanswered(conn, profile_id))


def stats(conn: sqlite3.Connection, profile_id: str) -> dict:
    def counts(where: str, args: tuple) -> dict:
        r = conn.execute(f"""
            SELECT COUNT(*) AS total,
                   SUM(CASE WHEN {_UNANSWERED} THEN 1 ELSE 0 END) AS unanswered,
                   SUM(CASE WHEN fa.is_correct IS NOT NULL THEN 1 ELSE 0 END) AS answered,
                   SUM(CASE WHEN fa.is_correct = 1 THEN 1 ELSE 0 END) AS correct
            FROM questions q JOIN packs p ON p.id = q.pack_id
            LEFT JOIN (SELECT a.question_id, a.is_correct FROM attempts a
                       WHERE a.id = (SELECT MIN(id) FROM attempts b WHERE b.question_id = a.question_id)) fa
                   ON fa.question_id = q.id
            WHERE q.status = 'active' AND p.profile = ? {where}""", (profile_id, *args)).fetchone()
        return {k: r[k] or 0 for k in ("total", "unanswered", "answered", "correct")}

    by_type = [{"key": k, "label": label, **counts("AND q.qtype = ?", (k,))} for k, label in QTYPES.items()]
    levels = [r[0] for r in conn.execute(
        "SELECT DISTINCT level FROM packs WHERE profile = ? ORDER BY level IS NULL, level", (profile_id,))]
    by_level = [{"key": lv or "", "label": lv or "未分級", **counts("AND p.level IS ?", (lv,))} for lv in levels]
    runs = []
    for r in conn.execute("SELECT * FROM batch_runs WHERE finished_at IS NOT NULL ORDER BY id DESC LIMIT 7"):
        notes = json.loads(r["notes"]) if (r["notes"] or "").startswith("{") else {}
        runs.append({"started_at": r["started_at"], "produced": r["produced"], "rejected": r["rejected"],
                     "relations": notes.get("relations", 0), "minutes": notes.get("minutes", 0)})
    cap = get_cap(conn, profile_id)
    return {"cap": cap["cap"], "cap_set_at": cap["set_at"], **counts("", ()), "by_type": by_type,
            "by_level": by_level, "recent_runs": runs}
