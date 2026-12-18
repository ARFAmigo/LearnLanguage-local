"""Start and stop buttons for question generation (#18)."""
from __future__ import annotations

import fcntl
import random
from datetime import datetime, timedelta

from learnlang import batch, control, db
from learnlang.profiles import load_profile

from tests.test_generator import FakeLLM, d, plan  # noqa: F401  (d is a fixture)


def test_manual_run_stops_after_four_hours_or_at_half_past_six():
    assert control.manual_until(datetime(2026, 12, 14, 20, 0)) == datetime(2026, 12, 15, 0, 0)
    assert control.manual_until(datetime(2026, 12, 14, 5, 0)) == datetime(2026, 12, 14, 6, 30)
    assert control.manual_until(datetime(2026, 12, 14, 6, 30)) == datetime(2026, 12, 14, 10, 30)


def test_start_request_is_taken_once(tmp_path):
    conn = db.connect(tmp_path / "app.sqlite")
    now = datetime(2026, 12, 14, 20, 0)
    control.request_start(conn, now)
    assert control.take_manual(conn, now + timedelta(minutes=1)) == datetime(2026, 12, 15, 0, 0)
    assert control.take_manual(conn, now + timedelta(minutes=2)) is None
    control.request_start(conn, now)
    assert control.take_manual(conn, now + timedelta(hours=5)) is None   # too old to start


def test_stop_ends_only_the_run_it_falls_in(tmp_path):
    conn = db.connect(tmp_path / "app.sqlite")
    with conn:
        conn.execute("INSERT INTO job_requests (kind, payload_json, requested_at) "
                     "VALUES ('generate_packs', '{}', '2026-12-14T10:00:00+00:00')")
    evening = datetime(2026, 12, 14, 21, 0)
    control.request_stop(conn, evening)
    assert control.stopped_since(conn, evening - timedelta(hours=1))      # the run in progress stops
    assert not control.stopped_since(conn, evening + timedelta(minutes=1))  # a later run does not
    assert not control.night_stopped(conn, datetime(2026, 12, 15, 2, 15), batch.NIGHT_START)  # 02:00 runs
    assert batch.pending_jobs(conn) == []   # an old "generate tonight" request does not restart it today
    control.request_stop(conn, datetime(2026, 12, 15, 3, 0))              # pressed during the night run
    assert control.night_stopped(conn, datetime(2026, 12, 15, 3, 15), batch.NIGHT_START)
    assert not control.night_stopped(conn, datetime(2026, 12, 16, 2, 15), batch.NIGHT_START)


def test_running_is_read_from_the_batch_lock(tmp_path):
    lock = tmp_path / "batch.lock"
    assert not control.is_running(lock)
    with open(lock, "w") as f:
        fcntl.flock(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
        assert control.is_running(lock)
    assert not control.is_running(lock)


def test_stop_finishes_the_item_in_progress_then_stops(d, tmp_path, monkeypatch):
    conn = db.connect(tmp_path / "app.sqlite")
    from learnlang import stock
    stock.set_cap(conn, "en-toeic", 0, "2026-12-13T00:00:00+00:00", part5=True)   # packs only
    monkeypatch.setattr(batch, "plan_packs", lambda *a, **k: [plan(), plan(), plan()])
    with conn:
        conn.execute("UPDATE words SET enriched = 1")
    # the stop button is pressed while the first pack is being made: it is kept, the next one is not started
    made = lambda: conn.execute("SELECT count(*) FROM settings WHERE key LIKE 'candidate:%'").fetchone()[0]
    llm = FakeLLM()
    summary = batch.run(conn, d, load_profile("en-toeic"), llm, 3, random.Random(0), budget_s=600,
                        stop=lambda: made() >= 1)
    assert summary["stopped"] and summary["produced"] == 1
    assert "按了停止，已停止出題" in summary["notes"]
    assert llm.calls[-1] == "unload"   # memory is given back


def test_skip_tonight_covers_one_night_only(tmp_path):
    conn = db.connect(tmp_path / "app.sqlite")
    evening = datetime(2026, 12, 17, 21, 0)
    control.skip_tonight(conn, evening)
    assert control.stopped_since(conn, evening - timedelta(hours=1))     # a run in progress stops too
    assert control.skipping(conn, datetime(2026, 12, 17, 23, 59))
    assert control.skipping(conn, datetime(2026, 12, 18, 2, 0))
    assert control.skipping(conn, datetime(2026, 12, 18, 6, 29))
    assert not control.skipping(conn, datetime(2026, 12, 18, 6, 30))     # over by itself
    assert not control.skipping(conn, datetime(2026, 12, 19, 2, 0))


def test_skip_pressed_after_midnight_means_the_night_in_progress(tmp_path):
    conn = db.connect(tmp_path / "app.sqlite")
    control.skip_tonight(conn, datetime(2026, 12, 18, 3, 0))
    assert control.skipping(conn, datetime(2026, 12, 18, 3, 15))
    assert not control.skipping(conn, datetime(2026, 12, 19, 2, 0))
    control.resume_tonight(conn)
    assert not control.skipping(conn, datetime(2026, 12, 18, 3, 30))
    assert not control.night_stopped(conn, datetime(2026, 12, 18, 3, 30), batch.NIGHT_START)


def test_run_started_by_hand_ends_before_a_skipped_night(tmp_path):
    conn = db.connect(tmp_path / "app.sqlite")
    evening = datetime(2026, 12, 17, 23, 0)
    control.skip_tonight(conn, evening)
    assert control.request_start(conn, evening) == datetime(2026, 12, 18, 2, 0)
    assert control.skipping(conn, evening)
    control.resume_tonight(conn)
    assert control.request_start(conn, evening) == datetime(2026, 12, 18, 3, 0)
