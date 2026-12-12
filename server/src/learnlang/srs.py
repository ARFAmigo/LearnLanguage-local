"""Simple spaced-repetition schedule for review_items: 1 → 3 → 7 → 14 → 30 → 60 days.

- Correct: move to the next step. Wrong: back to 1 day, lapses + 1, streak reset.
- Days are the *client's* local dates (from answered_at, which carries a UTC offset),
  so a week of offline answers uploaded at once still counts as separate days.
- Only the first answer per item per local day moves the schedule; later ones are just logged.
- `familiar` = 3 correct in a row; because of the one-per-day rule that always spans ≥ 3 days.
"""

from __future__ import annotations

import sqlite3
from datetime import date, datetime, timedelta

from learnlang import db

LADDER = (1, 3, 7, 14, 30, 60)
FAMILIAR_STREAK = 3


def next_interval(current: int, correct: bool) -> int:
    if not correct:
        return LADDER[0]
    return next((step for step in LADDER if step > current), LADDER[-1])


def local_date(answered_at: str) -> date:
    dt = datetime.fromisoformat(answered_at)
    if dt.tzinfo is None:
        raise ValueError("answered_at 必須帶時區，例如 2026-12-12T08:30:00+08:00")
    return dt.date()


def apply_answer(conn: sqlite3.Connection, item_id: int, correct: bool, answered_at: str) -> bool:
    """Update one review item. Returns False when the answer does not move the schedule."""
    row = conn.execute("SELECT * FROM review_items WHERE id = ?", (item_id,)).fetchone()
    if row is None:
        return False
    day = local_date(answered_at)
    if row["last_seen"] and day <= date.fromisoformat(row["last_seen"]):
        return False  # same day again, or an older answer arriving late

    interval = next_interval(row["interval_days"], correct)
    streak = row["streak"] + 1 if correct else 0
    conn.execute(
        """UPDATE review_items
           SET reps = reps + 1, lapses = lapses + ?, interval_days = ?, streak = ?, familiar = ?,
               last_seen = ?, due_at = ?, updated_at = ?
           WHERE id = ?""",
        (0 if correct else 1, interval, streak, int(streak >= FAMILIAR_STREAK),
         day.isoformat(), (day + timedelta(days=interval)).isoformat(), db.now_iso(), item_id),
    )
    return True
