#!/usr/bin/env bash
# What a click on ghostlane://add/<list URL> does on a real Linux, with the
# package a release published: its AppImage, run as a person runs it.
#
# Held to:
#   - the app, started once, writes its desktop entry into the user's
#     applications folder, naming the AppImage it runs from, and xdg-mime
#     answers with that entry for ghostlane:// and proofkit://;
#   - a click while the app runs (xdg-open, which reads those two files as a
#     desktop's own opener does) starts no second app: the running one asks
#     for the list and keeps it;
#   - a click with no app running starts the app, and it adds the list;
#   - from release 1.0.537 on, the app puts a link to the person before it
#     fetches anything: for 15 s after a click the list is not asked for, then
#     the question is answered in the real window (Tab to Add, then Return;
#     from 1.0.553 on Tab comes to Cancel first and to Add second; in
#     1.0.553 to 1.0.559 the keyboard does not reach the question of a window
#     a link raised, and Add is pressed with the mouse),
#     and only then is the list asked for and kept. A release
#     before it has no question: it asks within those 15 s and is let through.
#     Screenshots before and after each answer go to $LINK_CLICK_WORK/shots.
#
# The list is one line, served on 127.0.0.1 by list-server.py: the click's
# requests never leave the machine. The screen is Xvfb's. There is no desktop
# environment, so xdg-open works in its generic mode; GNOME's and KDE's own
# openers are not tried here.
#
# It deletes the app's data and its registration, before and after, so it runs
# only on a throwaway machine: GitHub's runner, or LINK_CLICK_THROWAWAY=1.
#   scripts/link-click/linux.sh
# with LINK_CLICK_PACKAGE (the AppImage) and LINK_CLICK_WORK (a directory of
# its own). Needs Xvfb, xdg-utils, python3 and fusermount3 (a release up to
# 1.0.552 needs libfuse2 as well).
set -uo pipefail

say() { echo "link-click: $*"; }
note() {
    say "$*"
    if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then echo "- $*" >> "$GITHUB_STEP_SUMMARY"; fi
}

if [ "${GITHUB_ACTIONS:-}" != true ] && [ "${LINK_CLICK_THROWAWAY:-}" != 1 ]; then
    say "this check deletes the app's data and its link registration: run it on a throwaway machine (LINK_CLICK_THROWAWAY=1)"
    exit 2
fi
package="${LINK_CLICK_PACKAGE:?}"
work="${LINK_CLICK_WORK:?}"
mkdir -p "$work"
work="$(cd "$work" && pwd -P)"
shots="$work/shots"
mkdir -p "$shots"
here="$(cd "$(dirname "$0")" && pwd -P)"
appimage="$(readlink -f "$package")"
[ -f "$appimage" ] || { say "$package is not a file"; exit 2; }
chmod +x "$appimage"

