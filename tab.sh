app=$1; mkdir -p shots www; export DISPLAY=:77
Xvfb :77 -screen 0 1280x800x24 > /dev/null 2>&1 &
sleep 2
dbus-launch openbox > /dev/null 2>&1 &
sleep 2
echo 'vless://00000000-0000-4000-8000-000000000001@127.0.0.1:9?type=tcp&security=none#one' > www/list
python3 -m http.server --bind 127.0.0.1 -d www 8099 > shots/server.log 2>&1 &
"$app" > shots/app.log 2>&1 &
for i in $(seq 60); do [ -n "$(xdotool search --onlyvisible --name Ghostlane 2>/dev/null)" ] && break; sleep 1; done
sleep 12
timeout 20 "$app" 'ghostlane://add/http://127.0.0.1:8099/list' > shots/second.log 2>&1; echo "second start: $?"
sleep 4; import -window root shots/0.png
xdotool key --clearmodifiers Tab; sleep 1; import -window root shots/1.png
xdotool key --clearmodifiers Tab; sleep 1; import -window root shots/2.png
echo "asked before the answer: $(grep -c 'GET /list' shots/server.log)"
xdotool key --clearmodifiers Return; sleep 5; import -window root shots/3.png
echo "asked after the answer: $(grep -c 'GET /list' shots/server.log)"
exit 0
