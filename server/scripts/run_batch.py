"""Generate question packs with the local model (called by launchd every 15 minutes).

Usage:
    uv run python scripts/run_batch.py              # decide by itself (requests, memory, night time)
    uv run python scripts/run_batch.py --force -n 1 # generate one pack now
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

from learnlang import batch, db, refill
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
    decision = batch.decide(conn, datetime.now(), batch.free_memory_pct(), force=args.force, count=args.count,
                              profile_id=profile.id)
    night = batch.in_night(datetime.now())
    if night:
        llm = Ollama(settings.ollama_url, profile.model, num_predict=500)
        if llm.available():
            end = time.monotonic() + min(1200, batch.budget_seconds(datetime.now()))
            refill.refill(conn, profile, llm, random.Random(args.seed), lambda: time.monotonic() >= end)
            log.info("新題型審核統計 %s", refill.quality(conn, profile.id))
            if not decision.run or not batch.in_night(datetime.now()):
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
    summary = batch.run(conn, Dictionary(settings.dict_en_path), profile, llm, decision.count,
                        random.Random(args.seed), budget_s=budget, finish_jobs=batch.in_night(now) or args.force)
    log.info("完成待審草稿：Part 5 %d 題（退件 %d）、題包 %d 組（退件 %d）、%d 個字的 %d 個關係字、耗時 %.1f 分鐘",
             summary["part5"], summary["part5_rejected"], summary["produced"], summary["rejected"],
             summary["enriched_words"], summary["relations"], summary["minutes"])
    for note in summary["notes"]:
        log.info("  退件原因 %s", note)
    return 0


if __name__ == "__main__":
    sys.exit(main())
