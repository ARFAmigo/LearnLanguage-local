"""Start and stop question generation by hand (#18): the phone's buttons and generate-questions.command.

A start request is a settings row the batch reads; launchd is kicked so it begins now instead of at the
next 15-minute tick. A stop request is another row the running batch checks between items, so it ends
after the item it is on. A stop only ends the run it falls in: tonight's 02:00 run still happens.
"Skip tonight" (#36) also keeps the automatic runs away until 06:30, for nights when the Mac's memory is
needed for something else. It names one night, so it ends by itself.
"""
from __future__ import annotations

import fcntl
import json
import os
import sqlite3
import subprocess
from datetime import date, datetime, time as dtime, timedelta, timezone
from pathlib import Path

from learnlang import db

MANUAL_KEY = "batch:manual"
STOP_KEY = "batch:stop"
SKIP_KEY = "batch:skip_night"
MANUAL_MAX = timedelta(hours=4)   # in case the stop button is forgotten
NIGHT = dtime(2, 0)               # the automatic run starts
MORNING = dtime(6, 30)            # the Mac is always free again by then
LAUNCHD_LABEL = "dev.learnlang.batch"


def _aware(dt: datetime) -> datetime:
    """Naive times are this Mac's local time; the database stores UTC with an offset."""
    return dt if dt.tzinfo else dt.astimezone()


def _iso(dt: datetime) -> str:
    return _aware(dt).isoformat(timespec="seconds")


def _get(conn: sqlite3.Connection, key: str) -> dict | None:
    row = conn.execute("SELECT value_json FROM settings WHERE key = ?", (key,)).fetchone()
    return json.loads(row[0]) if row else None


def _put(conn: sqlite3.Connection, key: str, value: dict) -> None:
    conn.execute("INSERT OR REPLACE INTO settings(key, value_json, updated_at) VALUES (?, ?, ?)",
                 (key, json.dumps(value), db.now_iso()))


def manual_until(now: datetime) -> datetime:
    """A run started by hand stops after 4 hours, and never later than the next 06:30."""
    morning = datetime.combine(now.date(), MORNING)
    if morning <= now:
        morning += timedelta(days=1)
    return min(now + MANUAL_MAX, morning)


def request_start(conn: sqlite3.Connection, now: datetime) -> datetime:
    until = manual_until(now)
    if skipping(conn, now):   # tonight was given away: be gone before 02:00
        night = datetime.combine(night_of(now), NIGHT)
        until = min(until, night) if now < night else until
    with conn:
        _put(conn, MANUAL_KEY, {"requested_at": _iso(now), "until": _iso(until)})
        conn.execute("DELETE FROM settings WHERE key = ?", (STOP_KEY,))
    return until


def take_manual(conn: sqlite3.Connection, now: datetime) -> datetime | None:
    """The end time of a waiting start request, removing it; None when there is none or it ran out."""
    value = _get(conn, MANUAL_KEY)
    if not value:
        return None
    with conn:
        conn.execute("DELETE FROM settings WHERE key = ?", (MANUAL_KEY,))
    until = datetime.fromisoformat(value["until"])
    return until.replace(tzinfo=None) if until > _aware(now) else None   # naive local, like the batch's clock


def request_stop(conn: sqlite3.Connection, now: datetime) -> None:
    with conn:
        _put(conn, STOP_KEY, {"at": _iso(now)})
        conn.execute("DELETE FROM settings WHERE key = ?", (MANUAL_KEY,))
        # the old "generate tonight" requests would start it again during the day; tonight runs anyway
        conn.execute("UPDATE job_requests SET status = 'skipped' WHERE status = 'pending'")


def stopped_since(conn: sqlite3.Connection, since: datetime) -> bool:
    value = _get(conn, STOP_KEY)
    return bool(value) and datetime.fromisoformat(value["at"]) >= _aware(since)


def night_stopped(conn: sqlite3.Connection, now: datetime, night_start: dtime) -> bool:
    """Stop pressed during tonight's run: do not start it again until the next night."""
    return stopped_since(conn, datetime.combine(now.date(), night_start))


def night_of(now: datetime) -> date:
    """The date of the coming (or current) 02:00–06:30 night; before 06:30 that is still today."""
    return now.date() if now.time() < MORNING else now.date() + timedelta(days=1)


def skip_tonight(conn: sqlite3.Connection, now: datetime) -> None:
    """No automatic run until 06:30, and end the one in progress."""
    request_stop(conn, now)
    with conn:
        _put(conn, SKIP_KEY, {"night": night_of(now).isoformat()})


def resume_tonight(conn: sqlite3.Connection) -> None:
    with conn:   # the stop goes too: pressed after 02:00 it would keep the rest of the night off
        conn.execute("DELETE FROM settings WHERE key IN (?, ?)", (SKIP_KEY, STOP_KEY))


def skipping(conn: sqlite3.Connection, now: datetime) -> bool:
    value = _get(conn, SKIP_KEY)
    return bool(value) and value["night"] == night_of(now).isoformat()


def is_running(lock_path: Path) -> bool:
    """The batch holds an exclusive lock on this file while it runs."""
    if not lock_path.exists():
        return False
    with open(lock_path, "a") as f:
        try:
            fcntl.flock(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return True
        fcntl.flock(f, fcntl.LOCK_UN)
    return False


def kick() -> bool:
    """Ask launchd to start the batch now. False when that is not possible (then the 15-minute tick does it)."""
    try:
        r = subprocess.run(["launchctl", "kickstart", f"gui/{os.getuid()}/{LAUNCHD_LABEL}"],
                           capture_output=True, timeout=10)
        return r.returncode == 0
    except (OSError, subprocess.TimeoutExpired):
        return False


def status(conn: sqlite3.Connection, lock_path: Path) -> dict:
    running = is_running(lock_path)
    last = conn.execute("SELECT started_at, finished_at FROM batch_runs ORDER BY id DESC LIMIT 1").fetchone()
    started = last[0] if last and running and not last[1] else None
    made = 0
    if started:
        made = conn.execute("SELECT count(*) FROM questions q JOIN packs p ON p.id = q.pack_id "
                            "WHERE p.created_at >= ?", (started,)).fetchone()[0]
    manual = _get(conn, "batch:running") if running else None
    stop = _get(conn, STOP_KEY)
    return {
        "running": running,
        "waiting": _get(conn, MANUAL_KEY) is not None and not running,
        "started_at": started,
        "until": manual["until"] if manual else None,
        "made": made,
        "stopping": bool(running and started and stop
                         and datetime.fromisoformat(stop["at"]) >= datetime.fromisoformat(started)),
        "skip_tonight": skipping(conn, datetime.now()),
        "last_finished_at": last[1] if last else None,
    }


def mark_running(conn: sqlite3.Connection, until: datetime | None) -> None:
    """What the status shows as the end time of the run in progress."""
    with conn:
        if until:
            _put(conn, "batch:running", {"until": _iso(until)})
        else:
            conn.execute("DELETE FROM settings WHERE key = 'batch:running'")
