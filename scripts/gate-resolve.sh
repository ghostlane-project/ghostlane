#!/usr/bin/env bash
# What one run of the release gate tests, and whether a leg holds what it needs.
#
#   gate-resolve.sh               key=value lines for $GITHUB_OUTPUT (gate.yml, resolve)
#   gate-resolve.sh check <leg>   exit 1, naming the secret, when a leg's secrets are
#                                 missing or malformed (gate.yml, every suite leg)
#
# Resolve reads the run from the environment the workflow step sets:
#   GATE_EVENT                  github.event_name
#   GATE_CALL_MODE              inputs.mode; set only by a caller (release.yml
#                               passes "release"). Inside a called workflow the
#                               github context is the caller's, so the event says
#                               workflow_dispatch for a release: the mode input is
#                               what tells the two apart.
#   GATE_CALL_ENGINE_SHA, GATE_CALL_ENGINE_VERSION, GATE_CALL_APP_VERSION,
#   GATE_CALL_SKIP, GATE_CALL_SKIP_REASON, GATE_CALL_SEVERITY   the caller's inputs
#   GATE_CALL_DRY               inputs.dry: the caller signs nothing, uploads to
#                               no store and publishes nothing (release.yml says
#                               so for every such run), so no leg is walked
#   GATE_ENGINE_REF, GATE_PROVIDERS, GATE_TRANSPORTS            a manual run's inputs
#   GATE_OWN_RUNNER_PROVIDERS   the repository variable of that name: the providers
#                               whose leg runs on the project's own runner
#                               (scripts/gate-runner/); empty, every leg runs on
#                               GitHub's
#   GITHUB_REF, GITHUB_REF_NAME, GITHUB_SHA, GH_TOKEN
#
# and writes:
#   mode                        release | scheduled (the daily run) | pin (a push
#                               that touched the pin or the gate) | manual
#   engine_repository, engine_sha, engine_short, engine_version, engine_pinned,
#   engine_on_proofkit, engine_proofkit_ahead_by, go_version
#   app_version, current_tag    current_tag is v<app_version> for a release, else empty
#   severity                    compare severity: warn unless a caller asks for fail
#   skip                        true for a release dispatched with gate: skip, and
#                               for every dry run: neither walks a leg, and the
#                               verdict writes the skipped report
#   dry                         true when the run may join no live room: the
#                               caller said so, or the run is the gate's own (a
#                               push, a manual run, the schedule) on a branch
#                               under rust/, where the Rust core is integrated.
#                               A release called from there without dry is a run
#                               that signs, and walks its legs as on main
#   dry_reason                  the one sentence a dry run's skipped report
#                               carries; empty when the run is not dry
#   limited                     true when a manual run left a default provider out
#                               or named its transports
#   providers, transports
#   legs                        {"include":[{"provider":"jitsi","runner":"ubuntu-latest"},...]},
#                               one per provider the run walks; runner is what
#                               the leg's runs-on takes
#   rust_own                    the RUST_ONLY_PROVIDERS (dion, ktalk, vkteams, bitrix24) whose
#                               live leg of the Rust client runs on the project's own runner in
#                               this run, comma-separated, empty when none: the
#                               rule of the legs above (the variable names the
#                               carrier and the ref is one the runner lists), so
#                               it is empty whenever the legs all run on GitHub's.
#                               gate.yml hands it to gate-rust-live.yml
#
# Outputs carry no secret: this job holds none. The legs check their own.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/gate-api.sh
. "${here}/gate-api.sh"

