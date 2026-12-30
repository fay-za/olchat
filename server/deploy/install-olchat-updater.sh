#!/usr/bin/env bash
# Installs and starts the OLChat server auto-updater (systemd service + 5-minute timer).
# Run as root from the server/deploy folder:
#   sudo ./install-olchat-updater.sh
# Optional overrides go in /etc/default/olchat-updater (see olchat-update-server.sh for variable names).
set -euo pipefail

if [ "$(id -u)" -ne 0 ]; then
  echo "Run this installer as root (sudo ./install-olchat-updater.sh)." >&2
  exit 1
fi

HERE="$(cd "$(dirname "$0")" && pwd)"
for f in olchat-update-server.sh olchat-update-server.service olchat-update-server.timer; do
  [ -f "$HERE/$f" ] || { echo "Missing $HERE/$f" >&2; exit 1; }
done
if ! command -v systemctl >/dev/null 2>&1; then
  echo "systemd is required (systemctl not found)." >&2
  exit 1
fi
if [ ! -d /opt/olchat/server/src ]; then
  echo "Warning: /opt/olchat/server/src not found. Adjust OLCHAT_APP_DIR in /etc/default/olchat-updater if your server lives elsewhere." >&2
fi

install -m 0755 "$HERE/olchat-update-server.sh" /usr/local/sbin/olchat-update-server
install -m 0644 "$HERE/olchat-update-server.service" /etc/systemd/system/olchat-update-server.service
install -m 0644 "$HERE/olchat-update-server.timer" /etc/systemd/system/olchat-update-server.timer
systemctl daemon-reload
systemctl enable --now olchat-update-server.timer

echo "OLChat auto-updater installed."
echo "  Timer:  systemctl list-timers olchat-update-server.timer"
echo "  Logs:   journalctl -u olchat-update-server -f"
echo "  Run now: systemctl start olchat-update-server && journalctl -u olchat-update-server -n 50 --no-pager"
echo "First check runs within a minute (OnBootSec=1min) and then every 5 minutes."
