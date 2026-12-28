#!/usr/bin/env bash
# The engine's side of the release gate, in one file.
#
# Every engine flag, environment name, build tag, path, command and file name
# the app's gate depends on is spelled here and nowhere else, so aligning the
# app with the engine is an edit of this file alone. The workflow
# (.github/workflows/gate.yml) and the other gate scripts call it.
#
# The contract, from the engine plan (the olcbox repository,
# docs/superpowers/plans/2026-09-15-release-gate-engine.md: Task 13, Task 14,
# Task 15 and "Amendments 2026-09-18" A1-A9):
#
#   paths a revision must carry   internal/gate, cmd/gate-report
#   the suite                     go test ./internal/gate -run '^TestGate$' -v
#   flags                         -olcrtc.gate                  run it at all
#                                 -olcrtc.gate-target=local     a server the suite starts
#                                 -olcrtc.gate-dir=<ABSOLUTE>   report and scrubbed logs
#                                 -olcrtc.gate-providers=<one>  this leg's provider
#                                 -olcrtc.gate-clients=<one>    cli or mobile (A8)
#                                 -olcrtc.gate-transports=<l>   only when a manual run asks
#                                 -olcrtc.gate-dry              print the plan, run nothing
#   build per flavour (A8)        cli: no tags; mobile: -tags olcrtc_lean
#   environment (A2, A5, A7)      OLCRTC_GATE_TELEMOST_ROOMS, OLCRTC_GATE_WBSTREAM_ROOMS,
#                                 OLCRTC_GATE_WBSTREAM_TOKEN, OLCRTC_GATE_JITSI_HOSTS,
#                                 OLCRTC_GATE_VKCALLS_ROOMS, OLCRTC_GATE_MTSLINK_ROOMS, and for the live Rust leg only
#                                 OLCRTC_GATE_DION_ROOMS, OLCRTC_GATE_KTALK_ROOMS, OLCRTC_GATE_VKTEAMS_ROOMS,
#                                 OLCRTC_GATE_BITRIX24_ROOMS, OLCRTC_GATE_BITRIX24_SESSION,
#                                 OLCRTC_GATE_BITRIX24_GUESTS
#                                 (never argv), OLCRTC_GATE_ENGINE_COMMIT,
#                                 OLCRTC_GATE_ENGINE_REF, OLCRTC_GATE_APP_VERSION
#   the report                    <gate-dir>/gate-report.json, schema 1
#   the plan                      one cell id per line on stdout of the dry run,
#                                 platform/provider/transport/client/scenario
#   the report tool               go run ./cmd/gate-report render <report>
#                                 go run ./cmd/gate-report compare -severity <warn|fail> <prev> <cur>
#                                 (flags before the files; exit 2 = regression at fail)
#
# Pools: the engine takes a room from its pool by run number. The app hands it
# the FIRST entry only, so every run of this repository uses the same room per
# provider and the per-provider concurrency group in gate.yml is what keeps two
# runs out of it. Later entries are spares: moving one to the front is how a
# room that rotted is replaced (docs/release-gate.md).
#
# The Rust client's leg on the fakes (the shipped ghostlane-engine against the fake
# carriers) is a script of its own, not an entry here: it joins no room, so a dry
# run walks it, and scripts/test-release-dry.sh reads every other word after this
# file's name in gate.yml as a call that may join one. The Rust client's LIVE leg
# does join one, so it is an entry here, `run-rust` (see below).
#
# Usage (the engine checkout is GATE_ENGINE_DIR, default $GITHUB_WORKSPACE/olcrtc):
#   gate-run.sh paths                          what the resolve job checks for
#   gate-run.sh unit <default|lean>            the engine's unit tests, one build
#   gate-run.sh plan <cli|mobile> <dir>        dry run -> <dir>/plan.txt
#   gate-run.sh run <cli|mobile> <dir>         the cells -> <dir>/gate-report.json
#   gate-run.sh run-rust <core dir> <engine bin> <dir> [<relay engine bin>]
#                                              the Rust client in the same rooms:
#                                              the shipped ghostlane-engine as the
#                                              client of the engine's suite, cells
#                                              S0-S3 under the client rust ->
#                                              <dir>/gate-report.json. The ktalk
#                                              leg also runs the relay cell S8R on
#                                              the second binary (the build with the
#                                              test relay), joined into the same report
#   gate-run.sh summary <leg dir>              one markdown line per flavour
#   gate-run.sh render <report.json>           the engine's table
#   gate-run.sh compare <warn|fail> <prev> <cur>
#   gate-run.sh merge <gate-merge-reports.py merge arguments>
#
# plan and run read GATE_PROVIDER (jitsi, telemost, wbstream, salutejazz, vkcalls
# or mtslink), GATE_TRANSPORTS (optional), GATE_ENGINE_SHA, GATE_ENGINE_VERSION
# and GATE_APP_VERSION, and the leg's secrets under the repository's names:
# GATE_TELEMOST_ROOMS, GATE_WBSTREAM_ROOMS, GATE_WBSTREAM_TOKEN, GATE_JITSI_HOSTS,
# GATE_VKCALLS_ROOMS, GATE_MTSLINK_ROOMS, and for run-rust only GATE_DION_ROOMS, GATE_KTALK_ROOMS,
# GATE_VKTEAMS_ROOMS, GATE_BITRIX24_ROOMS, GATE_BITRIX24_SESSION and GATE_BITRIX24_GUESTS. Nothing
# here prints a secret.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

