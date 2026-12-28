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
# A VK Teams entry (https://calls.myteam.mail.ru/join/<hash>) is masked as the
# link and as the hash, each as given, lower-cased and percent-encoded.
# A Bitrix24 entry (https://<portal>/video/<alias>) gives away a company's
# portal: the link, <host>/video/<alias>, <host>/<alias>, the host, the host's
# first label and the alias are masked, each as given and lower-cased, the links
# percent-encoded too. GATE_BITRIX24_SESSION, a Cookie header's value, is masked
# whole and each cookie value of eight characters or more on its own, each as
# given, percent-decoded and percent-encoded. A GATE_BITRIX24_GUESTS entry, a
# guest of the portal, is masked as given.
# A Jitsi entry (<host> or <host>:<port>) is masked as given and without its
# port, and so are the addresses the host has now, IPv4 with dashes too: an
# error prints the name alone, an ICE trace the address.
#
# Nothing shorter than six characters is registered, since a mask that short
# shreds every log line it matches; only a space's or a portal's label and a
# Bitrix24 alias, which their services make shorter, are masked from three.
# gate-resolve.sh check refuses anything shorter before anything runs with it,
# so it never reaches the suite unmasked. It also
# refuses a Jitsi host with a scheme or a path, so what stands before an entry's
# colon is exactly the string an error prints ("lookup <host>"), and an MTS Link
# entry that is anything but its join link, so its last two segments are its ids.
#
# Prints nothing but ::add-mask:: lines. Workflow-command data is unescaped by
# the runner (%25, %0D, %0A), so those three are escaped first; an unescaped %
# would have masked a different string.
set -euo pipefail

readonly MIN=6
readonly MIN_LABEL=3
readonly MIN_COOKIE=8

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
mask_list "${GATE_BITRIX24_GUESTS:-}"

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

# mask_jitsi <list>: each host without its port, and the addresses it has.
mask_jitsi() {
  local list="${1//$'\r'/,}"
  list="${list//$'\n'/,}"
  local -a parts
  local e host address
  IFS=',' read -r -a parts <<<"${list}"
  for e in "${parts[@]}"; do
    e="${e#"${e%%[![:space:]]*}"}"
    e="${e%"${e##*[![:space:]]}"}"
    host="${e%%:*}"
    [ -n "${host}" ] || continue
    [ "${host}" = "${e}" ] || mask "${host}"
    while read -r address; do
      mask "${address}"
      [ "${address//./-}" = "${address}" ] || mask "${address//./-}"
    done < <(getent ahosts "${host}" 2>/dev/null | awk '{ print $1 }' | sort -u)
  done
}
mask_jitsi "${GATE_JITSI_HOSTS:-}"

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

# percent_encode <value>, percent_decode <value>: the spellings a URL gives a
# value in a log.
percent_encode() {
  local LC_ALL=C v="$1" out="" c i
  for ((i = 0; i < ${#v}; i++)); do
    c="${v:i:1}"
    case "${c}" in
      [A-Za-z0-9_.~-]) ;;
      *) printf -v c '%%%02X' "$(($(printf '%d' "'${c}") & 255))" ;;
    esac
    out+="${c}"
  done
  printf '%s' "${out}"
}

percent_decode() {
  local rest="$1" out="" c
  while [[ "${rest}" == *%* ]]; do
    out+="${rest%%\%*}"
    rest="${rest#*%}"
    if [[ "${rest}" =~ ^[0-9A-Fa-f]{2} ]]; then
      printf -v c '%b' "\\x${rest:0:2}"
      rest="${rest:2}"
    else
      c=%
    fi
    out+="${c}"
  done
  printf '%s' "${out}${rest}"
}

# mask_case <value> [minimum length]: as given and lower-cased.
mask_case() {
  mask "$1" "${2:-}"
  [ "${1,,}" = "$1" ] || mask "${1,,}" "${2:-}"
}

# mask_link <link> [minimum length]: as given, lower-cased, and both as a query
# value would carry them.
mask_link() {
  mask_case "$1"
  mask_case "$(percent_encode "$1")"
  [ "${1,,}" = "$1" ] || mask "$(percent_encode "${1,,}")"
}

# mask_vkteams <list>: gate-resolve.sh check holds an entry to the join link, so
# the last segment is the hash.
mask_vkteams() {
  local list="${1//$'\r'/,}"
  list="${list//$'\n'/,}"
  local -a parts
  local e base
  IFS=',' read -r -a parts <<<"${list}"
  for e in "${parts[@]}"; do
    e="${e#"${e%%[![:space:]]*}"}"
    e="${e%"${e##*[![:space:]]}"}"
    [ -n "${e}" ] || continue
    base="${e%%[?#]*}"
    base="${base%/}"
    mask_link "${e}"
    [ "${base}" = "${e}" ] || mask_link "${base}"
    mask_case "${base##*/}"
  done
}
mask_vkteams "${GATE_VKTEAMS_ROOMS:-}"

# mask_bitrix24 <list>: every spelling of each conference's link and of the
# portal it is on.
mask_bitrix24() {
  local list="${1//$'\r'/,}"
  list="${list//$'\n'/,}"
  local -a parts
  local e base rest host alias
  IFS=',' read -r -a parts <<<"${list}"
  for e in "${parts[@]}"; do
    e="${e#"${e%%[![:space:]]*}"}"
    e="${e%"${e##*[![:space:]]}"}"
    [ -n "${e}" ] || continue
    base="${e%%[?#]*}"
    base="${base%/}"
    rest="${base#*://}"
    host="${rest%%/*}"
    alias="${base##*/}"
    mask_link "${e}"
    [ "${base}" = "${e}" ] || mask_link "${base}"
    mask_case "${rest}"
    mask_case "${host}/${alias}"
    mask_case "${host}"
    mask_case "${host%%.*}" "${MIN_LABEL}"
    mask_case "${alias}" "${MIN_LABEL}"
  done
}
mask_bitrix24 "${GATE_BITRIX24_ROOMS:-}"

# mask_secret <value>: as given, percent-decoded and percent-encoded.
mask_secret() {
  local decoded
  decoded="$(percent_decode "$1")"
  mask "$1"
  [ "${decoded}" = "$1" ] || mask "${decoded}"
  mask "$(percent_encode "$1")"
  [ "${decoded}" = "$1" ] || mask "$(percent_encode "${decoded}")"
}

# mask_session <value>: the session whole (a comma may be part of it, so it is
# not split as a pool is; a mask is one line), then each cookie value.
mask_session() {
  local line part value
  local -a parts
  while IFS= read -r line || [ -n "${line}" ]; do
    line="${line#"${line%%[![:space:]]*}"}"
    line="${line%"${line##*[![:space:]]}"}"
    [ -n "${line}" ] || continue
    mask_secret "${line}"
    IFS=';' read -r -a parts <<<"${line}"
    for part in "${parts[@]}"; do
      # A part with no "=" is a value with no name, and masked as one.
      value="${part#*=}"
      value="${value#"${value%%[![:space:]]*}"}"
      value="${value%"${value##*[![:space:]]}"}"
      value="${value#\"}"
      value="${value%\"}"
      [ "${#value}" -ge "${MIN_COOKIE}" ] || continue
      mask_secret "${value}"
    done
  done <<<"${1//$'\r'/$'\n'}"
}
mask_session "${GATE_BITRIX24_SESSION:-}"
token="${GATE_WBSTREAM_TOKEN:-}"
token="${token#"${token%%[![:space:]]*}"}"
token="${token%"${token##*[![:space:]]}"}"
if [ -n "${token}" ]; then mask "${token}"; fi
