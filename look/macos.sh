#!/usr/bin/env bash
set -uo pipefail
d="$HOME/Library/Application Support/Olcbox"; mkdir -p shots "$d"; cp look/seed.json "$d/locations_v4.json"
say() { echo "$*" | tee -a shots/facts.txt; }
shot() { screencapture -x "shots/mac-$1.png"; say "shot $1"; }
os() { osascript -e "$1" 2>&1 | tee -a shots/facts.txt; }
cp -R pkg/Ghostlane.app /Applications/; app=/Applications/Ghostlane.app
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
which cliclick > /dev/null || brew install -q cliclick > /dev/null 2>&1
at="$(osascript -e "tell application \"System Events\" to tell ($proc) to get {position, size} of menu bar item 1 of menu bar 2" 2>&1)"; say "the item in the bar: $at"
x="$(echo "$at" | awk -F', ' '{print int($1+$3/2)}')"; y="$(echo "$at" | awk -F', ' '{print int($2+$4/2)}')"
cliclick c:$x,$y; sleep 2; shot 06-tray-menu
os 'tell application "System Events" to key code 53'
visible() { say "$1: windows $(osascript -e "tell application \"System Events\" to tell ($proc) to get {name, position, size} of every window" 2>&1), processes $(pgrep -fc 'Ghostlane.app/Contents/MacOS' || true)"; }
os "tell application \"System Events\" to tell ($proc) to get {name, enabled} of every menu item of menu 1 of menu bar item \"Window\" of menu bar 1"
os "tell application \"System Events\" to tell ($proc) to click menu bar item \"Window\" of menu bar 1"; sleep 1; shot 06-window-menu
os 'tell application "System Events" to key code 53'
key() { os "tell application \"System Events\" to tell ($proc) to set frontmost to true"; sleep 1; os "tell application \"System Events\" to keystroke \"$1\" using command down"; sleep 3; }
key ,; shot 07-settings-by-key; os 'tell application "System Events" to key code 53'; sleep 2
key w; visible "after Cmd+W"; shot 07-closed
open "$app"; sleep 5; visible "after a click in the Dock"; shot 08-back
key m; visible "after Cmd+M"; open "$app"; sleep 4; visible "the Dock again"
os "tell application \"System Events\" to tell ($proc) to click button 1 of window 1"; sleep 3; visible "after the red button"
cliclick c:$x,$y; sleep 2; shot 09-tray-menu-closed
os 'tell application "System Events" to key code 53'
open "ghostlane://add?url=https%3A%2F%2Fexample.invalid%2Fsub"; sleep 6; visible "after a link"; shot 10-link
exit 0