readonly ENGINE_PATHS=(internal/gate cmd/gate-report)
readonly SUITE_PKG=./internal/gate
readonly SUITE_RUN='^TestGate$'
readonly REPORT_NAME=gate-report.json
readonly LEAN_TAG=olcrtc_lean
# go test -timeout per flavour. An expiry panics the test binary before
# TestMain writes the report, so each sits below the step's timeout in gate.yml
# (cli 25, mobile 35 minutes), and the merge turns the lost cells into "did not
# run". Calibrate after the first runs; the job timeout moves with them.
readonly GO_TIMEOUT_CLI=20m
readonly GO_TIMEOUT_MOBILE=30m
readonly GO_TIMEOUT_UNIT=15m

engine_dir="${GATE_ENGINE_DIR:-${GITHUB_WORKSPACE:-${PWD}}/olcrtc}"

die() {
  echo "::error title=Release gate::$*" >&2
  exit 1
}

# entries <list>: one trimmed, non-empty entry per line. Commas and newlines
# both separate, so a secret pasted one entry per line still splits.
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

trim() {
  local s="$1"
  s="${s#"${s%%[![:space:]]*}"}"
  printf '%s' "${s%"${s##*[![:space:]]}"}"
}

# first_entry <list>: no pipe into head, which under pipefail could fail the
# assignment it feeds when the writer is cut off.
first_entry() {
  local e
  while IFS= read -r e; do
    printf '%s' "${e}"
    return 0
  done < <(entries "$1")
}

joined() {
  entries "$1" | paste -sd, -
}

# go_build_flags <cli|mobile>: the build the flavour ships (A8).
go_build_flags() {
  case "$1" in
    cli) build_flags=() ;;
    mobile) build_flags=(-tags "${LEAN_TAG}") ;;
    *) die "unknown client flavour '$1' (cli or mobile)" ;;
  esac
}

go_timeout() {
  case "$1" in
    cli) printf '%s' "${GO_TIMEOUT_CLI}" ;;
    mobile) printf '%s' "${GO_TIMEOUT_MOBILE}" ;;
  esac
}

# suite_flags <client> <dir>: the flags every run of one leg's flavour shares.
suite_flags() {
  case "${GATE_PROVIDER:-}" in
    jitsi | telemost | wbstream | salutejazz | vkcalls | mtslink) ;;
    *) die "GATE_PROVIDER must be jitsi, telemost, wbstream, salutejazz, vkcalls or mtslink" ;;
  esac
  suite=(-olcrtc.gate -olcrtc.gate-target=local
    "-olcrtc.gate-providers=${GATE_PROVIDER}"
    "-olcrtc.gate-clients=$1"
    "-olcrtc.gate-dir=$2")
  if [ -n "${GATE_TRANSPORTS:-}" ]; then
    suite+=("-olcrtc.gate-transports=${GATE_TRANSPORTS}")
  fi
}

