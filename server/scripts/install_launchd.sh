#!/bin/zsh
# Install (or reinstall) the background services for the current user:
#   dev.learnlang.api    FastAPI, always on
#   dev.learnlang.batch  question generation check, every 15 minutes
#
#   scripts/install_launchd.sh            install / restart both
#   scripts/install_launchd.sh uninstall  stop and remove both
set -euo pipefail
SERVER_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DOMAIN="gui/$(id -u)"
UV="$(command -v uv)"
mkdir -p "$SERVER_DIR/data/logs" "$HOME/Library/LaunchAgents"

for LABEL in dev.learnlang.api dev.learnlang.batch; do
    PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
    launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
    # bootout returns before the job is gone; bootstrap too early fails with "5: Input/output error"
    for _ in {1..20}; do launchctl print "$DOMAIN/$LABEL" >/dev/null 2>&1 || break; sleep 0.5; done
    if [[ "${1:-}" == "uninstall" ]]; then
        rm -f "$PLIST"
        echo "已移除 $LABEL"
        continue
    fi
    sed -e "s|__SERVER_DIR__|$SERVER_DIR|g" -e "s|__UV__|$UV|g" \
        "$SERVER_DIR/deploy/$LABEL.plist.template" > "$PLIST"
    launchctl bootstrap "$DOMAIN" "$PLIST"
    echo "已安裝 $LABEL"
done
echo "log：$SERVER_DIR/data/logs/"