# PROVIDERS is every provider a leg can be named for; DEFAULT_PROVIDERS is the
# legs of a run that names none: a release, the daily run, a pin push and a
# manual run with no providers. wbstream, telemost, salutejazz and vkcalls are
# in the first alone, and each runs when a manual run names it. WB Stream closed to the
# public on 2026-10-10 and answers every join 401, so its leg can only fail.
# Telemost carried guests' streams at a trickle from about 2026-10-01
# (olcrtc#58) until the engine of olcrtc#113, which says of few frames that they
# are keyframes. Lists hand out none of its rooms yet, so it stays a leg by name. On
# 2026-11-29 SaluteJazz stopped making rooms for guests without an account: the
# service answers 403 {"code":"FORBIDDEN","message":"anonymous rooms are
# disabled"}, and the leg makes its own anonymous rooms at run time, so it can
# only fail, for a reason no release fixes. On 2026-12-02 VK stopped admitting
# guests to calls: it ended the guests' sessions call by call and answers a
# guest's preview of a call with error 960, "Call requires auth: anonymous calls
# are disabled"; the leg joins a call as a guest, so it can only fail too.
readonly PROVIDERS=(jitsi telemost wbstream salutejazz vkcalls mtslink)
readonly DEFAULT_PROVIDERS=(jitsi mtslink)
# Carriers with a live leg of the Rust client alone (gate-rust-live.yml) and no Go
# suite leg: a run cannot name one as a provider, but its secret is checked here and
# GATE_OWN_RUNNER_PROVIDERS may name it.
readonly RUST_ONLY_PROVIDERS=(dion ktalk vkteams bitrix24)

# Where a leg runs. GitHub's runners reach the Russian meeting services over a
# path that is several times slower than the one from Europe (docs/dev/release-gate.md,
# "Where the legs run"), so the project keeps a runner of its own for the legs
# the repository variable GATE_OWN_RUNNER_PROVIDERS names. That runner takes a
# job only from the workflows in its list (scripts/gate-runner/allowed-workflows):
# the gate on main and a release on each ref below. From any other ref it would
# end the job, so from there every leg stays on GitHub's.
readonly OWN_RUNNER_REFS=(refs/heads/main refs/heads/rust/all)
readonly OWN_RUNNER='["self-hosted","gl-gate"]'
readonly HOSTED_RUNNER='"ubuntu-latest"'
# What the skipped report of a dry run says, word for word
# (scripts/test-release-dry.sh holds the copy it is compared with).
readonly DRY_REASON="dry run: nothing is signed, uploaded to a store or published, and no live room is joined"
# Masks shorter than this shred every log line they match (gate-mask.sh).
readonly MIN=6
readonly MIN_TOKEN=16
# A Kontur Talk space's label and a Bitrix24 portal's label are secrets of their
# own and are masked on their own (gate-mask.sh, gate-scrub.py): three characters
# is the least that is worth it.
readonly MIN_LABEL=3
# The shortest cookie value of a portal session that is masked on its own
# (gate-mask.sh, gate-scrub.py): a shorter one is a flag or a language code.
readonly MIN_COOKIE=8

die() {
  echo "::error title=Release gate::$*" >&2
  exit 1
}

err() {
  echo "::error title=Release gate secret::$*" >&2
}

trim() {
  local s="$1"
  s="${s#"${s%%[![:space:]]*}"}"
  printf '%s' "${s%"${s##*[![:space:]]}"}"
}

# entries <list>: trimmed, non-empty entries, one per line; commas and
# newlines both separate.
entries() {
  local list="${1//$'\r'/,}"
  list="${list//$'\n'/,}"
  local -a parts
  local e
  IFS=',' read -r -a parts <<<"${list}"
  for e in "${parts[@]}"; do
    e="$(trim "${e}")"
    if [ -n "${e}" ]; then printf '%s\n' "${e}"; fi
  done
}

# field <key> <key=value lines>
field() {
  awk -v k="$1" 'index($0, k "=") == 1 { print substr($0, length(k) + 2); exit }' <<<"$2"
}

one_line() {
  case "$2" in
    *$'\n'* | *$'\r'*) die "$1 must be a single line" ;;
  esac
}