absolute_dir() {
  case "$1" in
    /*) ;;
    *) die "the gate directory must be absolute: go test runs in the package directory, so a relative one lands under internal/gate" ;;
  esac
  mkdir -p "$1"
}

cmd_paths() {
  printf '%s\n' "${ENGINE_PATHS[@]}"
}

cmd_unit() {
  local -a tags
  case "${1:-}" in
    default) tags=() ;;
    lean) tags=(-tags "${LEAN_TAG}") ;;
    *) die "usage: gate-run.sh unit <default|lean>" ;;
  esac
  cd "${engine_dir}"
  go test -count=1 -race -timeout "${GO_TIMEOUT_UNIT}" "${tags[@]}" ./...
}

cmd_plan() {
  local client="${1:-}" dir="${2:-}"
  [ -n "${dir}" ] || die "usage: gate-run.sh plan <cli|mobile> <dir>"
  local -a build_flags suite
  go_build_flags "${client}"
  absolute_dir "${dir}"
  suite_flags "${client}" "${dir}"
  # The dry run needs no room: it gets none, whatever the step's env holds.
  unset GATE_TELEMOST_ROOMS GATE_WBSTREAM_ROOMS GATE_WBSTREAM_TOKEN GATE_JITSI_HOSTS GATE_VKCALLS_ROOMS \
    GATE_MTSLINK_ROOMS GATE_DION_ROOMS GATE_KTALK_ROOMS GATE_VKTEAMS_ROOMS GATE_BITRIX24_ROOMS GATE_BITRIX24_SESSION \
    GATE_BITRIX24_GUESTS
  unset OLCRTC_GATE_TELEMOST_ROOMS OLCRTC_GATE_WBSTREAM_ROOMS OLCRTC_GATE_WBSTREAM_TOKEN OLCRTC_GATE_JITSI_HOSTS \
    OLCRTC_GATE_VKCALLS_ROOMS OLCRTC_GATE_MTSLINK_ROOMS OLCRTC_GATE_DION_ROOMS OLCRTC_GATE_KTALK_ROOMS \
    OLCRTC_GATE_VKTEAMS_ROOMS OLCRTC_GATE_BITRIX24_ROOMS OLCRTC_GATE_BITRIX24_SESSION OLCRTC_GATE_BITRIX24_GUESTS
  # -v: in package-list mode go test prints a passing test's stdout only with it.
  (cd "${engine_dir}" && go test -count=1 "${build_flags[@]}" -run "${SUITE_RUN}" -v "${SUITE_PKG}" \
    "${suite[@]}" -olcrtc.gate-dry) 2>&1 | tee "${dir}/plan.log" ||
    die "the ${GATE_PROVIDER}/${client} dry run failed"
  grep -E "^engine-[a-z0-9]+/${GATE_PROVIDER}/[a-z0-9]+/${client}/S[0-9]+$" "${dir}/plan.log" |
    awk '!seen[$0]++' >"${dir}/plan.txt" || true
  [ -s "${dir}/plan.txt" ] || die "the ${GATE_PROVIDER}/${client} dry run planned no cells"
  echo "${GATE_PROVIDER}/${client}: $(wc -l <"${dir}/plan.txt") cells planned" >&2
}

# leg_secrets: the leg's room secrets under the engine's names, from the repository's.
# Exported by the shell, so they reach go test through its environment and never
# through anybody's argv; the repository names are dropped after.
leg_secrets() {
  export OLCRTC_GATE_ENGINE_COMMIT="${GATE_ENGINE_SHA}"
  export OLCRTC_GATE_ENGINE_REF="${GATE_ENGINE_VERSION:-}"
  export OLCRTC_GATE_APP_VERSION="${GATE_APP_VERSION:-}"
  unset OLCRTC_GATE_TELEMOST_ROOMS OLCRTC_GATE_WBSTREAM_ROOMS OLCRTC_GATE_WBSTREAM_TOKEN OLCRTC_GATE_JITSI_HOSTS \
    OLCRTC_GATE_VKCALLS_ROOMS OLCRTC_GATE_MTSLINK_ROOMS OLCRTC_GATE_DION_ROOMS OLCRTC_GATE_KTALK_ROOMS \
    OLCRTC_GATE_VKTEAMS_ROOMS OLCRTC_GATE_BITRIX24_ROOMS OLCRTC_GATE_BITRIX24_SESSION OLCRTC_GATE_BITRIX24_GUESTS
  case "${GATE_PROVIDER}" in
    telemost)
      OLCRTC_GATE_TELEMOST_ROOMS="$(first_entry "${GATE_TELEMOST_ROOMS:-}")"
      [ -n "${OLCRTC_GATE_TELEMOST_ROOMS}" ] || die "the telemost leg needs GATE_TELEMOST_ROOMS"
      export OLCRTC_GATE_TELEMOST_ROOMS
      ;;
    wbstream)
      OLCRTC_GATE_WBSTREAM_ROOMS="$(first_entry "${GATE_WBSTREAM_ROOMS:-}")"
      [ -n "${OLCRTC_GATE_WBSTREAM_ROOMS}" ] || die "the wbstream leg needs GATE_WBSTREAM_ROOMS"
      OLCRTC_GATE_WBSTREAM_TOKEN="$(trim "${GATE_WBSTREAM_TOKEN:-}")"
      [ -n "${OLCRTC_GATE_WBSTREAM_TOKEN}" ] || die "the wbstream leg needs GATE_WBSTREAM_TOKEN"
      export OLCRTC_GATE_WBSTREAM_ROOMS OLCRTC_GATE_WBSTREAM_TOKEN
      ;;
    jitsi)
      if [ -n "$(joined "${GATE_JITSI_HOSTS:-}")" ]; then
        OLCRTC_GATE_JITSI_HOSTS="$(joined "${GATE_JITSI_HOSTS}")"
        export OLCRTC_GATE_JITSI_HOSTS
      fi
      ;;
    vkcalls)
      OLCRTC_GATE_VKCALLS_ROOMS="$(first_entry "${GATE_VKCALLS_ROOMS:-}")"
      [ -n "${OLCRTC_GATE_VKCALLS_ROOMS}" ] || die "the vkcalls leg needs GATE_VKCALLS_ROOMS"
      export OLCRTC_GATE_VKCALLS_ROOMS
      ;;
    mtslink)
      OLCRTC_GATE_MTSLINK_ROOMS="$(first_entry "${GATE_MTSLINK_ROOMS:-}")"
      [ -n "${OLCRTC_GATE_MTSLINK_ROOMS}" ] || die "the mtslink leg needs GATE_MTSLINK_ROOMS"
      export OLCRTC_GATE_MTSLINK_ROOMS
      ;;
    dion)
      # The Rust client's live leg only: the Go suite has no DION leg.
      OLCRTC_GATE_DION_ROOMS="$(first_entry "${GATE_DION_ROOMS:-}")"
      [ -n "${OLCRTC_GATE_DION_ROOMS}" ] || die "the dion leg needs GATE_DION_ROOMS"
      export OLCRTC_GATE_DION_ROOMS
      ;;
    ktalk)
      # The Rust client's live leg only: the Go suite has no Kontur Talk leg.
      OLCRTC_GATE_KTALK_ROOMS="$(first_entry "${GATE_KTALK_ROOMS:-}")"
      [ -n "${OLCRTC_GATE_KTALK_ROOMS}" ] || die "the ktalk leg needs GATE_KTALK_ROOMS"
      export OLCRTC_GATE_KTALK_ROOMS
      ;;
    vkteams)
      # The Rust client's live leg only: the Go suite has no VK Teams leg.
      OLCRTC_GATE_VKTEAMS_ROOMS="$(first_entry "${GATE_VKTEAMS_ROOMS:-}")"
      [ -n "${OLCRTC_GATE_VKTEAMS_ROOMS}" ] || die "the vkteams leg needs GATE_VKTEAMS_ROOMS"
      export OLCRTC_GATE_VKTEAMS_ROOMS
      ;;
    bitrix24)
      # The Rust client's live leg only: the Go suite has no Bitrix24 leg. The
      # session is one value, not a pool: a comma may be part of it.
      OLCRTC_GATE_BITRIX24_ROOMS="$(first_entry "${GATE_BITRIX24_ROOMS:-}")"
      [ -n "${OLCRTC_GATE_BITRIX24_ROOMS}" ] || die "the bitrix24 leg needs GATE_BITRIX24_ROOMS"
      OLCRTC_GATE_BITRIX24_SESSION="$(trim "${GATE_BITRIX24_SESSION:-}")"
      [ -n "${OLCRTC_GATE_BITRIX24_SESSION}" ] || die "the bitrix24 leg needs GATE_BITRIX24_SESSION"
      export OLCRTC_GATE_BITRIX24_ROOMS OLCRTC_GATE_BITRIX24_SESSION
      # Without them every client is one more guest of a conference that takes only so many.
      if [ -n "$(joined "${GATE_BITRIX24_GUESTS:-}")" ]; then
        OLCRTC_GATE_BITRIX24_GUESTS="$(joined "${GATE_BITRIX24_GUESTS}")"
        export OLCRTC_GATE_BITRIX24_GUESTS
      fi
      ;;
  esac
  unset GATE_TELEMOST_ROOMS GATE_WBSTREAM_ROOMS GATE_WBSTREAM_TOKEN GATE_JITSI_HOSTS GATE_VKCALLS_ROOMS \
    GATE_MTSLINK_ROOMS GATE_DION_ROOMS GATE_KTALK_ROOMS GATE_VKTEAMS_ROOMS GATE_BITRIX24_ROOMS GATE_BITRIX24_SESSION \
    GATE_BITRIX24_GUESTS
}

cmd_run() {
  local client="${1:-}" dir="${2:-}"
  [ -n "${dir}" ] || die "usage: gate-run.sh run <cli|mobile> <dir>"
  local -a build_flags suite
  go_build_flags "${client}"
  absolute_dir "${dir}"
  suite_flags "${client}" "${dir}"
  [ -n "${GATE_ENGINE_SHA:-}" ] || die "GATE_ENGINE_SHA is not set"

  leg_secrets

  (cd "${engine_dir}" && go test -count=1 "${build_flags[@]}" -timeout "$(go_timeout "${client}")" \
    -run "${SUITE_RUN}" -v "${SUITE_PKG}" "${suite[@]}") 2>&1 | tee "${dir}/go-test.log"
}

# run-rust <core dir> <ghostlane-engine binary> <dir> [<relay binary>]: the shipped
# engine as the client of the engine's suite, in the rooms the Go legs of this
# provider join (the first entry of the same pool, so the per-provider concurrency
# group of gate.yml keeps the two out of each other's room). The suite is the core's
# own overlay on the engine at the exits' pin (olc/interop of <core dir>): its live
# step, TestGateRustLive, with the Rust client alone and the cells S0-S3 (the Go
# legs' scenarios and thresholds: the same code reads them). The overlay writes
# <dir>/live-<provider>/gate-report.json; it is copied to <dir>/gate-report.json,
# where gate-merge-reports.py rust-live reads it.
#
# The gate judges what ships: the binary of S0-S3 is the build the app ships, with
# no test feature, for every carrier but Jitsi, whose leg joins a server started in
# its own job and so runs a build that also trusts that job's test root (the live
# workflow builds it and passes it as the engine). Kontur Talk's relay cell, S8R, needs the
# engine's test relay, which only a second build has (the live workflow builds it for
# that leg alone); it runs on <relay binary> and nothing else does. Its report is
# written under <dir>/relay and joined into <dir>/gate-report.json (a relay run that
# wrote none is a failed S8R cell there, never a pass by omission).
readonly RUST_LIVE_TEST='^TestGateRustLive$'
readonly RUST_LIVE_SCENARIOS=S0,S1,S2,S3
readonly RUST_LIVE_RELAY_SCENARIOS=S8R
readonly RUST_LIVE_TIMEOUT=40m

# rust_live_once <engine dir> <binary> <dir> <scenarios> [relay]: one run of the overlay's live
# step with the Rust client on <binary>; copies the report it wrote to <dir>/gate-report.json
# and returns go test's status. With "relay" the shim is also the relay cell's client: the
# core's S8R takes its client from -olcrtc.gate-rust-relay-bin alone, never from
# -olcrtc.gate-rust-bin (zz_rust_relay_test.go), and fails as "needs the Rust client of a
# build with the ice-test-relay feature" without it.
rust_live_once() {
  local engine="$1" bin="$2" dir="$3" scenarios="$4" relay="${5:-}" shim rc=0
  absolute_dir "${dir}"
  shim="${dir}/olc-engine-client"
  olc_engine_client "${bin}" "${shim}"
  rm -rf "${dir:?}/live-${GATE_PROVIDER}" "${dir:?}/${REPORT_NAME}"
  local -a flags=(-olcrtc.gate -olcrtc.gate-rust-live -olcrtc.gate-rust-only -olcrtc.gate-target=local
    "-olcrtc.gate-providers=${GATE_PROVIDER}" "-olcrtc.gate-rust-live-scenarios=${scenarios}"
    "-olcrtc.gate-rust-bin=${shim}" "-olcrtc.gate-dir=${dir}")
  if [ "${relay}" = relay ]; then
    flags+=("-olcrtc.gate-rust-relay-bin=${shim}")
  fi
  # The Rust client carries SaluteJazz, Jitsi, Kontur Talk and Bitrix24 over datachannel
  # alone (it has no seichannel and no Jitsi vp8channel), so those legs name it; VK Calls
  # and MTS Link have the one transport the Go legs run, vp8channel; DION and VK Teams have
  # vp8channel alone and name it. A manual run's transports win.
  if [ -n "${GATE_TRANSPORTS:-}" ]; then
    flags+=("-olcrtc.gate-transports=${GATE_TRANSPORTS}")
  else
    case "${GATE_PROVIDER}" in
      salutejazz | jitsi | ktalk | bitrix24) flags+=(-olcrtc.gate-transports=datachannel) ;;
      dion | vkteams) flags+=(-olcrtc.gate-transports=vp8channel) ;;
    esac
  fi
  set +e
  (cd "${engine}" && GOFLAGS=-mod=readonly go test -count=1 -timeout "${RUST_LIVE_TIMEOUT}" -tags "${OLC_GO_TAGS}" \
    ./internal/gate -run "${RUST_LIVE_TEST}" -v "${flags[@]}") 2>&1 | grep -v '^=== \(RUN\|PAUSE\|CONT\)' | tee "${dir}/go-test.log"
  rc=${PIPESTATUS[0]}
  set -e
  olc_guard "${engine}" || true
  rm -f "${shim}"
  if [ -f "${dir}/live-${GATE_PROVIDER}/${REPORT_NAME}" ]; then
    cp "${dir}/live-${GATE_PROVIDER}/${REPORT_NAME}" "${dir}/${REPORT_NAME}"
  else
    echo "${GATE_PROVIDER}: the live step wrote no ${REPORT_NAME}" >&2
  fi
  return "${rc}"
}

cmd_run_rust() {
  local core="${1:-}" bin="${2:-}" dir="${3:-}" relay_bin="${4:-}"
  [ -n "${dir}" ] || die "usage: gate-run.sh run-rust <core dir> <ghostlane-engine binary> <dir> [<relay binary>]"
  case "${GATE_PROVIDER:-}" in
    jitsi | salutejazz | vkcalls | mtslink | dion | ktalk | vkteams | bitrix24) ;;
    *) die "GATE_PROVIDER must be jitsi, salutejazz, vkcalls, mtslink, dion, ktalk, vkteams or bitrix24: the Rust client has no other carrier" ;;
  esac
  [ -x "${bin}" ] || die "no engine binary at ${bin}"
  if [ "${GATE_PROVIDER}" = ktalk ]; then
    [ -x "${relay_bin}" ] || die "the ktalk leg needs the relay build of the engine (a fourth argument): no executable at '${relay_bin}'"
  fi
  local interop="${core}/olc/interop"
  [ -f "${interop}/lib.sh" ] || die "the core at ${core} has no olc/interop (is it a checkout at the pin?)"
  absolute_dir "${dir}"
  # shellcheck source=/dev/null
  . "${interop}/lib.sh"
  GATE_ENGINE_SHA="${OLC_PIN}"
  leg_secrets

  local engine="${OLC_WORK}/engine" rc=0 relay_rc=0
  olc_prepare "${engine}"
  rust_live_once "${engine}" "${bin}" "${dir}" "${RUST_LIVE_SCENARIOS}" || rc=$?
  if [ "${GATE_PROVIDER}" = ktalk ]; then
    # After a failed first run too: the report holds every cell there is.
    rust_live_once "${engine}" "${relay_bin}" "${dir}/relay" "${RUST_LIVE_RELAY_SCENARIOS}" relay || relay_rc=$?
    if [ -f "${dir}/${REPORT_NAME}" ]; then
      python3 "${here}/gate-merge-reports.py" join-relay --main "${dir}/${REPORT_NAME}" \
        --relay "${dir}/relay/${REPORT_NAME}" --out "${dir}/${REPORT_NAME}" ||
        die "the relay cell's report could not be joined into the ${GATE_PROVIDER} report"
    fi
    [ "${rc}" -ne 0 ] || rc="${relay_rc}"
  fi
  return "${rc}"
}

cmd_summary() {
  local leg="${1:-}" client plan planned report
  [ -n "${leg}" ] || die "usage: gate-run.sh summary <leg dir>"
  local provider
  provider="$(basename "${leg}")"
  for client in cli mobile; do
    plan="${leg}/${client}/plan.txt"
    report="${leg}/${client}/${REPORT_NAME}"
    planned="no plan"
    if [ -s "${plan}" ]; then planned="$(grep -c . "${plan}") planned"; fi
    if [ -s "${report}" ] && jq -e . "${report}" >/dev/null 2>&1; then
      jq -r --arg leg "${provider}/${client}" --arg planned "${planned}" \
        '"- `\($leg)`: \($planned); report: \(.passed // 0) passed, \(.failed // 0) failed\(if (.failed_known // 0) > 0 then " (\(.failed_known) known)" else "" end) of \(.planned // 0), \(.executed // 0) ran"' \
        "${report}"
    else
      echo "- \`${provider}/${client}\`: ${planned}; no report (a timeout, a crash or a missing secret: see this job's log)"
    fi
  done
}

cmd_render() {
  local report="${1:-}"
  [ -f "${report}" ] || die "usage: gate-run.sh render <report.json>"
  report="$(cd "$(dirname "${report}")" && pwd)/$(basename "${report}")"
  cd "${engine_dir}"
  go run ./cmd/gate-report render "${report}"
}

cmd_compare() {
  local severity="${1:-}" prev="${2:-}" cur="${3:-}"
  case "${severity}" in warn | fail) ;; *) die "usage: gate-run.sh compare <warn|fail> <prev> <cur>" ;; esac
  if [ ! -f "${prev}" ] || [ ! -f "${cur}" ]; then die "compare needs two report files"; fi
  prev="$(cd "$(dirname "${prev}")" && pwd)/$(basename "${prev}")"
  cur="$(cd "$(dirname "${cur}")" && pwd)/$(basename "${cur}")"
  cd "${engine_dir}"
  # Flags before the files: Go's FlagSet stops at the first positional argument.
  # `go run` reports the program's exit 2 (a regression at severity fail) as
  # its own exit 1 and a last stderr line "exit status 2"; gate.yml tells the
  # two apart, so the 2 is put back.
  local err rc=0
  err="$(mktemp)"
  go run ./cmd/gate-report compare -severity "${severity}" "${prev}" "${cur}" 2>"${err}" || rc=$?
  cat "${err}" >&2
  if [ "${rc}" -eq 1 ] && [ "$(tail -n 1 "${err}")" = "exit status 2" ]; then rc=2; fi
  rm -f "${err}"
  return "${rc}"
}

cmd_merge() {
  exec python3 "${here}/gate-merge-reports.py" merge --report-name "${REPORT_NAME}" "$@"
}

sub="${1:-}"
shift || true
case "${sub}" in
  paths) cmd_paths ;;
  unit) cmd_unit "$@" ;;
  plan) cmd_plan "$@" ;;
  run) cmd_run "$@" ;;
  run-rust) cmd_run_rust "$@" ;;
  summary) cmd_summary "$@" ;;
  render) cmd_render "$@" ;;
  compare) cmd_compare "$@" ;;
  merge) cmd_merge "$@" ;;
  *) die "usage: gate-run.sh paths|unit|plan|run|run-rust|summary|render|compare|merge ..." ;;
esac
