#!/usr/bin/env bash
# params.sh: the run's parameters. Reads scripts/bench/pr-run.env, lets a
# non-empty INPUT_<KEY> (a workflow_dispatch input) win, and appends the result
# to $GITHUB_ENV. CAND_REF is the ref to build: CANDIDATE_REF, or rust/all when
# EVIDENCE=1 asks for a symbolized engine and no candidate is named.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
set -a
# shellcheck disable=SC1091
. "$here/pr-run.env"
set +a
for key in CANDIDATE_REF CANDIDATE_CORE_COMMIT CLIENTS LINES PHASES REPEATS IDLE_SECONDS EVIDENCE EVIDENCE_PARTS STOCK SMOKE; do
  input="INPUT_$key"
  [ -z "${!input:-}" ] || printf -v "$key" '%s' "${!input}"
done
case "${CANDIDATE_REF}${CANDIDATE_CORE_COMMIT}${CLIENTS}${LINES}${PHASES}${REPEATS}${IDLE_SECONDS}${EVIDENCE}${EVIDENCE_PARTS}${STOCK}${SMOKE}" in
  *[!A-Za-z0-9._/,-]*) echo "a parameter holds a character outside A-Za-z0-9._/,-" >&2; exit 2 ;;
esac
cand_ref="$CANDIDATE_REF"
if [ -z "$cand_ref" ] && [ "$EVIDENCE" = 1 ]; then cand_ref=rust/all; fi
{
  for key in CANDIDATE_REF CANDIDATE_CORE_COMMIT CLIENTS LINES PHASES REPEATS IDLE_SECONDS EVIDENCE EVIDENCE_PARTS STOCK SMOKE; do
    printf '%s=%s\n' "$key" "${!key}"
  done
  printf 'CAND_REF=%s\n' "$cand_ref"
} | tee -a "${GITHUB_ENV:-/dev/null}"