resolve() {
  local mode="${GATE_CALL_MODE:-}"
  if [ -n "${mode}" ]; then
    [ "${mode}" = release ] || die "mode '${mode}' is not one a caller can ask for (release)"
  else
    case "${GATE_EVENT:-}" in
      schedule) mode=scheduled ;;
      push) mode=pin ;;
      workflow_dispatch) mode=manual ;;
      *) die "no gate mode for the event '${GATE_EVENT:-}'" ;;
    esac
  fi

  # Dry: the caller's word, or the gate's own run on a branch under rust/. A
  # caller's dry that is not plainly false is dry, so a value this cannot read
  # opens no room.
  local dry=false dry_reason=""
  case "${GATE_CALL_DRY:-false}" in
    false) ;;
    *) dry=true ;;
  esac
  if [ "${mode}" != release ]; then
    case "${GITHUB_REF:-}" in
      refs/heads/rust/*) dry=true ;;
    esac
  fi

  local skip=false reason
  if [ "${dry}" = true ]; then
    # Before the break-glass skip: a dry run needs no gate_reason, its reason
    # is the fixed one.
    skip=true
    dry_reason="${DRY_REASON}"
  elif [ "${mode}" = release ] && [ "${GATE_CALL_SKIP:-false}" = true ]; then
    skip=true
    reason="$(trim "${GATE_CALL_SKIP_REASON:-}")"
    [ -n "${reason}" ] || die "gate: skip needs a gate_reason; the release notes print it"
  fi

  local pin app_version current_tag=""
  if [ "${mode}" = release ]; then
    [[ "${GATE_CALL_ENGINE_SHA:-}" =~ ^[0-9a-f]{40}$ ]] || die "engine_sha must be a 40-hex commit"
    app_version="${GATE_CALL_APP_VERSION:-}"
    [ -n "${app_version}" ] || die "app_version is empty"
    one_line app_version "${app_version}"
    current_tag="v${app_version}"
    # The caller resolved the pin on the same commit; a disagreement means the
    # caller passed something else, and the gate would test the wrong engine.
    pin="$("${here}/olcrtc-pin.sh")"
    [ "$(field olcrtc_sha "${pin}")" = "${GATE_CALL_ENGINE_SHA}" ] ||
      die "the caller passed engine ${GATE_CALL_ENGINE_SHA:0:12}, but scripts/cores-pins.sh on this commit pins $(field olcrtc_rev "${pin}")"
    if [ -n "${GATE_CALL_ENGINE_VERSION:-}" ] && [ "${GATE_CALL_ENGINE_VERSION}" != "$(field olcrtc_version "${pin}")" ]; then
      die "the caller passed engine version ${GATE_CALL_ENGINE_VERSION}, but scripts/cores-pins.sh says $(field olcrtc_version "${pin}")"
    fi
  else
    app_version="${GITHUB_REF_NAME:-local}@${GITHUB_SHA:0:7}"
    one_line app_version "${app_version}"
    if [ "${mode}" = manual ] && [ -n "$(trim "${GATE_ENGINE_REF:-}")" ]; then
      pin="$("${here}/olcrtc-pin.sh" --ref "$(trim "${GATE_ENGINE_REF}")")"
    else
      pin="$("${here}/olcrtc-pin.sh")"
    fi
  fi

  local repo sha version
  repo="$(field olcrtc_repository "${pin}")"
  sha="$(field olcrtc_sha "${pin}")"
  version="$(field olcrtc_version "${pin}")"

  local severity=warn
  if [ "${mode}" = release ] && [ -n "${GATE_CALL_SEVERITY:-}" ]; then
    severity="${GATE_CALL_SEVERITY}"
  fi
  case "${severity}" in warn | fail) ;; *) die "compare_severity must be warn or fail" ;; esac

  local -a providers=() picked
  local limited=false transports="" p t
  if [ "${mode}" = manual ] && [ -n "$(trim "${GATE_PROVIDERS:-}")" ]; then
    mapfile -t picked < <(entries "${GATE_PROVIDERS}")
    for p in "${picked[@]}"; do
      case " ${PROVIDERS[*]} " in
        *" ${p} "*) ;;
        *) die "unknown provider '${p}' (jitsi, telemost, wbstream, salutejazz, vkcalls, mtslink)" ;;
      esac
    done
    for p in "${PROVIDERS[@]}"; do
      case " ${picked[*]} " in *" ${p} "*) providers+=("${p}") ;; esac
    done
  else
    providers=("${DEFAULT_PROVIDERS[@]}")
  fi
  [ "${#providers[@]}" -gt 0 ] || die "no provider chosen"
  # A default leg left out is what limits a run; wbstream, telemost,
  # salutejazz or vkcalls on top of them all leave none out.
  for p in "${DEFAULT_PROVIDERS[@]}"; do
    case " ${providers[*]} " in *" ${p} "*) ;; *) limited=true ;; esac
  done
  if [ "${mode}" = manual ] && [ -n "$(trim "${GATE_TRANSPORTS:-}")" ]; then
    mapfile -t picked < <(entries "${GATE_TRANSPORTS}")
    for t in "${picked[@]}"; do
      [[ "${t}" =~ ^[a-z0-9]+$ ]] || die "'${t}' is not a transport name"
    done
    transports="$(printf '%s\n' "${picked[@]}" | awk '!seen[$0]++' | paste -sd, -)"
    limited=true
  fi

  local -a own=()
  local ref
  if [ -n "$(trim "${GATE_OWN_RUNNER_PROVIDERS:-}")" ]; then
    mapfile -t picked < <(entries "${GATE_OWN_RUNNER_PROVIDERS}")
    for p in "${picked[@]}"; do
      case " ${PROVIDERS[*]} ${RUST_ONLY_PROVIDERS[*]} " in
        *" ${p} "*) ;;
        *) die "the variable GATE_OWN_RUNNER_PROVIDERS names '${p}', which is no provider (jitsi, telemost, wbstream, salutejazz, vkcalls, mtslink, dion, ktalk, vkteams, bitrix24)" ;;
      esac
    done
    for ref in "${OWN_RUNNER_REFS[@]}"; do
      if [ "${GITHUB_REF:-}" = "${ref}" ]; then
        own=("${picked[@]}")
      fi
    done
  fi

  # The pin can predate the gate (aaffe1e0 does): no internal/gate, no suite.
  # A skipped release does not run it, so it does not need it either.
  if [ "${skip}" = false ]; then
    local path code
    local -a paths
    mapfile -t paths < <("${here}/gate-run.sh" paths)
    [ "${#paths[@]}" -gt 0 ] || die "gate-run.sh names no engine paths to check"
    for path in "${paths[@]}"; do
      code="$(gate_api_status "repos/${repo}/contents/${path}?ref=${sha}")"
      case "${code}" in
        200) ;;
        404)
          die "engine ${sha:0:12} (${version}) has no ${path}: it predates the release gate. Re-pin to an engine commit that carries internal/gate (OLCRTC_VERSION in scripts/cores-pins.sh; docs/dev/release-gate.md, Re-pinning). Until then a release passes only with gate: skip and a reason."
          ;;
        *) die "could not tell whether engine ${sha:0:12} carries ${path} (HTTP ${code})" ;;
      esac
    done
  fi

  # jitsi's server is containers the job starts with sudo (gate-jitsi.sh); the
  # project's own runner gives a job neither.
  case " ${own[*]:-} " in
    *" jitsi "*) echo "gate: the jitsi leg stays on GitHub's runner: it starts its server with sudo and Docker" >&2 ;;
  esac
  local -a on_own=()
  for p in "${own[@]}"; do
    [ "${p}" = jitsi ] || on_own+=("${p}")
  done
  own=("${on_own[@]}")

  local legs
  legs="$(jq -cn --argjson own "${OWN_RUNNER}" --argjson hosted "${HOSTED_RUNNER}" --arg on_own " ${own[*]:-} " \
    '{include: [$ARGS.positional[] | . as $p
      | {provider: $p, runner: (if ($on_own | contains(" " + $p + " ")) then $own else $hosted end)}]}' \
    --args "${providers[@]}")"

  # The Rust-only carriers have no leg above; their live leg of the Rust client
  # (gate-rust-live.yml) is routed by the same list, so `own` already holds the
  # ref check.
  local -a rust_own=()
  for p in "${RUST_ONLY_PROVIDERS[@]}"; do
    case " ${own[*]:-} " in
      *" ${p} "*) rust_own+=("${p}") ;;
    esac
  done

  local where=""
  if [ "${#own[@]}" -gt 0 ]; then
    where=" (on the project's own runner: ${own[*]})"
  fi
  echo "gate: ${mode}, engine ${sha:0:12} (${version}), app ${app_version}, legs ${providers[*]}${where}${transports:+, transports ${transports}}, skip ${skip}, dry ${dry}" >&2
  printf '%s\n' \
    "mode=${mode}" \
    "engine_repository=${repo}" \
    "engine_sha=${sha}" \
    "engine_short=${sha:0:12}" \
    "engine_version=${version}" \
    "engine_pinned=$(field olcrtc_pinned "${pin}")" \
    "engine_on_proofkit=$(field olcrtc_on_proofkit "${pin}")" \
    "engine_proofkit_ahead_by=$(field olcrtc_proofkit_ahead_by "${pin}")" \
    "go_version=$(field go_version "${pin}")" \
    "app_version=${app_version}" \
    "current_tag=${current_tag}" \
    "severity=${severity}" \
    "skip=${skip}" \
    "dry=${dry}" \
    "dry_reason=${dry_reason}" \
    "limited=${limited}" \
    "providers=$(printf '%s\n' "${providers[@]}" | paste -sd, -)" \
    "transports=${transports}" \
    "legs=${legs}" \
    "rust_own=$(printf '%s\n' "${rust_own[@]:-}" | paste -sd, -)"
}

# describe <secret>: what belongs in it, for the error that says it is missing.
describe() {
  case "$1" in
    GATE_TELEMOST_ROOMS) echo "Telemost room ids or links, comma-separated; the gate joins the first" ;;
    GATE_WBSTREAM_ROOMS) echo "WB Stream room ids, comma-separated; the gate joins the first" ;;
    GATE_WBSTREAM_TOKEN) echo "a WB Stream account access token; WB refuses a guest as the first participant of an idle room" ;;
    GATE_JITSI_HOSTS) echo "Jitsi hosts, <name> or <name>:<port>, comma-separated" ;;
    GATE_VKCALLS_ROOMS) echo "VK Calls join links (https://vk.ru/call/join/<id>), comma-separated; the gate joins the first, which must already be a SERVER-topology call" ;;
    GATE_MTSLINK_ROOMS) echo "MTS Link join links (https://my.mts-link.ru/j/<owner>/<event>), comma-separated; the gate joins the first, which must be a permanent meeting's" ;;
    GATE_KTALK_ROOMS) echo "Kontur Talk room links (https://<space>.ktalk.ru/<room>, lower case, https only), comma-separated; the Rust client's live leg joins the first" ;;
    GATE_DION_ROOMS) echo "DION event links (https://dion.vc/event/<slug>; dion://<slug> or the bare slug also read), comma-separated; the Rust client's live leg joins the first" ;;
    GATE_VKTEAMS_ROOMS) echo "VK Teams join links (https://calls.myteam.mail.ru/join/<hash>), comma-separated; the Rust client's live leg joins the first" ;;
    GATE_BITRIX24_ROOMS) echo "Bitrix24 conference links (https://<portal>/video/<alias>), comma-separated; the Rust client's live leg joins the first" ;;
    GATE_BITRIX24_SESSION) echo "a signed-in session of the portal, a Cookie header's value (NAME=value; NAME=value)" ;;
    GATE_BITRIX24_GUESTS) echo "guests of the portal the client comes back as, comma-separated values of the cookie BITRIX_CALL_HASH" ;;
  esac
}

# check_list <provider> <secret> <required|optional> <kind of entry>. Messages
# name the secret and the entry's position, never a value.
check_list() {
  local provider="$1" name="$2" need="$3" kind="$4"
  local -a items
  local e base seg owner host label i=0 bad=0
  mapfile -t items < <(entries "${!name:-}")
  if [ "${#items[@]}" -eq 0 ]; then
    if [ "${need}" = required ]; then
      err "the ${provider} leg needs the repository secret ${name} ($(describe "${name}")). A missing secret fails the leg; it is never skipped."
      return 1
    fi
    return 0
  fi
  for e in "${items[@]}"; do
    i=$((i + 1))
    case "${kind}" in
      room)
        base="${e%%[?#]*}"
        base="${base%/}"
        seg="${base##*/}"
        if [[ "${e}" =~ [[:space:]] ]]; then
          err "${name}, entry ${i}: contains whitespace"
          bad=1
        elif [ "${#seg}" -lt "${MIN}" ]; then
          err "${name}, entry ${i}: the room id is shorter than ${MIN} characters, too short to mask in a log"
          bad=1
        fi
        ;;
      event)
        # An MTS Link join link and nothing else. gate-mask.sh and
        # gate-scrub.py take the event from the last path segment and the
        # owner from the one before it; the engine reads the two segments
        # behind the first /j/ of the path, and lets /session/<id> follow
        # them. Only in this shape are those always the same two, so no id
        # runs unmasked or leaves unscrubbed.
        base="${e%%[?#]*}"
        base="${base%/}"
        seg="${base##*/}"
        owner="${base%/*}"
        owner="${owner##*/}"
        if [[ "${e}" =~ [[:space:]] ]]; then
          err "${name}, entry ${i}: contains whitespace"
          bad=1
        elif [[ ! "${base}" =~ ^https?://[^/]+/j/[^/]+/[^/]+$ ]]; then
          err "${name}, entry ${i}: not a join link (https://<host>/j/<owner>/<event>, nothing behind the event)"
          bad=1
        elif [ "${#seg}" -lt "${MIN}" ]; then
          err "${name}, entry ${i}: the event id is shorter than ${MIN} characters, too short to mask in a log"
          bad=1
        elif [ "${#owner}" -lt "${MIN}" ]; then
          err "${name}, entry ${i}: the owner id is shorter than ${MIN} characters, too short to mask in a log"
          bad=1
        fi
        ;;
      dion)
        # A DION room as the lists carry it: the bare slug, or its event link
        # (dion:// also reads). gate-mask.sh and gate-scrub.py take the slug from
        # the last path segment, so nothing may stand behind it. The text of the
        # entry is never printed, and neither is the slug.
        base="${e%%[?#]*}"
        base="${base%/}"
        seg="${base##*/}"
        if [[ "${e}" =~ [[:space:]] ]]; then
          err "${name}, entry ${i}: contains whitespace"
          bad=1
        elif ! [[ "${base,,}" =~ ^(https://dion\.vc/event/|dion://)?[a-z0-9_-]+$ ]]; then
          err "${name}, entry ${i}: not a DION event link (https://dion.vc/event/<slug>, dion://<slug> or the bare slug, nothing behind the slug)"
          bad=1
        elif [ "${#seg}" -lt "${MIN}" ]; then
          err "${name}, entry ${i}: the slug is shorter than ${MIN} characters, too short to mask in a log"
          bad=1
        fi
        ;;
      ktalk)
        # A Kontur Talk room as the pool carries it: https://<space>.ktalk.ru/<room>,
        # lower case where the host is concerned, nothing before or behind it.
        # gate-mask.sh and gate-scrub.py take the host, the space's label and the
        # room from exactly this shape. The text of the entry is never printed, and
        # neither is a part of it.
        if [[ "${e}" =~ [[:space:]] ]]; then
          err "${name}, entry ${i}: contains whitespace"
          bad=1
        elif ! [[ "${e}" =~ ^https://([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)\.ktalk\.ru/([A-Za-z0-9_-]{3,64})$ ]]; then
          err "${name}, entry ${i}: not a Kontur Talk room link (https://<space>.ktalk.ru/<room>, the host in lower case, nothing behind the room)"
          bad=1
        elif [ "${#BASH_REMATCH[3]}" -lt "${MIN}" ]; then
          err "${name}, entry ${i}: the room is shorter than ${MIN} characters, too short to mask in a log"
          bad=1
        elif [ "${#BASH_REMATCH[1]}" -lt "${MIN_LABEL}" ]; then
          err "${name}, entry ${i}: the space's label is shorter than ${MIN_LABEL} characters, too short to mask in a log"
          bad=1
        fi
        ;;
      vkteams)
        # A VK Teams join link and nothing else: gate-mask.sh and gate-scrub.py
        # take the hash from the last path segment.
        if [[ "${e}" =~ [[:space:]] ]]; then
          err "${name}, entry ${i}: contains whitespace"
          bad=1
        elif ! [[ "${e}" =~ ^https://calls\.myteam\.mail\.ru/join/([A-Za-z0-9_-]{1,128})/?$ ]]; then
          err "${name}, entry ${i}: not a VK Teams join link (https://calls.myteam.mail.ru/join/<hash>, nothing behind the hash)"
          bad=1
        elif [ "${#BASH_REMATCH[1]}" -lt "${MIN}" ]; then
          err "${name}, entry ${i}: the hash is shorter than ${MIN} characters, too short to mask in a log"
          bad=1
        fi
        ;;
      bitrix24)
        # A conference link as the engine reads one. gate-mask.sh and
        # gate-scrub.py take the portal's host, its first label and the alias
        # from exactly this shape. The host may be written in any case. The
        # text of the entry is never printed, and neither is a part of it.
        host="${e#https://}"
        host="${host%%/*}"
        label="${host%%.*}"
        if [[ "${e}" =~ [[:space:]] ]]; then
          err "${name}, entry ${i}: contains whitespace"
          bad=1
        elif ! [[ "${e}" =~ ^https://[^/]+/video/[A-Za-z0-9]{4,32}/?$ ]] ||
          ! [[ "${host,,}" =~ ^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.bitrix24\.(ru|by|kz|com|de|eu|es|fr|it|pl|uk|in|com\.br|com\.tr)$ ]]; then
          err "${name}, entry ${i}: not a Bitrix24 conference link (https://<portal>/video/<alias>, the portal a bitrix24 host, the alias 4 to 32 letters and digits, nothing behind it)"
          bad=1
        elif [ "${#label}" -lt "${MIN_LABEL}" ]; then
          err "${name}, entry ${i}: the portal's label is shorter than ${MIN_LABEL} characters, too short to mask in a log"
          bad=1
        fi
        ;;
      host)
        # A host, with its port when it does not answer on 443, and nothing
        # else. A Go error prints the name without the port ("lookup <host>",
        # "certificate is valid for ..., not <host>"): gate-mask.sh and
        # gate-scrub.py take it from exactly this shape, so the name alone has
        # to be long enough.
        if [[ ! "${e}" =~ ^([A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?)(:([1-9][0-9]{0,4}))?$ ]] ||
          [ "${BASH_REMATCH[4]:-443}" -gt 65535 ]; then
          err "${name}, entry ${i}: not a host name, with its port or without (no scheme, no path)"
          bad=1
        elif [ "${#BASH_REMATCH[1]}" -lt "${MIN}" ]; then
          err "${name}, entry ${i}: the host is shorter than ${MIN} characters, too short to mask in a log"
          bad=1
        fi
        ;;
    esac
  done
  return "${bad}"
}

check_token() {
  local provider="$1" name="$2" value
  value="$(trim "${!name:-}")"
  if [ -z "${value}" ]; then
    err "the ${provider} leg needs the repository secret ${name} ($(describe "${name}")). A missing secret fails the leg; it is never skipped."
    return 1
  fi
  if [[ "${value}" =~ [[:space:]] ]]; then
    err "${name}: contains whitespace"
    return 1
  fi
  if [ "${#value}" -lt "${MIN_TOKEN}" ]; then
    err "${name}: shorter than ${MIN_TOKEN} characters, which no access token is"
    return 1
  fi
}

# check_session <provider> <secret>: a Cookie header's value. The message never
# quotes it.
check_session() {
  local provider="$1" name="$2" value part long=0 bad=0
  local -a parts
  value="$(trim "${!name:-}")"
  if [ -z "${value}" ]; then
    err "the ${provider} leg needs the repository secret ${name} ($(describe "${name}")). A missing secret fails the leg; it is never skipped."
    return 1
  fi
  case "${value}" in
    *$'\n'* | *$'\r'*) bad=1 ;;
  esac
  mapfile -t -d ';' parts < <(printf '%s' "${value}")
  for part in "${parts[@]}"; do
    part="$(trim "${part}")"
    # A part with no "=" is no pair, but a browser may send one.
    case "${part}" in *=*) ;; *) continue ;; esac
    [[ "${part}" =~ ^[^=[:space:]:,]+= ]] || bad=1
    part="${part#*=}"
    if [ "${#part}" -ge "${MIN_COOKIE}" ]; then long=1; fi
  done
  if [ "${bad}" -ne 0 ] || [ "${long}" -eq 0 ]; then
    err "${name}: not a Cookie header's value on one line (NAME=value; NAME=value, without the word Cookie) with at least one value of ${MIN_COOKIE} characters or more"
    return 1
  fi
}

check() {
  local provider="${1:-}" bad=0
  case "${provider}" in
    jitsi)
      check_list jitsi GATE_JITSI_HOSTS optional host || bad=1
      ;;
    telemost)
      check_list telemost GATE_TELEMOST_ROOMS required room || bad=1
      ;;
    wbstream)
      check_list wbstream GATE_WBSTREAM_ROOMS required room || bad=1
      check_token wbstream GATE_WBSTREAM_TOKEN || bad=1
      ;;
    salutejazz)
      # The suite makes a fresh room per pair through Sber's anonymous create
      # call: no pool, no token, nothing here to check.
      echo "the salutejazz leg needs no secret: the suite makes its own rooms" >&2
      return 0
      ;;
    vkcalls)
      # Guests join by link, so no token; the room itself is the secret.
      check_list vkcalls GATE_VKCALLS_ROOMS required room || bad=1
      ;;
    mtslink)
      # As vkcalls: a guest joins a permanent meeting by its link, no token.
      check_list mtslink GATE_MTSLINK_ROOMS required event || bad=1
      ;;
    dion)
      # The Rust client's live leg: a guest joins by the event, no token; the
      # room is the secret.
      check_list dion GATE_DION_ROOMS required dion || bad=1
      ;;
    ktalk)
      # The Rust client's live leg: a guest joins by the room's link, no token; the
      # room, its space and its host are the secret.
      check_list ktalk GATE_KTALK_ROOMS required ktalk || bad=1
      ;;
    vkteams)
      # The Rust client's live leg: a guest joins by the link, no token; the
      # call is the secret.
      check_list vkteams GATE_VKTEAMS_ROOMS required vkteams || bad=1
      ;;
    bitrix24)
      # The Rust client's live leg: the server is the conference's host and
      # asks the portal for its pair with the session; the client is a guest.
      check_list bitrix24 GATE_BITRIX24_ROOMS required bitrix24 || bad=1
      check_session bitrix24 GATE_BITRIX24_SESSION || bad=1
      ;;
    *) die "usage: gate-resolve.sh check <jitsi|telemost|wbstream|salutejazz|vkcalls|mtslink|dion|ktalk|vkteams|bitrix24>" ;;
  esac
  [ "${bad}" -eq 0 ] || exit 1
  echo "the ${provider} leg's secrets are in place" >&2
}

case "${1:-}" in
  "") resolve ;;
  check) check "${2:-}" ;;
  *) die "usage: gate-resolve.sh [check <provider>]" ;;
esac
