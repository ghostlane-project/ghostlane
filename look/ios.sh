#!/usr/bin/env bash
# Throwaway: starts the simulator build on iPads and an iPhone, first as a new
# person sees it, then with a list of servers, upright and on its side.
set -uo pipefail
app="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
out="$2"; mkdir -p "$out"
plutil -p "$app/Info.plist" | grep -A6 -E 'UIDeviceFamily|~ipad' | tee "$out/info.txt"
python3 - "$out/seed.json" <<'P'
import json, sys
user = "11111111-1111-1111-1111-111111111111"
site = "security=tls&sni=www.example.com&host=www.example.com&type=httpupgrade&path=%2Fu&fp=chrome"
names = ["🇩🇪 Germany", "🇳🇱 Netherlands", "🇫🇷 France", "🇸🇪 Sweden", "🇫🇮 Finland", "🇵🇱 Poland", "🇪🇸 Spain", "🇮🇹 Italy",
         "🇨🇭 Switzerland", "🇬🇧 United Kingdom", "🇨🇦 Canada", "🇺🇸 United States"]
rows = [dict(storage_id=f"demo-{i}", name=n, kind="Vless", raw_link=f"vless://{user}@198.51.100.{i + 1}:443?{site}#demo{i}")
        for i, n in enumerate(names)]
json.dump(dict(version=5, active_location_id="demo-0", locations=rows, onboarding_seen_at=1),
          open(sys.argv[1], "w"), ensure_ascii=False)
P
id=org.proofkit.app
xcrun simctl list devicetypes | grep -iE 'ipad' | tail -12
sideways="$RUNNER_TEMP/sideways/iosApp.app"
mkdir -p "$(dirname "$sideways")"; cp -R "$app" "$sideways"
/usr/libexec/PlistBuddy -c 'Delete :UISupportedInterfaceOrientations~ipad' -c 'Add :UISupportedInterfaceOrientations~ipad array' \
  -c 'Add :UISupportedInterfaceOrientations~ipad:0 string UIInterfaceOrientationLandscapeRight' "$sideways/Info.plist"
