"""Start, stop or show question generation on this Mac (#18). Used by generate-questions.command.

    uv run python scripts/batch_control.py start | stop | skip | resume | status
"""
from __future__ import annotations

import sys
from datetime import datetime
from pathlib import Path

from learnlang import batch, control, db
from learnlang.config import get_settings

LOCK = Path(__file__).resolve().parent.parent / "data" / "batch.lock"


def show(conn) -> None:
    s = control.status(conn, LOCK)
    if s["running"]:
        until = f"，最晚到 {datetime.fromisoformat(s['until']).astimezone():%H:%M}" if s["until"] else ""
        print(f"● 出題中：這一輪已出 {s['made']} 題{until}" + ("（正在停止）" if s["stopping"] else ""))
    elif s["waiting"]:
        print("○ 已要求開始，等 Mac 啟動中")
    elif not s["skip_tonight"]:
        print("○ 目前沒有在出題。每晚 02:00 會自動出題")
    if s["skip_tonight"]:
        print("⏸ 今晚 02:00–06:30 不出題，之後自動恢復")


def main(cmd: str) -> int:
    conn = db.connect(get_settings().db_path)
    if cmd == "start":
        if control.is_running(LOCK):
            print("已經在出題了")
        else:
            free = batch.free_memory_pct()
            if free is not None and free < batch.MIN_FREE_PCT:
                print(f"✗ Mac 的記憶體只剩 {free}%（需要 {batch.MIN_FREE_PCT}%）。先關掉 Android Studio 或其他大程式再試")
                return 1
            until = control.request_start(conn, datetime.now())
            print(f"✓ 開始出題，最晚到 {until:%H:%M}（按停止就停）" if control.kick()
                  else "✓ 已送出，Mac 會在 15 分鐘內開始")
    elif cmd == "stop":
        running = control.is_running(LOCK)
        control.request_stop(conn, datetime.now())
        print("✓ 做完目前這一題就停（約 1 分鐘）" if running else "目前沒有在出題")
    elif cmd == "skip":
        control.skip_tonight(conn, datetime.now())
        print("✓ 已設定今晚不出題")
    elif cmd == "resume":
        control.resume_tonight(conn)
        print("✓ 已恢復今晚出題")
    elif cmd != "status":
        print(__doc__)
        return 2
    show(conn)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "status"))
