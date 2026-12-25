#!/usr/bin/env bash
# $1 names the pictures; on a booted emulator of any size
set -uo pipefail
n="$1"; mkdir -p shots; say() { echo "$*" | tee -a shots/facts.txt; }
D=$(adb shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -oE 'Display [0-9]+' | head -1 | cut -d' ' -f2)
shot() { adb exec-out screencap -p ${D:+-d $D} > "shots/$n-$1.png"; say "shot $1"; }
tap() {
  adb shell rm -f /sdcard/u.xml; adb shell uiautomator dump /sdcard/u.xml 2>&1 | grep -i error; adb pull /sdcard/u.xml u.xml > /dev/null 2>&1 || echo '<none/>' > u.xml
  c=$(python3 - "$1" 2> err.txt <<'E'
import re,sys,html
x=open('u.xml',encoding='utf-8').read(); want=re.compile(sys.argv[1].replace('"','$'),re.I); seen=[]
for m in re.finditer(r'<node [^>]*>',x):
    t=m.group(0)
    for v in re.findall(r'(?:text|content-desc)="([^"]*)"',t):
        v=re.sub(r'[^\w ().,:-]','',html.unescape(v)).strip()
        if v: seen.append(v)
        if v and want.match(v):
            b=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',t).group(1)))); print((b[0]+b[2])//2,(b[1]+b[3])//2); sys.exit()
print('   seen: '+' | '.join(seen)[:700],file=sys.stderr)
E
); [ -n "$c" ] && { adb shell input tap $c; say "tap $1 at $c"; } || { say "no '$1' on screen: $(cat err.txt)"; return 1; }; }
last() { # the last thing that can be pressed: a dialog's own answer, whose words this build does not give to the system
  adb shell rm -f /sdcard/u.xml; adb shell uiautomator dump /sdcard/u.xml > /dev/null 2>&1; adb pull /sdcard/u.xml u.xml > /dev/null 2>&1 || return 1
  c=$(python3 look/last.py); [ -n "$c" ] && { adb shell input tap $c; say "tap the last button at $c"; }; }
turn() { adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation "$1"; sleep 5; }
p=org.proofkit.app
say "$(adb shell wm size) $(adb shell wm density)"
adb shell settings put global window_animation_scale 0; adb install -g pkg/app.apk || exit 1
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
tap 'add"' || last; sleep 5; tap 'later"'; sleep 3; shot 05-board; turn 1; shot 06-board-turned; turn 0; shot 07-board-turned-back
tap '[^"]*settings'; sleep 4; shot 08-settings; adb shell input swipe 300 700 300 200 300; sleep 2; shot 08-settings-below; turn 1; shot 09-settings-turned; turn 0
tap 'more connection'; sleep 3; shot 09-more; adb shell input keyevent BACK; sleep 2; shot 10-after-one-back; tap 'log"'; sleep 3; shot 10-log; adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK; sleep 2; shot 10-after-back
tap 'apps outside'; sleep 3; adb shell input keyevent BACK
tap '(add|new)[^"]*'; sleep 3; shot 11-add; tap 'scan'; sleep 5; shot 11-scan; adb shell input keyevent BACK; sleep 2; adb shell input keyevent BACK; sleep 1
if [ "$n" = phone ]; then
  adb shell pm revoke $p android.permission.POST_NOTIFICATIONS 2>/dev/null; adb shell am start -n "$a"; sleep 6
  tap 'connect via'; sleep 4; shot 13-first-connect; tap 'continue' || last; sleep 4; shot 14-notifications; tap '(continue|allow)"' || last; sleep 3; tap 'allow"'; sleep 3; shot 15-vpn-question; tap 'ok"'; sleep 3; shot 16-connecting
  adb shell cmd statusbar expand-notifications; sleep 3; shot 17-notification; adb shell cmd statusbar collapse; sleep 20; shot 18-failed
  adb shell am start -a android.settings.VPN_SETTINGS; sleep 4; shot 19-vpn-settings
  adb shell am start -a android.settings.APP_NOTIFICATION_SETTINGS --es android.provider.extra.APP_PACKAGE $p; sleep 4; shot 20-channels
  adb shell input keyevent HOME; adb shell am start -n "$a"; sleep 4
fi
if [ "$n" = tv ]; then
  i=0; for k in DOWN DOWN DOWN RIGHT RIGHT DOWN UP UP UP UP UP RIGHT RIGHT; do i=$((i+1)); adb shell input keyevent DPAD_$k; sleep 1; shot "13-remote-$(printf %02d $i)-$k"; done
  adb shell input keyevent DPAD_CENTER; sleep 3; shot 14-remote-ok; for k in DOWN DOWN DOWN; do adb shell input keyevent DPAD_$k; done; sleep 1; shot 15-remote-in-page; adb shell input keyevent BACK; sleep 2; shot 16-remote-back
fi
adb shell settings put system font_scale 1.3; sleep 4; shot 21-large-text; adb shell settings put system font_scale 1.0
say "$(adb logcat -d -b crash | tail -30)"
exit 0
