"""Generate question packs with the local model (called by launchd every 15 minutes).

Usage:
    uv run python scripts/run_batch.py              # decide by itself (requests, memory, night time)
    uv run python scripts/run_batch.py --force -n 1 # generate one pack now

The start and stop buttons (#18, learnlang.control) leave requests in the database; launchd is kicked
so a start begins right away.
"""

from __future__ import annotations

import argparse
import fcntl
import logging
import random
import time
import sys
from datetime import datetime
from pathlib import Path

from learnlang import batch, control, db, refill
from learnlang.config import get_settings
from learnlang.dictionary import Dictionary
from learnlang.ollama import Ollama
from learnlang.profiles import load_profile

SERVER_DIR = Path(__file__).resolve().parent.parent


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--force", action="store_true", help="不管時間和記憶體，直接執行")
    parser.add_argument("-n", "--count", type=int, help="要產生幾組題包")
    parser.add_argument("--seed", type=int, help="固定亂數，方便重現")
    args = parser.parse_args()

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s", datefmt="%m-%d %H:%M:%S")
    log = logging.getLogger("batch")

    lock_path = SERVER_DIR / "data" / "batch.lock"
    lock_path.parent.mkdir(parents=True, exist_ok=True)
    lock = open(lock_path, "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        log.info("另一個批次正在執行，跳過")
        return 0

    settings = get_settings()
    profile = load_profile(settings.default_profile)
    conn = db.connect(settings.db_path)

    # started by hand: runs until the stop button, 4 hours, or 06:30, whichever comes first
    until = control.take_manual(conn, datetime.now())
    if until is not None:
        llm = Ollama(settings.ollama_url, profile.model)
        if not llm.available():
            log.error("Ollama 沒有回應或沒有模型 %s，沒有開始", profile.model)
            return 1
        started = datetime.now()
        log.info("開始：手動出題，最晚到 %s（按停止就停）", until.strftime("%m-%d %H:%M"))
        control.mark_running(conn, until)
        try:
            summary = batch.run(conn, Dictionary(settings.dict_en_path), profile, llm, batch.MAX_PER_RUN,
                                random.Random(args.seed), budget_s=(until - started).total_seconds(),
                                finish_jobs=True, stop=lambda: control.stopped_since(conn, started))
        finally:
            control.mark_running(conn, None)
        _log_summary(log, summary)
        return 0

    run_start = datetime.now()   # before the checks: a stop pressed from here on ends this run
    if not args.force and control.skipping(conn, run_start):
        return 0  # "skip tonight" (#36): nothing automatic before 06:30, the model is not even loaded
    if batch.in_night(datetime.now()) and control.night_stopped(conn, datetime.now(), batch.NIGHT_START):
        return 0  # stop was pressed during tonight's run: wait for the next night (stay quiet, runs every 15 min)

    stop = lambda: control.stopped_since(conn, run_start)
    decision = batch.decide(conn, datetime.now(), batch.free_memory_pct(), force=args.force, count=args.count,
                              profile_id=profile.id)
    night = batch.in_night(datetime.now())
    if night:
        llm = Ollama(settings.ollama_url, profile.model, num_predict=500)
        if llm.available():
            end = time.monotonic() + min(refill.NIGHT_SECONDS, batch.budget_seconds(datetime.now()))
            expired = lambda: time.monotonic() >= end or stop()
            audio = settings.db_path.parent / "audio"
            rng = random.Random(args.seed)
            published, rejected = refill.publish_staged(conn, profile.id, llm, rng, expired, audio)
            if published or rejected:
                log.info("舊題組草稿重審：上架 %d 組、退件 %d 組", published, rejected)
            refill.refill(conn, profile, llm, rng, expired, audio)
            log.info("題組（Part 2/3/4/6/7）統計 %s", refill.quality(conn, profile.id))
            if not decision.run or not batch.in_night(datetime.now()) or stop():
                llm.unload()
                return 0
    if not decision.run:
        return 0  # stay quiet: this runs every 15 minutes
    log.info("開始：%s", decision.reason)

    llm = Ollama(settings.ollama_url, profile.model)
    if not llm.available():
        log.error("Ollama 沒有回應或沒有模型 %s，這次跳過", profile.model)
        return 1
    now = datetime.now()
    budget = batch.budget_seconds(now)
    log.info("時間上限 %.0f 分鐘", budget / 60)
    control.mark_running(conn, datetime.fromtimestamp(now.timestamp() + budget))
    try:
        summary = batch.run(conn, Dictionary(settings.dict_en_path), profile, llm, decision.count,
                            random.Random(args.seed), budget_s=budget, finish_jobs=batch.in_night(now) or args.force,
                            stop=stop)
    finally:
        control.mark_running(conn, None)
    _log_summary(log, summary)
    return 0


def _log_summary(log: logging.Logger, summary: dict) -> None:
    log.info("完成待審草稿：Part 5 %d 題（退件 %d）、題包 %d 組（退件 %d）、%d 個字的 %d 個關係字、耗時 %.1f 分鐘",
             summary["part5"], summary["part5_rejected"], summary["produced"], summary["rejected"],
             summary["enriched_words"], summary["relations"], summary["minutes"])
    for note in summary["notes"]:
        log.info("  %s", note)


if __name__ == "__main__":
    sys.exit(main())
