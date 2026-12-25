#!/usr/bin/env bash
# $1 names the pictures; on a booted emulator of any size
set -uo pipefail
n="$1"; mkdir -p shots; say() { echo "$*" | tee -a shots/facts.txt; }
D=$(adb shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -oE 'Display [0-9]+' | head -1 | cut -d' ' -f2)
shot() { adb exec-out screencap -p ${D:+-d $D} > "shots/$n-$1.png"; say "shot $1"; }
tap() {
  adb shell uiautomator dump /sdcard/u.xml > /dev/null 2>&1; adb pull /sdcard/u.xml u.xml > /dev/null 2>&1
  c=$(python3 - "$1" <<'E'
import re,sys
x=open('u.xml',encoding='utf-8').read()
for m in re.finditer(r'<node [^>]*>',x):
    t=m.group(0)
    if re.search(r'(text|content-desc)="'+sys.argv[1],t,re.I):
        b=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',t).group(1)))); print((b[0]+b[2])//2,(b[1]+b[3])//2); break
E
); [ -n "$c" ] && { adb shell input tap $c; say "tap $1 at $c"; } || { say "no '$1' on screen"; return 1; }; }
turn() { adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation "$1"; sleep 5; }
p=org.proofkit.app
say "$(adb shell wm size) $(adb shell wm density)"
adb shell settings put global window_animation_scale 0; adb install -g pkg/*.apk
a=$(adb shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $p | tail -1)
[ "$a" = "No activity found" ] && a=$(adb shell cmd package resolve-activity --brief -c android.intent.category.LEANBACK_LAUNCHER $p | tail -1)
adb shell input keyevent HOME; sleep 4; shot 00-home
adb shell am start -n "$a"; sleep 14; shot 01-first
turn 1; shot 02-first-turned; turn 0
for i in 1 2 3 4 5 6; do tap '(continue|next|start|got it|agree|accept|allow|get started|skip)' || break; sleep 3; shot "03-step-$i"; done
list=$(python3 -c '
import urllib.parse
u="11111111-1111-1111-1111-111111111111"
print(urllib.parse.quote("\n".join(f"vless://{u}@198.51.100.{i+1}:443?security=tls&sni=www.example.com&type=httpupgrade&path=%2Fu#{urllib.parse.quote(x)}" for i,x in enumerate(["🇩🇪 Germany","🇳🇱 Netherlands","🇫🇷 France","🇸🇪 Sweden","🇫🇮 Finland","🇵🇱 Poland","🇪🇸 Spain","🇮🇹 Italy"])),safe=""))')
adb shell "am start -a android.intent.action.VIEW -d 'ghostlane://import/$list' $p"; sleep 6; shot 04-import
tap '(import|add)"'; sleep 5; tap 'later"'; sleep 3; shot 05-board; turn 1; shot 06-board-turned; turn 0; shot 07-board-turned-back
tap '[^"]*settings'; sleep 4; shot 08-settings; turn 1; shot 09-settings-turned; turn 0; adb shell input keyevent BACK; sleep 2; shot 10-after-back
tap '(add|new)[^"]*'; sleep 3; shot 11-add; adb shell input keyevent BACK; sleep 1
adb shell settings put system font_scale 1.3; sleep 4; shot 12-large-text; adb shell settings put system font_scale 1.0
exit 0
