#!/usr/bin/env bash
# $1: xfce | kde | gnome | gnome-plain | xfce-small
set -uo pipefail
name="$1"; de="${name%%-*}"; screen=1600x1000; [ "$name" = xfce-small ] && screen=1366x768
W=${screen%x*}; H=${screen#*x}
mkdir -p shots "$HOME/.olcbox"; cp look/seed.json "$HOME/.olcbox/locations_v4.json"
export DISPLAY=:77 XDG_SESSION_TYPE=x11 LIBGL_ALWAYS_SOFTWARE=1 GDK_BACKEND=x11
Xvfb :77 -screen 0 ${screen}x24 +extension GLX +extension RANDR +extension COMPOSITE -nolisten tcp > /dev/null 2>&1 &
sleep 2
say() { echo "$*" | tee -a shots/facts.txt; }
shot() { import -window root "shots/$name-$1.png"; }
eval "$(dbus-launch --sh-syntax)"
case "$de" in
  xfce) export XDG_CURRENT_DESKTOP=XFCE; (xfsettingsd & xfwm4 --compositor=on & sleep 2; xfdesktop & xfce4-panel --disable-wm-check & sleep 1; /usr/lib/x86_64-linux-gnu/xfce4/notifyd/xfce4-notifyd &) > shots/de.log 2>&1 ;;
  kde) export XDG_CURRENT_DESKTOP=KDE KDE_FULL_SESSION=true KDE_SESSION_VERSION=5; (kded5 & kwin_x11 & sleep 4; xembedsniproxy & plasmashell &) > shots/de.log 2>&1 ;;
  gnome) export XDG_CURRENT_DESKTOP=ubuntu:GNOME GNOME_SHELL_SESSION_MODE=ubuntu DESKTOP_SESSION=ubuntu
         gsettings set org.gnome.desktop.interface enable-animations false
         (gnome-shell --x11 --mode=ubuntu &) > shots/de.log 2>&1 ;;
esac
sleep 25; shot 01-desktop
app="$(ls "$PWD"/pkg/*.AppImage | head -1)"; chmod +x "$app"
start() { (setsid "$app" "$@" >> shots/app.log 2>&1 &); }
start
win() { xdotool search --onlyvisible --name '^Ghostlane$' 2>/dev/null | while read -r i; do eval "$(xdotool getwindowgeometry --shell "$i")"; [ "$WIDTH" -ge 300 ] && { echo "$i"; break; }; done; }
state() { say "$1: window '$(win)', processes $(pgrep -fc '[l]ib/runtime\|[b]in/Ghostlane' || true)"; }
w=; for _ in $(seq 90); do w="$(win)"; [ -n "$w" ] && break; sleep 1; done
sleep 14; say "window $w"; xdotool getwindowgeometry "$w" | tee -a shots/facts.txt; shot 02-opened
find "$HOME/.local/share/applications" "$HOME/.local/share/icons" -type f | tee -a shots/facts.txt; cat "$HOME"/.local/share/applications/*.desktop | tee -a shots/facts.txt; desktop-file-validate "$HOME"/.local/share/applications/*.desktop 2>&1 | tee -a shots/facts.txt
python3 -I look/tray-probe.py --read 2>&1 | cut -c1-1500 | tee -a shots/facts.txt
geo() { eval "$(xdotool getwindowgeometry --shell "$w" | sed 's/^WIDTH/GW/;s/^HEIGHT/GH/;s/^X=/GX=/;s/^Y=/GY=/')"; say "$1: ${GW}x${GH} at $GX,$GY"; }
# the settings, with the row that quits where there is no tray
geo opened; xdotool mousemove $((GX + GW - 35)) $((GY + 68)) click 1; sleep 4; shot 03-settings; xdotool key Escape; sleep 3; shot 03-after-escape
# moved and pulled, then closed by its own button
xdotool windowmove "$w" 300 60; sleep 1; xdotool windowsize "$w" 500 $((H < 800 ? 600 : 820)); sleep 3; geo moved
close() { geo closing; xdotool mousemove $((GX + GW - 21)) $((GY + 19)) click 1; }
close; sleep 3; shot 04-closed-first; sleep 4; state "after closing"
icon() { xdotool mousemove $((W / 2)) $((H / 2)); sleep 2; import -window root shots/look.png
  case "$de" in xfce) at="$(python3 look/lime.py shots/look.png $((W / 2)) 0 $((W / 2)) 30)" ;; kde) at="$(python3 look/lime.py shots/look.png $((W / 2)) $((H - 46)) $((W / 2)) 46)" ;; gnome) at="$(python3 look/lime.py shots/look.png $((W / 2)) 0 $((W / 2)) 32)" ;; esac; say "the icon is at ${at:-nowhere}"; }
if [ "$name" != gnome-plain ]; then
  icon
  if [ -n "$at" ]; then set -- $at
    xdotool mousemove $1 $2; sleep 3; shot 05-tooltip
    if [ "$de" = gnome ]; then xdotool click --repeat 2 --delay 120 1; else xdotool click 1; fi; sleep 4; state "after a click on the icon"; w="$(win)"; [ -n "$w" ] && geo "came back"; shot 06-came-back
    close; sleep 4; state "closed again"; shot 07-closed-again
    icon; set -- $at; xdotool mousemove $1 $2 click 3; sleep 3; shot 08-menu; xdotool key Escape; sleep 2
  fi
fi
start; sleep 14; state "after a second start"; w="$(win)"; shot 09-second-start; geo "second start"
xdotool mousemove $((GX + GW - 89)) $((GY + 19)) click 1; sleep 3; state "minimised"
start; sleep 12; state "a second start of a minimised one"; shot 10-second-start-minimised
start "ghostlane://add?url=https%3A%2F%2Fexample.invalid%2Fsub"; sleep 14; state "a link"; shot 11-link
# killed and started anew: the size and the place are kept
pkill -f '[b]in/Ghostlane'; sleep 5; state "ended"; start; sleep 22; w="$(win)"; geo "started anew"; shot 12-anew
rm -f shots/look.png; exit 0
