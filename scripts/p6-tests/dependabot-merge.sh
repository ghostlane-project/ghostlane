#!/usr/bin/env bash
# Dependabot merges by itself only a patch update of something that is not a
# GitHub Action, and the workflow asks scripts/dependabot-merge-ok.sh first.
#
#   scripts/p6-tests/dependabot-merge.sh
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
tool="$root/scripts/dependabot-merge-ok.sh"
failed=0
fail() { echo "FAIL: $*"; failed=1; }
pass() { echo "ok: $*"; }
msg() { printf -- '---\nupdated-dependencies:\n'; for t in "$@"; do printf -- '- dependency-name: x\n  dependency-type: direct:production\n  update-type: %s\n' "$t"; done; printf -- '...\n'; }

if msg version-update:semver-patch | bash "$tool" dependabot/gradle/x-1.0.1 >/dev/null; then pass "a patch update merges"; else fail "a patch update was refused"; fi
if msg version-update:semver-patch version-update:semver-patch | bash "$tool" dependabot/gradle/group >/dev/null; then pass "a group of patches merges"; else fail "a group of patches was refused"; fi
if msg version-update:semver-minor | bash "$tool" dependabot/gradle/x >/dev/null; then fail "a minor update merged"; else pass "a minor update waits"; fi
if msg version-update:semver-major | bash "$tool" dependabot/gradle/x >/dev/null; then fail "a major update merged"; else pass "a major update waits"; fi
if msg version-update:semver-patch version-update:semver-minor | bash "$tool" dependabot/gradle/g >/dev/null; then fail "a group with one minor merged"; else pass "a group with one minor waits"; fi
if msg version-update:semver-patch | bash "$tool" dependabot/github_actions/actions/checkout-7.0.1 >/dev/null; then fail "a GitHub Action update merged"; else pass "a GitHub Action update waits"; fi
if printf 'no metadata\n' | bash "$tool" dependabot/gradle/x >/dev/null; then fail "an update with no type merged"; else pass "an update with no type waits"; fi
if msg version-update:semver-patch | bash "$tool" feature/x >/dev/null; then fail "a branch that is not Dependabot's merged"; else pass "another branch waits"; fi

wf="$root/.github/workflows/dependabot-auto-merge.yml"
grep -q 'dependabot-merge-ok.sh' "$wf" && grep -q "github.event.workflow_run.actor.login == 'dependabot\[bot\]'" "$wf" \
  && pass "the workflow asks the script and keeps the actor check" || fail "the workflow does not ask the script, or lost the actor check"
grep -q 'package-ecosystem: "github-actions"' "$root/.github/dependabot.yml" && pass "dependabot.yml updates github-actions" || fail "dependabot.yml dropped github-actions"
exit "$failed"
