#!/bin/bash
# 在 Mac 上開始或停止出題（雙擊執行）。和手機「題庫」頁的按鈕做的事一樣。
cd "$(dirname "$0")/server" || exit 1
export PATH="$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"
LOG="$PWD/data/logs/batch.log"
trap : INT   # Ctrl+C closes the log view and returns to the menu
ctl() { uv run --quiet python scripts/batch_control.py "$1"; }

follow() {
  echo; echo "== 出題紀錄（按 Ctrl+C 只會關掉顯示，不會停止出題）=="
  tail -n 5 -f "$LOG" | grep --line-buffered -E "開始|part5 ok|part5 rejected|pack ok|pack rejected|完成|停止|上限|Ollama"
}

while true; do
  echo
  ctl status
  echo
  echo "1. 開始出題"
  echo "2. 停止出題"
  echo "3. 看出題紀錄"
  echo "4. 今晚不出題（02:00–06:30 把記憶體留給別的程式）"
  echo "5. 恢復今晚出題"
  echo "6. 離開（不影響出題）"
  read -r -p "請選 1～6：" n
  case "$n" in
    1) ctl start && follow ;;
    2) ctl stop ;;
    3) follow ;;
    4) ctl skip ;;
    5) ctl resume ;;
    6|"") exit 0 ;;
  esac
done
