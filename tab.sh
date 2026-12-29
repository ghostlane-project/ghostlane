wm=$1; link=$2; mkdir -p shots; export DISPLAY=:77
Xvfb :77 -screen 0 1280x800x24 > /dev/null 2>&1 &
sleep 2
[ "$wm" = none ] || dbus-launch "$wm" > /dev/null 2>&1 &
sleep 3
python3 -m http.server --bind 127.0.0.1 8099 > /dev/null 2>&1 &
./app.AppImage > app.log 2>&1 &
for i in $(seq 60); do [ -n "$(xdotool search --onlyvisible --name Ghostlane 2>/dev/null)" ] && break; sleep 1; done
sleep 12
shot() { import -window root "shots/$1.png"; }
if [ "$link" = without ]; then xdotool mousemove 640 330 click 1; sleep 1; fi   # a person has clicked in the window before
timeout 20 ./app.AppImage 'ghostlane://add/http://127.0.0.1:8099/list' > second.log 2>&1; echo "second start ended: $?"
sleep 4
shot 0-open
# no pointer over the window first, then as the check does
for n in 1 2 3 4 5; do
  [ $n -gt 1 ] || xdotool mousemove 640 400
  echo "focus before Tab $n: $(xdotool getwindowfocus getwindowname 2>&1 | tr '\n' ' ')"
  xdotool key --clearmodifiers Tab; sleep 1; shot $n-tab
done
exit 0
