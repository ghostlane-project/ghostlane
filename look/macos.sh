#!/usr/bin/env bash
set -uo pipefail
d="$HOME/Library/Application Support/Olcbox"; mkdir -p shots "$d"; cp look/seed.json "$d/locations_v4.json"
say() { echo "$*" | tee -a shots/facts.txt; }
shot() { screencapture -x "shots/mac-$1.png"; say "shot $1"; }
os() { osascript -e "$1" 2>&1 | tee -a shots/facts.txt; }
open pkg/*.dmg; sleep 8; shot 01-dmg
vol="$(ls -d /Volumes/Ghostlane* | head -1)"; ls -la "$vol" | tee -a shots/facts.txt
cp -R "$vol"/*.app /Applications/; app="$(ls -d /Applications/Ghostlane*.app | head -1)"
os 'tell application "Finder" to close every window'
defaults read "$app/Contents/Info" | tee -a shots/facts.txt
open "$app"; sleep 25; shot 02-opened
proc='first process whose name contains "Ghostlane"'
size() { os "tell application \"System Events\" to tell ($proc) to set size of window 1 to {$1, $2}"; os "tell application \"System Events\" to tell ($proc) to set position of window 1 to {20, 40}"; }
for s in 640 980; do size $s 680; sleep 2; shot 03-wide-$s; done; size 430 680
os "tell application \"System Events\" to tell ($proc) to get name of every menu bar item of menu bar 1"
os "tell application \"System Events\" to tell ($proc) to get name of every menu item of menu 1 of menu bar item 2 of menu bar 1"
os "tell application \"System Events\" to tell ($proc) to click menu bar item 2 of menu bar 1"; sleep 1; shot 04-app-menu
os "tell application \"System Events\" to tell ($proc) to click menu item 1 of menu 1 of menu bar item 2 of menu bar 1"; sleep 3; shot 05-about
os 'tell application "System Events" to key code 53'
os "tell application \"System Events\" to tell ($proc) to click menu bar item 1 of menu bar 2"; sleep 2; shot 06-tray-menu
os 'tell application "System Events" to key code 53'
os "tell application \"System Events\" to tell ($proc) to click button 1 of window 1"; sleep 3; shot 07-closed
open "$app"; sleep 4; shot 08-back
open 'x-apple.systempreferences:com.apple.LoginItems-Settings.extension'; sleep 8; shot 09-login-items
ps -axo comm | grep -iE 'ghostlane|olcbox' | tee -a shots/facts.txt
exit 0
