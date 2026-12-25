#!/bin/sh
set -e
# The init system is detected by its runtime directory (overridable for tests).
systemd_dir="${GHOSTLANE_SYSTEMD_DIR:-/run/systemd/system}"
openrc_dir="${GHOSTLANE_OPENRC_DIR:-/run/openrc}"
init_script="${GHOSTLANE_INIT_SCRIPT:-/etc/init.d/ghostlane}"
# The next step, as it is typed here: the service takes commands from root and
# the group ghostlane, so whoever used sudo to install needs it again.
again=""
if [ -n "${SUDO_USER:-}" ]; then again="sudo "; elif [ -n "${DOAS_USER:-}" ]; then again="doas "; fi
next() {
  echo "Next, a menu to paste your provider's link into and pick a server from:"
  echo "  ${again}ghostlane"
  echo "or the same by commands:"
  echo "  ${again}ghostlane add '<the link>'"
  echo "  ${again}ghostlane connect"
}
if [ -d "$systemd_dir" ] && command -v systemctl >/dev/null 2>&1; then
  systemctl daemon-reload || true
  systemctl enable ghostlane.service >/dev/null 2>&1 || true
  if systemctl is-active --quiet ghostlane.service; then
    systemctl restart ghostlane.service || true
  else
    systemctl start ghostlane.service || true
  fi
  if systemctl is-active --quiet ghostlane.service; then
    echo "ghostlane is installed and running."
    next
  else
    echo "ghostlane is installed, and its service did not start. Its log says why:"
    echo "  ${again}journalctl -u ghostlane -n 50"
  fi
elif [ -d "$openrc_dir" ] && command -v rc-update >/dev/null 2>&1 && [ -f "$init_script" ]; then
  rc-update add ghostlane default >/dev/null 2>&1 || true
  if rc-service ghostlane status >/dev/null 2>&1; then
    rc-service ghostlane restart || true
  else
    rc-service ghostlane start || true
  fi
  if rc-service ghostlane status >/dev/null 2>&1; then
    echo "ghostlane is installed and running (OpenRC)."
    next
  else
    echo "ghostlane is installed, and its service did not start. Its log says why:"
    echo "  ${again}tail -n 50 /var/log/ghostlane.log"
  fi
else
  echo "ghostlane is installed. This system has no systemd or OpenRC, so run its service yourself"
  echo "(as root, or as a user with CAP_NET_ADMIN for --tun), or have your init system run it:"
  echo "  ${again}ghostlane run"
  next
fi
