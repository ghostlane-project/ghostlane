#!/usr/bin/env bash
# $1: xfce | kde | gnome
set -uo pipefail
de="$1"; mkdir -p shots "$HOME/.olcbox"; cp look/seed.json "$HOME/.olcbox/locations_v4.json"
export DISPLAY=:77 XDG_SESSION_TYPE=x11 LIBGL_ALWAYS_SOFTWARE=1 GDK_BACKEND=x11
Xvfb :77 -screen 0 1600x1000x24 +extension GLX +extension RANDR +extension COMPOSITE -nolisten tcp > /dev/null 2>&1 &
sleep 2
say() { echo "$*" | tee -a shots/facts.txt; }
shot() { import -window root "shots/$de-$1.png"; say "shot $1"; }
eval "$(dbus-launch --sh-syntax)"
case "$de" in
  xfce) export XDG_CURRENT_DESKTOP=XFCE; (xfsettingsd & xfwm4 --compositor=on & sleep 2; xfdesktop & xfce4-panel --disable-wm-check &) > shots/de.log 2>&1 ;;
  kde) export XDG_CURRENT_DESKTOP=KDE KDE_FULL_SESSION=true KDE_SESSION_VERSION=5; (kded5 & kwin_x11 & sleep 4; xembedsniproxy & plasmashell &) > shots/de.log 2>&1 ;;
  gnome) export XDG_CURRENT_DESKTOP=ubuntu:GNOME GNOME_SHELL_SESSION_MODE=ubuntu DESKTOP_SESSION=ubuntu
         gsettings set org.gnome.desktop.interface enable-animations false
         (gnome-shell --x11 --mode=ubuntu &) > shots/de.log 2>&1 ;;
esac
sleep 25; shot 01-desktop
app="$(ls "$PWD"/pkg/*.AppImage | head -1)"; chmod +x "$app"
start() { (setsid "$app" >> shots/app.log 2>&1 &); }
start
win() { xdotool search --onlyvisible --name '^Ghostlane$' 2>/dev/null | tail -1; }
w=; for _ in $(seq 90); do w="$(win)"; [ -n "$w" ] && break; sleep 1; done
sleep 14; say "window $w"; xdotool getwindowgeometry "$w" | tee -a shots/facts.txt
xprop -id "$w" WM_CLASS _NET_WM_NAME _MOTIF_WM_HINTS _GTK_FRAME_EXTENTS _NET_FRAME_EXTENTS WM_NORMAL_HINTS 2>&1 | tee -a shots/facts.txt
xprop -id "$w" _NET_WM_ICON 2>/dev/null | grep -aoE 'Icon \([0-9]+ x [0-9]+\)' | tee -a shots/facts.txt
grep -rlE 'ghostlane|Ghostlane' "$HOME/.local/share/applications" 2>/dev/null | while read -r f; do say "$f"; cat "$f" | tee -a shots/facts.txt; done
find "$HOME/.local/share/icons" -iname '*ghost*' -o -iname '*olcbox*' 2>/dev/null | tee -a shots/facts.txt
shot 02-opened
for s in "640 840" "980 840" "1500 900"; do set -- $s; xdotool windowsize "$w" "$1" "$2"; xdotool windowmove "$w" 40 40; sleep 3; shot "03-wide-$1"; done
xdotool windowsize "$w" 430 780; xdotool windowmove "$w" 300 80; sleep 2
wmctrl -i -r "$w" -b add,maximized_vert,maximized_horz; sleep 3; shot 04-maximised; wmctrl -i -r "$w" -b remove,maximized_vert,maximized_horz; sleep 2
# close, as the button does
wmctrl -i -c "$w"; sleep 6
say "after closing: visible window '$(win)', processes $(pgrep -fc 'Ghostlane' || true)"
shot 05-closed
say "tray owner: $(xprop -root _NET_SYSTEM_TRAY_S0 2>&1); $(gdbus call --session --dest org.kde.StatusNotifierWatcher --object-path /StatusNotifierWatcher --method org.freedesktop.DBus.Properties.Get org.kde.StatusNotifierWatcher RegisteredStatusNotifierItems 2>&1 | head -c 400)"
# the icon: a small window of the app's own
for i in $(xdotool search --class 'olcbox|ghostlane|MainKt' 2>/dev/null); do g="$(xdotool getwindowgeometry --shell "$i" 2>/dev/null)"; eval "$g"; say "w $i ${WIDTH}x${HEIGHT} at $X,$Y $(xdotool getwindowname "$i" 2>/dev/null)"
  if [ "$WIDTH" -le 64 ] && [ "$WIDTH" -ge 12 ] && [ "$X" -ge 0 ]; then tx=$((X + WIDTH / 2)); ty=$((Y + HEIGHT / 2)); fi; done
if [ -n "${tx:-}" ]; then
  xdotool mousemove "$tx" "$ty"; sleep 2; shot 06-tray-hover
  xdotool click 3; sleep 2; shot 07-tray-menu; xdotool key Escape; sleep 1
  xdotool mousemove "$tx" "$ty" click 1; sleep 3; say "after a left click on the tray icon: '$(win)'"; shot 08-tray-left-click
fi
start; sleep 14; say "after a second start: '$(win)', processes $(pgrep -fc 'Ghostlane' || true)"; shot 09-second-start
exit 0