look() { # device type, name
  local type="${1% *}" runtime="${1#* }" name="$2" udid data
  echo "== $name: $type on $runtime"
  udid=$(xcrun simctl create "look-$name" "$type" "$runtime") || { echo "no $type"; return 0; }
  xcrun simctl bootstatus "$udid" -b > /dev/null 2>&1
  xcrun simctl ui "$udid" appearance dark
  shot() { xcrun simctl launch --terminate-running-process "$udid" $id > /dev/null || { echo "::error::$name $1 did not start"; return; }
           sleep "${2:-14}"; grab "$udid" "$out/$name-$1.png"; sips -g pixelWidth -g pixelHeight "$out/$name-$1.png" | tail -2 | tr '\n' ' '; echo "$name $1"; }
  xcrun simctl install "$udid" "$app"
  shot new 15
  data=$(xcrun simctl get_app_container "$udid" $id data)
  xcrun simctl terminate "$udid" $id
  mkdir -p "$data/Library/Application Support/Olcbox"; cp "$out/seed.json" "$data/Library/Application Support/Olcbox/locations_v4.json"
  shot list
  if [[ "$name" == ipad* ]]; then
    xcrun simctl terminate "$udid" $id
    xcrun simctl install "$udid" "$sideways"
    data=$(xcrun simctl get_app_container "$udid" $id data)
    [ -s "$data/Library/Application Support/Olcbox/locations_v4.json" ] || cp "$out/seed.json" "$data/Library/Application Support/Olcbox/locations_v4.json"
    shot list-sideways
  fi
  find ~/Library/Logs/DiagnosticReports -name 'iosApp*' -newer "$out/seed.json" -exec cp {} "$out/" \; 2>/dev/null
  xcrun simctl shutdown "$udid"
}
# The newest runtime that knows the device, as "type runtime": the last one
# listed may know a single new device only.
type_of() { xcrun simctl list runtimes -j | python3 -c '
import json,sys
rs=[r for r in json.load(sys.stdin)["runtimes"] if r["isAvailable"] and "iOS" in r["identifier"]]
rs.sort(key=lambda r:[int(x) for x in r["version"].split(".")], reverse=True)
for want in sys.argv[1:]:
    for r in rs:
        for d in r["supportedDeviceTypes"]:
            if want in d["name"]: print(d["identifier"], r["identifier"]); sys.exit()
' "$@"; }
xcrun simctl list runtimes -j | python3 -c '
import json,sys
for r in json.load(sys.stdin)["runtimes"]:
    print(r["identifier"], r["isAvailable"], len(r["supportedDeviceTypes"]), " | ".join(d["name"] for d in r["supportedDeviceTypes"][:14]))'
sim="$(xcode-select -p)/Applications/Simulator.app"
[ -d "$sim" ] || sim=$(ls -d /Applications/Xcode*.app/Contents/Developer/Applications/Simulator.app "$(xcode-select -p)"/Applications/*.app 2>/dev/null | head -1)
echo "simulator app: $sim"; ls "$(xcode-select -p)/Applications" 2>/dev/null
grab() { xcrun simctl io "$1" screenshot "$2" > "$RUNNER_TEMP/grab.txt" 2>&1; [ -s "$2" ] || { echo "   no picture: $(tail -3 "$RUNNER_TEMP/grab.txt" | tr '\n' ' ')"; return 1; }; }
swiftc -O look/ocr.swift -o "$RUNNER_TEMP/ocr"
command -v cliclick > /dev/null || brew install cliclick > /dev/null 2>&1
defaults write com.apple.iphonesimulator ShowChrome -bool false
# Walks a phone by its words: finds a text on a picture of the screen and presses there.
walk() { # device type, name, language, locale
  local type="${1% *}" runtime="${1#* }" name="$2" udid data n=0
  echo "== $name: $type on $runtime"
  udid=$(xcrun simctl create "walk-$name" "$type" "$runtime") || return 0
  xcrun simctl bootstatus "$udid" -b > /dev/null 2>&1
  xcrun simctl ui "$udid" appearance "${5:-dark}"
  xcrun simctl install "$udid" "$app"
  xcrun simctl launch "$udid" $id -AppleLanguages "($3)" -AppleLocale "$4" > /dev/null; sleep 14
  pic() { n=$((n+1)); last="$out/$name-$(printf %02d $n)-$1.png"; grab "$udid" "$last"; echo "$name $1"; }
  press() { # fx fy
    osascript -e 'tell application "Simulator" to activate' > /dev/null 2>&1; sleep 1
    local at size W H w h x y; IFS=', ' read -r x y w h < <(osascript -e 'tell application "System Events" to tell process "Simulator" to get {position, size} of window 1' 2>/dev/null)
    W=$(sips -g pixelWidth "$last" | awk '/pixelWidth/{print $2}'); H=$(sips -g pixelHeight "$last" | awk '/pixelHeight/{print $2}')
    at=$(python3 -c "
x,y,w,h,W,H,fx,fy=map(float,'$x $y $w $h $W $H $1 $2'.split()); top=h-w*H/W
print(f'{x+w*fx:.0f},{y+top+(h-top)*fy:.0f}')")
    echo "   window $x $y $w $h, press $1 $2 at $at"; cliclick "c:$at"; sleep "${3:-3}"; }
  word() { local at; at=$("$RUNNER_TEMP/ocr" "$last" "$1") && press $at "${2:-3}" || { echo "   no '$1' on $last"; "$RUNNER_TEMP/ocr" "$last" | head -40; return 1; }; }
  open -a "$sim" --args -CurrentDeviceUDID "$udid"; sleep 12
  pic first
  xcrun simctl terminate "$udid" $id; data=$(xcrun simctl get_app_container "$udid" $id data)
  mkdir -p "$data/Library/Application Support/Olcbox"; cp "$out/seed.json" "$data/Library/Application Support/Olcbox/locations_v4.json"
  xcrun simctl launch "$udid" $id -AppleLanguages "($3)" -AppleLocale "$4" > /dev/null; sleep 12
  pic board
  local head; head=$("$RUNNER_TEMP/ocr" "$last" '^Ghostlane' | cut -d' ' -f2)
  [ -n "$head" ] && { press 0.91 "$head"; pic settings; press 0.5 0.5 1; word 'more connection|ещё' && pic more; }
  xcrun simctl launch --terminate-running-process "$udid" $id -AppleLanguages "($3)" -AppleLocale "$4" > /dev/null; sleep 10; pic board-again
  [ -n "$head" ] && { press 0.78 "$head"; pic add; }
  xcrun simctl launch --terminate-running-process "$udid" $id -AppleLanguages "($3)" -AppleLocale "$4" > /dev/null; sleep 10; pic board-third
  word 'connect via|подключить|连接' && pic first-connect; word 'understand|понятно|понимаю' 4 && pic vpn-question
  xcrun simctl openurl "$udid" 'ghostlane://import/https%3A%2F%2Fexample.invalid%2Flist'; sleep 5; pic link; word '^open$|открыть' 4 && pic link-question
  xcrun simctl ui "$udid" content_size accessibility-large 2>/dev/null; xcrun simctl launch --terminate-running-process "$udid" $id > /dev/null; sleep 10; pic large-text
  find ~/Library/Logs/DiagnosticReports -name 'iosApp*' -newer "$out/seed.json" -exec cp {} "$out/" \; 2>/dev/null
  xcrun simctl shutdown "$udid"
}
walk "$(type_of 'iPhone 18 Pro' 'iPhone 17 Pro' Pro)" iphone en en_US light
walk "$(type_of 'iPhone SE' 'iPhone 13 mini' 'iPhone 17e' 'iPhone 16e' iPhone)" iphone-ru ru ru_RU dark
look "$(type_of 'iPad Pro 13-inch' 'iPad Pro')" ipad13
look "$(type_of 'iPad mini' iPad)" ipadmini
ls -l "$out"
[ -s "$out/iphone-02-board.png" ] || echo "::warning::no picture of the board"
