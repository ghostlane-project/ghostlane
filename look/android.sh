#!/usr/bin/env bash
# on a booted emulator; $1 names the pictures
set -uo pipefail
n="$1"; mkdir -p shots; say() { echo "$*" | tee -a shots/facts.txt; }
shot() { adb exec-out screencap -p > "shots/$n-$1.png"; say "shot $1"; }
tap() { # text or content description
  adb shell uiautomator dump /sdcard/u.xml > /dev/null 2>&1; adb pull /sdcard/u.xml u.xml > /dev/null 2>&1
  c=$(python3 - "$1" <<'E'
import re,sys
x=open('u.xml',encoding='utf-8').read()
for m in re.finditer(r'<node [^>]*>',x):
    t=m.group(0)
    if re.search(r'(text|content-desc)="[^"]*'+sys.argv[1],t,re.I):
        b=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',t).group(1)))); print((b[0]+b[2])//2,(b[1]+b[3])//2); break
E
); [ -n "$c" ] && { adb shell input tap $c; say "tap $1 at $c"; } || { say "no '$1' on screen"; return 1; }; }
adb shell settings put global window_animation_scale 0; adb shell cmd uimode night yes; adb wait-for-device
adb install -g pkg/*.apk; p=org.proofkit.app; adb shell pm revoke $p android.permission.POST_NOTIFICATIONS 2>/dev/null
adb shell input keyevent HOME; sleep 3; shot 01-home
adb shell input swipe 540 1900 540 500 200; sleep 3; shot 02-app-drawer
a=$(adb shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $p | tail -1)
( adb shell screenrecord --time-limit 6 --size 540x1200 /sdcard/start.mp4 ) & sleep 1; adb shell am start -n "$a"; wait; adb pull /sdcard/start.mp4 "shots/$n-start.mp4" > /dev/null; sleep 5; shot 03-first-start
for i in 1 2 3 4 5 6; do tap '^?(continue|next|start|got it|agree|accept|allow|get started|skip)' || break; sleep 3; shot "04-first-steps-$i"; done
adb shell "am start -a android.intent.action.VIEW -d 'ghostlane://import/vless%3A%2F%2F11111111-1111-1111-1111-111111111111%40198.51.100.1%3A443%3Fsecurity%3Dtls%26sni%3Dwww.example.com%26type%3Dtcp%23Germany'"; sleep 6; shot 05-import
tap '(import|add)'; sleep 4; shot 06-imported
tap 'connect'; sleep 4; shot 07-vpn-question; tap '(^ok$|"ok)' || adb shell input keyevent ENTER; tap 'ok'; sleep 3; shot 08-connecting
adb shell cmd statusbar expand-notifications; sleep 3; shot 09-notification; adb shell cmd statusbar collapse
adb shell cmd statusbar add-tile $p/org.olcbox.app.QuickSettingsTileService 2>&1 | tee -a shots/facts.txt
adb shell am start -a android.settings.VPN_SETTINGS; sleep 4; shot 10-vpn-settings
adb shell am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:$p; sleep 4; shot 11-app-info
adb shell am start -a android.settings.APP_NOTIFICATION_SETTINGS --es android.provider.extra.APP_PACKAGE $p; sleep 4; shot 12-channels
adb shell am start -n "$a"; sleep 2; adb shell input keyevent APP_SWITCH; sleep 3; shot 13-recents
adb shell dumpsys notification --noredact 2>/dev/null | grep -aA12 "pkg=$p" | head -40 | tee -a shots/facts.txt
exit 0