# The app reads its home from the account, not from HOME; the desktop's tools
# read HOME. On a machine where the two differ this check would look in the
# wrong place.
home="$(getent passwd "$(id -u)" | cut -d: -f6)"
[ "$home" = "${HOME:-}" ] || { say "HOME is ${HOME:-unset} and the account's home is $home"; exit 2; }
data="$home/.olcbox"
bundle="$data/locations_v4.json"
data_home="$home/.local/share"
case "${XDG_DATA_HOME:-}" in /*) data_home="$XDG_DATA_HOME" ;; esac
entry_name=org.olcbox.app.desktopApp.desktop
entry="$data_home/applications/$entry_name"
mimeapps="${XDG_CONFIG_HOME:-$home/.config}/mimeapps.list"
port_file="$work/port.txt"
requests="$work/requests.log"
schemes="ghostlane proofkit"

# The processes of the app: every one whose program is the AppImage or lives
# in a mount of it. Told from the list of processes, never from a name alone.
ours() {
    local p exe
    for p in /proc/[0-9]*; do
        exe="$(readlink "$p/exe" 2> /dev/null)" || continue
        case "$exe" in
            "$appimage" | /tmp/.mount_*) echo "${p#/proc/}" ;;
        esac
    done
}
# The app itself, without the helper that holds the AppImage's files mounted:
# ending that helper first takes the files from under a running app.
apps() {
    local p exe
    for p in /proc/[0-9]*; do
        exe="$(readlink "$p/exe" 2> /dev/null)" || continue
        case "$exe" in
            /tmp/.mount_*) echo "${p#/proc/}" ;;
        esac
    done
}
count_ours() { ours | wc -l | tr -d ' '; }
# Whether the lock an app holds for its life can be taken: the app's own way
# of telling that another one runs, so a click is "with no app running" only
# once this says so.
lock_free() {
    python3 -I - "$data/instance.lock" << 'PY'
import fcntl
import sys

try:
    with open(sys.argv[1], "r+b") as lock:
        fcntl.lockf(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
except FileNotFoundError:
    sys.exit(0)
except OSError:
    sys.exit(1)
PY
}
wait_for() {
    local what="$1" seconds="$2"
    shift 2
    local end=$((SECONDS + seconds))
    while [ "$SECONDS" -lt "$end" ]; do
        if "$@"; then return 0; fi
        sleep 0.5
    done
    say "FAILED: waited $seconds s for $what"
    return 1
}
none_of_ours() { [ "$(count_ours)" -eq 0 ]; }
stop_ours() {
    local p
    for p in $(apps); do kill "$p" 2> /dev/null; done
    if ! wait_for 'the app to end' 30 none_of_ours; then
        for p in $(apps); do kill -9 "$p" 2> /dev/null; done
        if ! wait_for 'the app to end after a kill' 20 none_of_ours; then
            for p in $(ours); do kill -9 "$p" 2> /dev/null; done
            wait_for "the AppImage's helper to end" 20 none_of_ours
        fi
    fi
    wait_for "the app's lock to be free" 30 lock_free
}
clean() {
    stop_ours
    rm -rf "$data"
    rm -f "$entry" "$data_home/icons/org.olcbox.app.desktopApp.png"
    if [ -f "$mimeapps" ]; then sed -i '\#^x-scheme-handler/\(ghostlane\|proofkit\)=#d' "$mimeapps"; fi
}
asked() { [ -f "$requests" ] && grep -qF "$1	" "$requests"; }
kept() { [ -f "$bundle" ] && grep -qF "$1" "$bundle"; }
registered() {
    local s
    [ -f "$entry" ] || return 1
    grep -qFx "Exec=$appimage %u" "$entry" || return 1
    for s in $schemes; do
        [ "$(xdg-mime query default "x-scheme-handler/$s" 2> /dev/null)" = "$entry_name" ] || return 1
    done
}
report() {
    echo '--- what the machine holds'
    if [ -f "$entry" ]; then echo "--- $entry"; cat "$entry"; else echo "$entry is not there"; fi
    if [ -f "$mimeapps" ]; then echo "--- $mimeapps"; cat "$mimeapps"; else echo "$mimeapps is not there"; fi
    local s p
    for s in $schemes; do echo "xdg-mime, $s: $(xdg-mime query default "x-scheme-handler/$s" 2>&1)"; done
    for p in $(ours); do echo "process $p: $(readlink "/proc/$p/exe") | $(tr '\0' ' ' < "/proc/$p/cmdline" | cut -c1-300)"; done
    if [ -d "$data" ]; then ls -la "$data" "$data/link-inbox" 2> /dev/null; else echo "$data is not there"; fi
    local f
    for f in "$requests" "$work"/*.out; do
        [ -f "$f" ] || continue
        echo "--- $f"
        tail -n 60 "$f"
    done
}


# From 1.0.537 a link from outside is put to the person first.
tag="${LINK_CLICK_TAG:-}"
# from 1.0.537: the release tried is that one or a later one.
from() { [ -n "$tag" ] && [ "$(printf '%s\n' "${tag#v}" "$1" | sort -V | head -n 1)" = "$1" ]; }
must_ask=no
if from 1.0.537; then must_ask=yes; fi
say "release ${tag:-unknown}: the question is $([ "$must_ask" = yes ] && echo required || echo not required)"
# The buttons stand in the order Cancel, Add since 1.0.553; before it Add was first.
tabs=(Tab)
if from 1.0.553; then tabs=(Tab Tab); fi
# The releases whose question the keyboard does not reach on Linux; mended in 1.0.560.
by_mouse=no
if from 1.0.553 && ! from 1.0.560; then
    by_mouse=yes
    say "release $tag: the keyboard does not reach the question in this release, Add is pressed with the mouse"
fi
shot() { import -window root "$shots/$1.png" > /dev/null 2>&1 || say "no screenshot $1"; }
window_up() { [ -n "$(xdotool search --onlyvisible --name '' 2> /dev/null | head -n 1)" ]; }
keys() { xdotool mousemove 640 400; xdotool key --clearmodifiers "$@"; }

# After a click: the list is not asked for before the answer; then the
# question is answered as a person does, with the keyboard (Tab to Add, then
# Return); then the list is asked for. $1 names the click for the screenshots, $2 is the list's path.
# Sets question=yes or no.
question=no
answer() {
    local label="$1" path="$2" end
    # The 15 s count from the app's window, so a slow start is not a quiet app.
    wait_for "the app's window" 180 window_up || fail
    end=$((SECONDS + 15))
    while [ "$SECONDS" -lt "$end" ]; do
        if asked "$path"; then
            if [ "$must_ask" = yes ]; then fail "$path was asked for within 15 s of the click, before anyone answered: $tag must ask first"; fi
            note "$tag asks for the list at once: it has no question (a release before 1.0.537)"
            question=no
            return 0
        fi
        sleep 0.5
    done
    shot "$label-1-question"
    note "$label: nothing was fetched for 15 s after the click"
    # The focus is moved to Add, Return presses it. Nothing else is tried:
    # a Cancel would drop the link and leave nothing to prove.
    if [ "$by_mouse" = yes ]; then
        # the middle of Add, on the 1280x800 screen this check makes
        xdotool mousemove 712 487
        sleep 1
        shot "$label-2-focused"
        xdotool click 1
    else
        for key in "${tabs[@]}"; do keys "$key"; sleep 1; done
        shot "$label-2-focused"
        keys Return
    fi
    shot "$label-3-answered"
    question=yes
}

server=''
xvfb=''
finish() {
    clean > /dev/null 2>&1
    [ -z "$server" ] || kill "$server" 2> /dev/null
    [ -z "$xvfb" ] || kill "$xvfb" 2> /dev/null
}
trap finish EXIT
fail() {
    [ -z "${1:-}" ] || say "FAILED: $1"
    if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then echo "- **failed**${1:+: $1}" >> "$GITHUB_STEP_SUMMARY"; fi
    report
    exit 1
}

for tool in Xvfb xdg-open xdg-mime python3 xdotool import; do
    command -v "$tool" > /dev/null 2>&1 || { say "no $tool on this machine"; exit 2; }
done
clean

rm -f "$port_file" "$requests"
python3 -I "$here/list-server.py" "$port_file" "$requests" > "$work/server.out" 2>&1 &
server=$!
wait_for 'the list server to name its port' 30 test -s "$port_file" || fail
base="http://127.0.0.1:$(cat "$port_file")"
say "the list is at $base"

display=:97
Xvfb "$display" -screen 0 1280x800x24 -nolisten tcp > "$work/xvfb.out" 2>&1 &
xvfb=$!
export DISPLAY="$display"
wait_for 'the screen' 30 test -S "/tmp/.X11-unix/X${display#:}" || fail

# 1. The app registers itself.
"$appimage" > "$work/app-1.out" 2>&1 &
first=$!
first_alive() { kill -0 "$first" 2> /dev/null; }
registered_or_dead() { registered || ! first_alive; }
wait_for 'the app to write its desktop entry and become the opener of both schemes' 180 registered_or_dead || fail
registered || fail 'the app ended before it registered'
wait_for 'the running app to hold its lock' 60 test -f "$data/instance.lock" || fail
running="$(count_ours)"
[ "$running" -ge 1 ] || fail 'no process of the app is found by its program'
note "the app wrote its desktop entry for the AppImage it runs from, and xdg-mime names it for ghostlane:// and proofkit://"

# 2. A click while it runs.
link="ghostlane://add/$base/first"
xdg-open "$link" > "$work/click-1.out" 2>&1 &
asked_first() { asked /first; }
kept_first() { kept "$base/first"; }
as_before() { [ "$(count_ours)" -eq "$running" ]; }
answer click-1 /first
wait_for 'the app to ask for the list of the click' 90 asked_first || fail
wait_for 'the list to be kept' 60 kept_first || fail
[ "$question" = yes ] && note 'click 1: the app showed its question, nothing was fetched until Add, then the list was asked for'
wait_for "the click's own process to end" 60 as_before || fail
first_alive || fail 'the app that was running is gone after the click'
shot click-1-4-kept
note 'a click while the app runs: the running app asked for the list and kept it; no second app stayed'

# 3. A click with no app running, by the older scheme. xdg-open stays until
#    the app it started ends, so it is left behind and ended with the app.
stop_ours || fail
link="proofkit://add/$base/second"
xdg-open "$link" > "$work/click-2.out" 2>&1 &
asked_second() { asked /second; }
kept_second() { kept "$base/second"; }
answer click-2 /second
wait_for 'an app started by the click to ask for the list' 180 asked_second || fail
wait_for 'the list to be kept' 60 kept_second || fail
[ "$question" = yes ] && note 'click 2: the app showed its question, nothing was fetched until Add, then the list was asked for'
[ "$(count_ours)" -eq "$running" ] || fail "$(count_ours) processes of the app run after a click with none running, where one app is $running"
handed=no
for p in $(ours); do
    if tr '\0' '\n' < "/proc/$p/cmdline" | grep -qFx "$link"; then handed=yes; fi
done
[ "$handed" = yes ] || fail 'the app the click started was not handed the link'
shot click-2-4-kept
note 'a click with no app running: xdg-open started the app with the link, and it asked for the list and kept it'

note "the app called itself: $(head -n 1 "$requests" | cut -f2)"
for path in /first /second; do
    note "$path was asked for $(grep -cF "$path	" "$requests") time(s)$(awk -F'\t' -v p="$path" '$1 == p { n++; if (n == 1) a = $3; b = $3 } END { if (n > 1) printf ", %.1f s from the first to the last", b - a }' "$requests")"
done
say passed
