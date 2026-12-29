#!/bin/sh
set -e
# The init system is detected by its runtime directory (overridable for tests).
systemd_dir="${GHOSTLANE_SYSTEMD_DIR:-/run/systemd/system}"
openrc_dir="${GHOSTLANE_OPENRC_DIR:-/run/openrc}"
init_script="${GHOSTLANE_INIT_SCRIPT:-/etc/init.d/ghostlane}"
# The next step, as it is typed here: the service takes commands from root and
# the group ghostlane, so whoever used sudo to install needs it again. sudo and
# doas leave a name in the environment. apk runs this script with an empty one,
# and still has the name in its own.
came_by() { # SUDO_USER or DOAS_USER
  { env; tr '\0' '\n' < "/proc/$PPID/environ"; } 2>/dev/null | grep -q "^$1=."
}
again=""
if came_by SUDO_USER; then again="sudo "; elif came_by DOAS_USER; then again="doas "; fi
next() {
  echo "Next, a menu that asks for your provider's link and connects:"
  echo "  ${again}ghostlane"
  echo "or the same by commands (the first asks for the link, so that it stays out of the"
  echo "shell's history and the system's log):"
  echo "  ${again}ghostlane add -"
  echo "  ${again}ghostlane connect"
}
if [ -d "$systemd_dir" ] && command -v systemctl >/dev/null 2>&1; then
  systemctl daemon-reload || true
  systemctl enable ghostlane.service >/dev/null 2>&1 || true
  # enabled only: the device starts it
  systemctl enable ghostlane-names.service >/dev/null 2>&1 || true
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
  echo "ghostlane is installed, and its service does not run yet. Start it first:"
  echo "  ${again}ghostlane run"
  echo "This system has no systemd or OpenRC: leave that open and go on in another terminal,"
  echo "or have your init system run it. Run by root, it leaves root's own programs out of --tun."
  next
fi
