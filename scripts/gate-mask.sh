#!/usr/bin/env bash
# Registers the gate's secret values with the runner's log masker. Run as the
# first step that holds them, in every job that holds them; masks are per job.
#
# GitHub masks a secret's whole value, and a pool is a whole comma list, so
# none of its entries on its own is masked until this says so. For every entry
# of GATE_TELEMOST_ROOMS, GATE_WBSTREAM_ROOMS, GATE_VKCALLS_ROOMS,
# GATE_MTSLINK_ROOMS, GATE_DION_ROOMS, GATE_KTALK_ROOMS and GATE_JITSI_HOSTS (commas or newlines separate,
# whitespace trimmed) it masks the entry, the entry without its query or
# fragment, and its last path segment - a room URL's id, which is what a log
# line that builds its own URL prints - and it masks GATE_WBSTREAM_TOKEN
# whole. An MTS Link entry is .../j/<owner>/<event>, two ids: the segment
# before the last, the account the room belongs to, is masked as well. A DION
# entry (the event link, dion://<slug> or the bare slug) has its slug masked
# in every form a log builds from it: bare, dion://<slug> and the event link.
# A Kontur Talk entry (https://<space>.ktalk.ru/<room>) is masked as the link,
# as <host>/<room>, as the host, as the space's label (the host's first label,
# three characters at least), as the room and as the room in lower case: the
# host and the label name the owner's space as much as the room does.
#
# Nothing shorter than six characters is registered: a mask that short shreds
# every log line it matches. gate-resolve.sh check refuses such a value before
# anything runs with it, so it never reaches the suite unmasked. It also
# refuses a Jitsi host with a scheme, a port or a path, so a host entry is
# exactly the string an error prints ("lookup <host>"), and an MTS Link entry
# that is anything but its join link, so its last two segments are its ids.
#
# Prints nothing but ::add-mask:: lines. Workflow-command data is unescaped by
# the runner (%25, %0D, %0A), so those three are escaped first; an unescaped %
# would have masked a different string.
set -euo pipefail

readonly MIN=6
readonly MIN_LABEL=3

# mask <value> [minimum length]
mask() {
  local v="$1"
  [ "${#v}" -ge "${2:-${MIN}}" ] || return 0
  v="${v//%/%25}"
  v="${v//$'\r'/%0D}"
  v="${v//$'\n'/%0A}"
  printf '::add-mask::%s\n' "${v}"
}

# mask_list <list> [owner]: with owner, the path segment before the last too.
mask_list() {
  local list="${1//$'\r'/,}"
  list="${list//$'\n'/,}"
  local -a parts
  local e base seg owner
  IFS=',' read -r -a parts <<<"${list}"
  for e in "${parts[@]}"; do
    e="${e#"${e%%[![:space:]]*}"}"
    e="${e%"${e##*[![:space:]]}"}"
    [ -n "${e}" ] || continue
    mask "${e}"
    base="${e%%[?#]*}"
    [ "${base}" = "${e}" ] || mask "${base}"
    base="${base%/}"
    seg="${base##*/}"
    [ "${seg}" = "${e}" ] || mask "${seg}"
    if [ "${2:-}" = owner ]; then
      owner="${base%/*}"
      owner="${owner##*/}"
      [ "${owner}" = "${seg}" ] || mask "${owner}"
    fi
  done
}

mask_list "${GATE_TELEMOST_ROOMS:-}"
mask_list "${GATE_WBSTREAM_ROOMS:-}"
mask_list "${GATE_JITSI_HOSTS:-}"
mask_list "${GATE_VKCALLS_ROOMS:-}"
mask_list "${GATE_MTSLINK_ROOMS:-}" owner
mask_list "${GATE_DION_ROOMS:-}"

# mask_dion <list>: the slug of each entry, as dion://<slug> and as the event link
# too (mask_list has masked the entry, its query-less form and its last segment).
mask_dion() {
  local list="${1//$'\r'/,}"
  list="${list//$'\n'/,}"
  local -a parts
  local e base seg
  IFS=',' read -r -a parts <<<"${list}"
  for e in "${parts[@]}"; do
    e="${e#"${e%%[![:space:]]*}"}"
    e="${e%"${e##*[![:space:]]}"}"
    [ -n "${e}" ] || continue
    base="${e%%[?#]*}"
    base="${base%/}"
    seg="${base##*/}"
    mask "dion://${seg}"
    mask "https://dion.vc/event/${seg}"
  done
}
mask_dion "${GATE_DION_ROOMS:-}"

# mask_ktalk <list>: every spelling of each room's link. gate-resolve.sh check
# holds an entry to https://<lower-case host>/<room>, so the cuts below are exact.
mask_ktalk() {
  local list="${1//$'\r'/,}"
  list="${list//$'\n'/,}"
  local -a parts
  local e rest host label room
  IFS=',' read -r -a parts <<<"${list}"
  for e in "${parts[@]}"; do
    e="${e#"${e%%[![:space:]]*}"}"
    e="${e%"${e##*[![:space:]]}"}"
    [ -n "${e}" ] || continue
    mask "${e}"
    rest="${e#https://}"
    host="${rest%%/*}"
    room="${rest#*/}"
    label="${host%%.*}"
    mask "${host}/${room}"
    mask "${host}"
    mask "${label}" "${MIN_LABEL}"
    mask "${room}"
    [ "${room,,}" = "${room}" ] || mask "${room,,}"
  done
}
mask_ktalk "${GATE_KTALK_ROOMS:-}"
token="${GATE_WBSTREAM_TOKEN:-}"
token="${token#"${token%%[![:space:]]*}"}"
token="${token%"${token##*[![:space:]]}"}"
if [ -n "${token}" ]; then mask "${token}"; fi
