#!/usr/bin/env bash
# A release run that signs nothing must be unable to sign, upload or publish,
# and must start no live leg of the release gate. This reads that off the two
# workflows and runs the two scripts that decide it, so it holds for a step
# nobody has written yet:
#
#   - scripts/release-guard.sh. On main a run is signed unless dry_run is
#     ticked. Off main a run is dry unless signed_head is the full commit being
#     built. A run that signs refuses a core pin the fork's `ghostlane` branch
#     does not hold.
#   - .github/workflows/release.yml. Every job and step that names a secret,
#     but for the short list of harmless ones below, asks for the guard's
#     `signed` output, and so does every job with more than read permissions:
#     none of them is reached in a dry run. A dry run's Play track is none, and
#     it calls the gate dry.
#   - .github/workflows/gate.yml and scripts/gate-resolve.sh. A dry call, and
#     any run of the gate's own on a branch under rust/, take the skipped
#     report with one fixed reason and walk no leg. A leg is any job that
#     holds a secret or calls scripts/gate-run.sh for more than its entries
#     that join no room: a leg needs no secret. A push to a branch under
#     rust/ starts no gate at all.
#
#   - release.yml again, for the Windows installers. Their finishing step
#     (scripts/windows-msi.ps1) runs in every run and before anything reads,
#     hashes or uploads them; the programs of the app folder are signed before
#     they are packed; the checks of scripts/windows-installer/check.ps1 run in a
#     dry run as in a signed one, those that install on a job with no secret.
#
#   - release.yml and every workflow it calls with secrets restore no cache and
#     pin every action by a commit id.
#   - each platform is built only past its leak check (the results are worked
#     out here for every case), unless the run was asked to skip the gate.
#   - a signed run that lacks a secret fails by name (scripts/release-secrets.sh).
#   - no secret is a whole job's environment, and Python's packages come from
#     requirements files with hashes, installed before any secret.
#
# Then it proves itself: each violation is planted in a copy and must be found.
#
#   scripts/test-release-dry.sh [root]     root defaults to the repository
#
# Needs bash, curl, jq, python3 and PyYAML. GitHub is a local server here and
# every commit and name is made up, so nothing leaves the machine.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"
python3 -I -c 'import yaml' 2>/dev/null || {
  echo "FAIL PyYAML is missing (python3-yaml)"
  exit 1
}
exec python3 -I - "$root" <<'PY'
import copy
import http.server
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading

import yaml

ROOT = os.path.abspath(sys.argv[1])
SCRIPTS = os.path.join(ROOT, "scripts")
RELEASE = ".github/workflows/release.yml"
GATE = ".github/workflows/gate.yml"
DRY_WORKFLOW = ".github/workflows/release-dry.yml"

# What a job or a step asks for when it may run only in a run that signs. The
# output is written by scripts/release-guard.sh alone, and an output that was
# never written is not 'true': the question fails closed.
SIGNED = "needs.plan.outputs.signed == 'true'"
# Baked into every build, published with every release, and no key to anything
# outside the app: the crypt1 list key, the one that opens hidden links and the hash of the admin unlock.
HARMLESS = ("OLCBOX_CRYPT_KEY_V1", "OLCBOX_CRYPT_KEY_V2", "OLCBOX_ADMIN_PASS_SHA256")
# The gate's rooms, and the test subscription its panels job reads. release.yml may hand them to
# gate.yml and to nothing else, and gate.yml must be unable to use them in a dry run.
ROOMS = ("GATE_TELEMOST_ROOMS", "GATE_WBSTREAM_ROOMS", "GATE_WBSTREAM_TOKEN", "GATE_VKCALLS_ROOMS",
         "GATE_MTSLINK_ROOMS", "GATE_DION_ROOMS", "GATE_KTALK_ROOMS", "GATE_VKTEAMS_ROOMS", "GATE_BITRIX24_ROOMS", "GATE_BITRIX24_SESSION",
         "GATE_BITRIX24_GUESTS", "PANELS_PROOFKIT_LIST")
GATE_USES = "./.github/workflows/gate.yml"
# The one reason a dry run's skipped report carries (scripts/gate-resolve.sh).
DRY_REASON = "dry run: nothing is signed, uploaded to a store or published, and no live room is joined"
# What every leg of gate.yml asks for, each of the three: resolve's verdict,
# the caller's own word, and the ref for a run nobody called.
LEG_GUARDS = ("needs.resolve.outputs.skip != 'true'", "!inputs.dry",
              "!(!inputs.mode && startsWith(github.ref, 'refs/heads/rust/'))")
# A leg needs no secret: the salutejazz leg makes its own rooms, and the jitsi
# leg starts its own server. So a job is a leg by what it runs as well.
# scripts/gate-run.sh is the one way from gate.yml into the engine's suite
# (scripts/test_gate_scripts.py keeps the engine's own names out of the
# workflow), `run` is its entry that joins a room, and these are its entries
# that join none. A call with any other word after the script's name, one
# this cannot read included (a variable, a quoted word, none), makes a leg.
NO_ROOM = ("paths", "unit", "plan", "summary", "render", "compare", "merge")
RUNNER = re.compile(r"gate-run\.sh(\S*)[ \t]*(\S*)")
GATE_PATHS = ["scripts/cores-pins.sh", "scripts/olcrtc-pin.sh", "scripts/gate-*", ".github/workflows/gate.yml"]

EXPR = re.compile(r"\$\{\{(.*?)\}\}", re.S)
# GitHub reads context names in any case, so the search does too. The names
# that are let through are spelled one way, below.
TOKEN = re.compile(r"(?<![A-Za-z0-9_.-])secrets(?![A-Za-z0-9_-])", re.I)
NAME = re.compile(r"\.([A-Za-z_][A-Za-z0-9_]*)")
# Outside the braces this found, only what is shaped like a read counts: the
# word alone is a sentence in a script.
SHAPED = re.compile(r"\.[A-Za-z_]|\[")


def norm(text):
    return " ".join(str(text).split())


def unwrap(cond):
    """An `if:` as a bare expression, with or without its braces."""
    text = str(cond).strip()
    m = re.fullmatch(r"\$\{\{(.*)\}\}", text, re.S)
    return norm(m.group(1) if m else text)


def conjuncts(expr):
    """The terms of a top-level `a && b && c`. None when the expression has an
    `||` outside brackets or does not balance: such a condition can be true
    without any one of its terms, so it guards nothing."""
    terms, cur, depth, quoted, i = [], "", 0, False, 0
    while i < len(expr):
        c = expr[i]
        if quoted:
            cur += c
            if c == "'":
                if expr[i + 1:i + 2] == "'":
                    cur += "'"
                    i += 1
                else:
                    quoted = False
        elif c == "'":
            quoted = True
            cur += c
        elif c in "([":
            depth += 1
            cur += c
        elif c in ")]":
            depth -= 1
            cur += c
        elif depth == 0 and expr.startswith("&&", i):
            terms.append(cur)
            cur = ""
            i += 1
        elif depth == 0 and expr.startswith("||", i):
            return None
        else:
            cur += c
        i += 1
    if quoted or depth != 0:
        return None
    terms.append(cur)
    return [norm(t) for t in terms]


def asks(cond, term):
    if cond is None:
        return False
    terms = conjuncts(unwrap(cond))
    return terms is not None and term in terms


def walk(node, path=()):
    """Every string in the document, keys too, with where it stands."""
    if isinstance(node, dict):
        for k, v in node.items():
            if isinstance(k, str):
                yield path + (k,), k
            yield from walk(v, path + (k,))
    elif isinstance(node, list):
        for i, v in enumerate(node):
            yield from walk(v, path + (i,))
    elif isinstance(node, str):
        yield path, node


def expressions(path, text):
    """What GitHub evaluates in a string: each ${{ }}, and an `if:` whole."""
    found = [norm(e) for e in EXPR.findall(text)]
    if path and path[-1] == "if" and not found:
        found.append(norm(text))
    return found


def secret_reads(path, text):
    """Each read of the secrets context in a string: (name or None for the
    context whole, the expression it stands in or None when it stands in none
    this could parse). A string with ${{ in it is searched whole, not only
    inside the braces found: a `}}` inside a quoted text ends the match early,
    and what follows it is still read by GitHub."""
    spans = [(m.start(1), m.end(1), norm(m.group(1))) for m in EXPR.finditer(text)]
    if path and path[-1] == "if" and not spans:
        spans = [(0, len(text), norm(text))]
    if not spans and "${{" not in text:
        return
    for m in TOKEN.finditer(text):
        inside = next((e for a, b, e in spans if a <= m.start() < b), None)
        if inside is None and not SHAPED.match(text, m.end()):
            continue
        name = NAME.match(text, m.end())
        yield (name.group(1) if name else None), inside


def needs_of(job):
    needs = job.get("needs") or []
    return [needs] if isinstance(needs, str) else list(needs)


def steps_of(job):
    steps = job.get("steps")
    return [s for s in steps if isinstance(s, dict)] if isinstance(steps, list) else []


def signed_job(job):
    return "plan" in needs_of(job) and asks(job.get("if"), SIGNED)


def signed_step(job, step):
    return signed_job(job) or ("plan" in needs_of(job) and asks(step.get("if"), SIGNED))


def where(doc, path):
    if len(path) >= 2 and path[0] == "jobs":
        job = (doc.get("jobs") or {}).get(path[1]) or {}
        if len(path) >= 4 and path[2] == "steps" and isinstance(path[3], int):
            steps = job.get("steps") or []
            step = steps[path[3]] if path[3] < len(steps) and isinstance(steps[path[3]], dict) else {}
            label = step.get("name") or step.get("uses") or "#%d" % path[3]
            return "job %s, step '%s'" % (path[1], label)
        return "job %s" % path[1]
    return "the workflow's own %s" % (path[0] if path else "top")


def wide(permissions):
    """More than reading: any write, or a shorthand (read-all reads more than a build needs)."""
    if permissions is None:
        return False
    if not isinstance(permissions, dict):
        return True
    return any(v not in ("read", "none") for v in permissions.values())


def without_login(job):
    """A job's permissions but for the login by GitHub's token (id-token: write), when every run that
    signs nothing enters no environment: Microsoft signs for a token of `windows-signing` alone."""
    p = job.get("permissions")
    if ("plan" in needs_of(job) and isinstance(p, dict)
            and job.get("environment") == "${{ %s && 'windows-signing' || '' }}" % SIGNED):
        return {k: v for k, v in p.items() if k != "id-token"}
    return p


def secret_refusal(doc, name, expr, path, text):
    """Why a dry run could read this secret here; None when it cannot."""
    if name in HARMLESS:
        return None
    if len(path) < 2 or path[0] != "jobs":
        return "is read outside any job, where no guard can stand"
    job = (doc.get("jobs") or {}).get(path[1])
    if not isinstance(job, dict):
        return "is read in something that is not a job"
    if signed_job(job):
        return None
    if len(path) >= 4 and path[2] == "steps" and isinstance(path[3], int):
        steps = job.get("steps") or []
        if path[3] < len(steps) and isinstance(steps[path[3]], dict) and signed_step(job, steps[path[3]]):
            return None
    if "plan" in needs_of(job) and expr == "%s && secrets.%s || ''" % (SIGNED, name):
        return None
    if (name in ROOMS and job.get("uses") == GATE_USES and path[2:] == ("secrets", name)
            and text == "${{ secrets.%s }}" % name):
        return None  # held to a dry gate by the checks of the gate call and of gate.yml
    return "is read where a dry run reaches (ask for %s on the job or the step, or write ${{ %s && secrets.%s || '' }})" % (
        SIGNED, SIGNED, name)


def secret_scan(doc, label):
    bad = []
    for path, text in walk(doc):
        for name, expr in secret_reads(path, text):
            if name is None:
                bad.append("%s, %s: reads the secrets context whole" % (label, where(doc, path)))
                continue
            why = secret_refusal(doc, name, expr, path, text)
            if why:
                bad.append("%s, %s: secrets.%s %s" % (label, where(doc, path), name, why))
    return bad


def triggers(doc):
    on = doc.get(True, doc.get("on"))
    if isinstance(on, str):
        return {on: None}
    if isinstance(on, list):
        return {k: None for k in on}
    return on if isinstance(on, dict) else {}


# Said outright: without a status function a leak check left out by request would skip this job too.
CHECK_INSTALLER = "!cancelled() && needs.plan.outputs.windows == 'true' && needs.build-windows.result == 'success'"


def check_windows_installers(doc):
    """The MSI has to be fit for a store that installs, updates and removes it without a word, and jpackage's
    is not: what finishes it, what signs the rest and what proves both stand where they work."""
    bad = []
    label = "release.yml, job build-windows"
    jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}
    steps = steps_of(jobs.get("build-windows") if isinstance(jobs.get("build-windows"), dict) else {})

    def at(*texts):
        return [i for i, s in enumerate(steps) if all(t in str(s.get("run")) for t in texts)]

    def always(step):
        return "if" not in step and not step.get("continue-on-error")

    when_signing = "($env:SIGN_READY -eq '1')"
    pack = at(":desktopApp:packageReleaseMsi", "-x :desktopApp:createReleaseDistributable")
    folder = [i for i in at(":desktopApp:createReleaseDistributable") if i not in pack]
    if len(folder) != 1 or len(pack) != 1:
        return bad + ["%s: one step builds the app folder and one packs the installers from it (found %d and %d)" % (label, len(folder), len(pack))]
    wix = at("WIX_PATH=", "GITHUB_ENV")
    if len(wix) != 1 or not always(steps[wix[0]]) or wix[0] > folder[0]:
        bad.append("%s: a step before Gradle must name the image's WiX (WIX_PATH), or Compose packs with the one it downloads" % label)
    program = at("scripts/windows-sign.ps1", "compose/binaries/main-release/app/Ghostlane")
    if len(program) != 1 or not folder[0] < program[0] < pack[0]:
        bad.append("%s: the programs of the app folder are signed in one step between building it and packing it" % label)
    else:
        for name in ("Ghostlane.exe", "app/skiko-windows-x64.dll", "app/jnidispatch.dll"):
            if "'%s'" % name not in str(steps[program[0]].get("run")):
                bad.append("%s: the step that signs the app folder leaves out %s" % (label, name))

    # The version records: a change after a signature breaks it, so before; in a dry run too.
    helpers = at("scripts/windows-version.ps1", "ghostlane-engine.exe", "hev.exe")
    signing = at("scripts/windows-sign.ps1", "ghostlane-engine.exe", "hev-windows/hev.exe")
    if len(helpers) != 1 or not always(steps[helpers[0]]) or len(signing) != 1 or not helpers[0] < signing[0]:
        bad.append("%s: the helpers get their version records in one step of every run, before they are signed" % label)
    named = at("scripts/windows-version.ps1", "compose/binaries/main-release/app/Ghostlane/Ghostlane.exe")
    if len(named) != 1 or not always(steps[named[0]]) or len(program) != 1 or not folder[0] < named[0] < program[0]:
        bad.append("%s: the program gets our version record in one step of every run, between building the folder and signing it" % label)

    asset, finish = at("Copy-Item $msi.FullName"), at("scripts/windows-msi.ps1")
    if len(asset) != 1 or len(finish) != 1 or finish[0] < asset[0]:
        return bad + ["%s: exactly one step after the assets are laid out must finish the installers (scripts/windows-msi.ps1)" % label]
    if not always(steps[finish[0]]):
        bad.append("%s: the finishing step must run in a dry run too, and must be able to fail the run" % label)
    if "-Sign:" + when_signing not in str(steps[finish[0]].get("run")):
        bad.append("%s: the finishing step signs exactly when the run is ready to (-Sign:%s)" % (label, when_signing))
    for i, step in enumerate(steps):
        reads = any("dist/" in text for _, text in walk(step))
        if reads and i != asset[0] and i < finish[0]:
            bad.append("%s, step '%s': reads the installers before they are finished" % (label, step.get("name")))
        if i > finish[0] and "scripts/windows-sign.ps1" in str(step.get("run")):
            bad.append("%s, step '%s': signs after the finishing step, and the EXE carries the MSI as it was" % (label, step.get("name")))

    check = "scripts/windows-installer/check.ps1"
    tables = at(check + " -Part 1, 2 ")
    upload = [i for i, s in enumerate(steps) if str(s.get("uses", "")).startswith("actions/upload-artifact@")]
    if len(tables) != 1 or not always(steps[tables[0]]) or not upload or not finish[0] < tables[0] < upload[0]:
        bad.append("%s: parts 1 and 2 of %s must run in every run, between the finishing step and the upload" % (label, check))
    elif "-Signed:" + when_signing not in str(steps[tables[0]].get("run")):
        bad.append("%s: %s must ask for signatures exactly when the run signs (-Signed:%s)" % (label, check, when_signing))

    label = "release.yml, job check-windows-installer"
    job = jobs.get("check-windows-installer")
    if not isinstance(job, dict):
        return bad + ["%s: is missing, so nobody installs, updates and removes the finished installers" % label]
    if not {"plan", "build-windows"} <= set(needs_of(job)) or unwrap(job.get("if")) != CHECK_INSTALLER or job.get("continue-on-error"):
        bad.append("%s: must need plan and build-windows and run whenever Windows is built, a dry run included" % label)
    if job.get("permissions") != {"contents": "read"} or "environment" in job or any(True for path, text in walk(job) for _ in secret_reads(path, text)):
        bad.append("%s: runs the packages it is handed as an administrator, so it reads the repository and nothing else: no environment, no secret" % label)
    own = [s for s in steps_of(job) if check + " -Part $env:PART " in str(s.get("run"))]
    parts = ((job.get("strategy") or {}).get("matrix") or {}).get("part")
    if len(own) != 1 or not always(own[0]) or (own[0].get("env") or {}).get("PART") != "${{ matrix.part }}" or parts != [3, 4, 5]:
        bad.append("%s: must run parts 3, 4 and 5 of %s" % (label, check))
    if not any(str(s.get("uses", "")).startswith("actions/download-artifact@") and (s.get("with") or {}).get("name") == "Ghostlane-windows-amd64"
               for s in steps_of(job)):
        bad.append("%s: must take the installers this run built (Ghostlane-windows-amd64)" % label)
    return bad


def check_release(doc):
    bad = []
    label = "release.yml"
    on = triggers(doc)
    if set(on) != {"workflow_dispatch"}:
        bad.append("%s must start by workflow_dispatch alone: any other trigger carries no inputs for the guard to read" % label)
    inputs = (on.get("workflow_dispatch") or {}).get("inputs") or {}
    # The four inputs main dispatches with today keep their defaults; the two
    # new ones default to what main does today.
    for name, kind, default in (("platforms", "choice", "test-macos"), ("play_track", "choice", "internal"),
                                ("gate", "choice", "required"), ("gate_reason", "string", ""),
                                ("dry_run", "boolean", False), ("signed_head", "string", "")):
        got = inputs.get(name) if isinstance(inputs.get(name), dict) else {}
        if got.get("type") != kind or got.get("default") != default or type(got.get("default")) is not type(default):
            bad.append("%s: the input %s must be a %s with the default %r" % (label, name, kind, default))
    if doc.get("permissions") != {"contents": "read"}:
        bad.append("%s: the workflow's own permissions must be contents: read and nothing else" % label)

    jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}
    plan = jobs.get("plan") if isinstance(jobs.get("plan"), dict) else {}
    steps = steps_of(plan)
    if "if" in plan or needs_of(plan):
        bad.append("%s: the plan job must run first and always, it holds the guard" % label)
    at = [i for i, s in enumerate(steps) if s.get("id") == "guard"]
    if len(at) != 1:
        bad.append("%s: the plan job needs exactly one step with the id guard, the one that runs scripts/release-guard.sh decide" % label)
    else:
        guard = steps[at[0]]
        want = {"GUARD_REF": "${{ github.ref }}", "GUARD_SHA": "${{ github.sha }}",
                "GUARD_DRY_RUN": "${{ inputs.dry_run }}", "GUARD_SIGNED_HEAD": "${{ inputs.signed_head }}",
                "GUARD_PLAY_TRACK": "${{ inputs.play_track }}"}
        if guard.get("env") != want:
            bad.append("%s: the guard step must read exactly the ref, the commit and the three inputs: %s" % (label, want))
        if "scripts/release-guard.sh decide" not in str(guard.get("run")):
            bad.append("%s: the guard step must run scripts/release-guard.sh decide" % label)
        if "if" in guard or guard.get("continue-on-error"):
            bad.append("%s: the guard step must run always and must be able to fail the run" % label)
        for s in steps[:at[0]]:
            w = s.get("with") or {}
            if not str(s.get("uses", "")).startswith("actions/checkout@") or "ref" in w or "repository" in w:
                bad.append("%s: nothing runs before the guard but the checkout of the commit being built" % label)
        pins = [i for i, s in enumerate(steps) if "scripts/release-guard.sh pin" in str(s.get("run"))]
        if len(pins) != 1 or pins[0] < at[0]:
            bad.append("%s: the plan job needs one step after the guard that runs scripts/release-guard.sh pin" % label)
        else:
            pin = steps[pins[0]]
            if (pin.get("env") or {}).get("GUARD_SIGNED") != "${{ steps.guard.outputs.signed }}":
                bad.append("%s: the pin step must be told whether the run signs (GUARD_SIGNED from the guard's output)" % label)
            if "if" in pin or pin.get("continue-on-error"):
                bad.append("%s: the pin step must run always and must be able to fail the run" % label)
        notes = [i for i, s in enumerate(steps) if "scripts/release-guard.sh notes" in str(s.get("run"))]
        if len(notes) != 1 or notes[0] < at[0]:
            bad.append("%s: the plan job needs one step after the guard that runs scripts/release-guard.sh notes" % label)
        else:
            note = steps[notes[0]]
            if (note.get("env") or {}).get("GUARD_SIGNED") != "${{ steps.guard.outputs.signed }}":
                bad.append("%s: the notes step must be told whether the run signs (GUARD_SIGNED from the guard's output)" % label)
            if "if" in note or note.get("continue-on-error"):
                bad.append("%s: the notes step must run always and must be able to fail the run" % label)
            if "docs/site" not in str((steps[0].get("with") or {}).get("sparse-checkout", "docs/site")):
                bad.append("%s: the plan job's checkout must hold docs/site, which the notes step reads" % label)
        phones = [i for i, s in enumerate(steps) if "scripts/release-guard.sh phone" in str(s.get("run"))]
        if len(phones) != 1 or phones[0] < at[0]:
            bad.append("%s: the plan job needs one step after the guard that runs scripts/release-guard.sh phone" % label)
        else:
            phone = steps[phones[0]]
            if phone.get("env") != {"GUARD_SIGNED": "${{ steps.guard.outputs.signed }}", "GUARD_PLATFORMS": "${{ inputs.platforms }}"}:
                bad.append("%s: the phone step must be told whether the run signs and what it builds" % label)
            if "if" in phone or phone.get("continue-on-error"):
                bad.append("%s: the phone step must run always and must be able to fail the run" % label)
            if "iosApp/PacketTunnel" not in str((steps[0].get("with") or {}).get("sparse-checkout", "iosApp/PacketTunnel")):
                bad.append("%s: the plan job's checkout must hold iosApp/PacketTunnel, which the phone step reads" % label)
    outputs = plan.get("outputs") or {}
    for key in ("signed", "play_track"):
        if outputs.get(key) != "${{ steps.guard.outputs.%s }}" % key:
            bad.append("%s: plan's output %s must be the guard step's own" % (label, key))

    # The guard's answer is compared with 'true' and nothing else: `== true`
    # is never equal, and a bare output is true for the text 'false' as well.
    for path, text in walk(doc):
        for expr in expressions(path, text):
            rest = re.sub(r"needs\.plan\.outputs\.signed [=!]= 'true'", "", expr)
            if "needs.plan.outputs.signed" in rest:
                bad.append("%s, %s: compare needs.plan.outputs.signed with 'true' (== or !=), nothing else" % (label, where(doc, path)))
            rest = re.sub(r"steps\.guard\.outputs\.signed [=!]= 'true'", "", expr)
            if "steps.guard.outputs.signed" in rest and expr != "steps.guard.outputs.signed":
                bad.append("%s, %s: compare steps.guard.outputs.signed with 'true', or pass it on whole" % (label, where(doc, path)))
        if "inputs.play_track" in text and path != ("jobs", "plan", "steps", at[0] if len(at) == 1 else -1, "env", "GUARD_PLAY_TRACK"):
            bad.append("%s, %s: the Play track is the guard's (needs.plan.outputs.play_track), never the input itself" % (label, where(doc, path)))

    for name, job in jobs.items():
        if not isinstance(job, dict):
            continue
        if any("needs.plan." in text for _, text in walk(job)) and "plan" not in needs_of(job):
            bad.append("%s, job %s: names plan's outputs without needing plan, so they are empty" % (label, name))
        if "secrets" in job and not isinstance(job["secrets"], dict):
            bad.append("%s, job %s: hands every secret to another workflow (secrets: %s)" % (label, name, job["secrets"]))
        if wide(without_login(job)) and not signed_job(job):
            bad.append("%s, job %s: has more than read permissions and is reached in a dry run (ask for %s in its if)" % (label, name, SIGNED))
        for step in steps_of(job):
            w = step.get("with") or {}
            if (str(step.get("uses", "")).startswith("actions/checkout@") and "repository" not in w and "ref" in w
                    and not signed_step(job, step)):
                bad.append("%s, job %s: checks out another commit of this repository than the one the guard read" % (label, name))
            if "play-upload.py" in str(step.get("run")) and not (
                    signed_step(job, step) and asks(step.get("if"), "needs.plan.outputs.play_track != 'none'")):
                bad.append("%s, job %s: the upload to Google Play must ask for %s and for a track that is not none" % (label, name, SIGNED))
        if name.startswith("build-"):
            if signed_job(job):
                bad.append("%s, job %s: is not reached in a dry run, so a dry run would build nothing of it" % (label, name))
            if not any(str(s.get("uses", "")).startswith("actions/upload-artifact@") and not signed_step(job, s)
                       for s in steps_of(job)):
                bad.append("%s, job %s: keeps no artifact in a dry run" % (label, name))

    # A build GitHub drops for want of a runner is no failure to the job that
    # waits for it, so publishing asks every build, staple and check of a finished
    # package for its success.
    publish = jobs.get("publish-nightly") if isinstance(jobs.get("publish-nightly"), dict) else {}
    for name in sorted(n for n in jobs if n.startswith(("build-", "staple-", "check-"))):
        if name not in needs_of(publish) or not asks(publish.get("if"), "needs.%s.result == 'success'" % name):
            bad.append("%s, job publish-nightly: must need %s and ask for needs.%s.result == 'success', or a release goes out without it" % (label, name, name))

    calls = [(n, j) for n, j in jobs.items() if isinstance(j, dict) and j.get("uses") == GATE_USES]
    if len(calls) != 1:
        bad.append("%s: exactly one job calls %s" % (label, GATE_USES))
    for name, job in calls:
        w = job.get("with") or {}
        if w.get("dry") != "${{ needs.plan.outputs.signed != 'true' }}":
            bad.append("%s, job %s: must call the gate dry whenever the run does not sign (dry: ${{ needs.plan.outputs.signed != 'true' }})" % (label, name))
        if w.get("mode") != "release" or "if" in job:
            bad.append("%s, job %s: the gate is called as a release and in every run, a dry one for its skipped report" % (label, name))
    return bad + check_windows_installers(doc) + secret_scan(doc, label)


def room_calls(job):
    """Each call of scripts/gate-run.sh in a job that may join a room: every
    mention whose next word is not plainly one of NO_ROOM. Any string of the
    job counts, not only a step's script."""
    found = []
    for _, text in walk(job):
        for m in RUNNER.finditer(text):
            if m.group(1) not in ("", '"', "'") or m.group(2) not in NO_ROOM:
                found.append(norm(m.group(0)))
    return list(dict.fromkeys(found))


def check_gate(doc):
    bad = []
    label = "gate.yml"
    on = triggers(doc)
    push = on.get("push") if isinstance(on.get("push"), dict) else {}
    if push.get("branches") != ["**", "!rust/**", "!dependabot/**"]:
        bad.append("%s: a push starts the gate on every branch but those under rust/ and dependabot/ "
                   "(branches: '**', then '!rust/**' and '!dependabot/**')" % label)
    if push.get("paths") != GATE_PATHS:
        bad.append("%s: the push trigger's paths are the pin's and the gate's own: %s" % (label, GATE_PATHS))
    dry = ((on.get("workflow_call") or {}).get("inputs") or {}).get("dry")
    if not isinstance(dry, dict) or dry.get("type") != "boolean" or dry.get("default") is not False:
        bad.append("%s: a caller's input dry must be a boolean that defaults to false" % label)
    jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}
    resolve = jobs.get("resolve") if isinstance(jobs.get("resolve"), dict) else {}
    r = [s for s in steps_of(resolve) if s.get("id") == "r"]
    if len(r) != 1 or (r[0].get("env") or {}).get("GATE_CALL_DRY") != "${{ inputs.dry }}":
        bad.append("%s: the resolve step must hand the caller's dry to scripts/gate-resolve.sh (GATE_CALL_DRY)" % label)
    for key in ("skip", "dry", "dry_reason"):
        if (resolve.get("outputs") or {}).get(key) != "${{ steps.r.outputs.%s }}" % key:
            bad.append("%s: resolve's output %s must be the resolve step's own" % (label, key))
    for name, job in jobs.items():
        if not isinstance(job, dict):
            continue
        why = []
        if any(True for path, text in walk(job) for _ in secret_reads(path, text)):
            why.append("holds a secret")
        calls = room_calls(job)
        if calls:
            why.append("can join a room (%s)" % ", ".join(calls))
        if not why:
            continue
        terms = conjuncts(unwrap(job["if"])) if "if" in job else None
        missing = [g for g in LEG_GUARDS if terms is None or g not in terms]
        if missing or "resolve" not in needs_of(job):
            bad.append("%s, job %s: %s, so its if must ask for each of %s (missing: %s)" % (
                label, name, " and ".join(why), list(LEG_GUARDS), missing or "needs: resolve"))
    verdict = jobs.get("verdict") if isinstance(jobs.get("verdict"), dict) else {}
    skipped = [s for s in steps_of(verdict) if s.get("id") == "skipped"]
    want = "${{ needs.resolve.outputs.dry == 'true' && needs.resolve.outputs.dry_reason || inputs.skip_reason }}"
    if (len(skipped) != 1 or (skipped[0].get("env") or {}).get("REASON") != want
            or unwrap(skipped[0].get("if")) != "needs.resolve.outputs.skip == 'true'"):
        bad.append("%s: the verdict's skipped report must take a dry run's fixed reason (REASON: %s)" % (label, want))
    return bad


def check_dry_workflow(doc):
    bad = []
    label = "release-dry.yml"
    if doc.get("permissions") != {"contents": "read"}:
        bad.append("%s: its permissions must be contents: read and nothing else" % label)
    for name, job in (doc.get("jobs") or {}).items():
        if isinstance(job, dict) and wide(job.get("permissions")):
            bad.append("%s, job %s: has more than read permissions" % (label, name))
    for path, text in walk(doc):
        if any(True for _ in secret_reads(path, text)):
            bad.append("%s, %s: reads a secret" % (label, where(doc, path)))
    return bad


class FakeGitHub:
    """api.github.com on 127.0.0.1: exact path (query included) -> (status, body)."""

    def __init__(self, routes):
        self.routes = routes
        self.seen = []
        fake = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):  # noqa: N802 - http.server's name
                fake.seen.append(self.path)
                status, body = fake.routes.get(self.path, (404, {"message": "Not Found"}))
                data = json.dumps(body).encode()
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def log_message(self, *args):
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)

    def __enter__(self):
        self.thread.start()
        return self

    def __exit__(self, *exc):
        self.server.shutdown()
        self.server.server_close()

    @property
    def url(self):
        return "http://127.0.0.1:%d" % self.server.server_address[1]


def run(script, *args, env, cwd):
    base = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": cwd, "LANG": "C.UTF-8",
            "NO_PROXY": "*", "no_proxy": "*", "GITHUB_API_URL": "http://127.0.0.1:9"}
    base.update({k: v for k, v in env.items() if v is not None})
    return subprocess.run(["bash", script, *args], env=base, capture_output=True, text=True, timeout=120, cwd=cwd)


def outputs(text):
    return dict(line.split("=", 1) for line in text.splitlines() if "=" in line)


def check_decide(scripts):
    """scripts/release-guard.sh decide: when a run may sign."""
    guard = os.path.join(scripts, "release-guard.sh")
    if not os.path.isfile(guard):
        return ["scripts/release-guard.sh is missing: nothing decides whether a run signs"]
    bad = []
    this, other = "a" * 40, "b" * 40
    main, topic = "refs/heads/main", "refs/heads/rust/all"
    # what, ref, commit, dry_run, signed_head, play_track -> signed (None: the run is refused), track
    cases = (
        ("main with today's inputs signs", main, this, "false", "", "internal", "true", "internal"),
        ("main keeps the track it was asked for", main, this, "false", "", "production", "true", "production"),
        ("main keeps a track of none", main, this, "false", "", "none", "true", "none"),
        ("main with dry_run is dry and its track is none", main, this, "true", "", "internal", "false", "none"),
        ("off main is dry", topic, this, "false", "", "internal", "false", "none"),
        ("off main is dry on a topic branch", "refs/heads/rust/t/x", this, "false", "", "production", "false", "none"),
        ("off main signs when signed_head is the commit", topic, this, "false", this, "internal", "true", "internal"),
        ("dry_run wins over signed_head", topic, this, "true", this, "internal", "false", "none"),
        ("signed_head for another commit refuses the run", topic, this, "false", other, "internal", None, None),
        ("signed_head for another commit refuses on main too", main, this, "false", other, "internal", None, None),
        ("a short signed_head refuses the run", topic, this, "false", this[:12], "internal", None, None),
        ("an upper-case signed_head refuses the run", topic, this, "false", this.upper(), "internal", None, None),
        ("a tag is off main", "refs/tags/v1.0.1", this, "false", "", "internal", "false", "none"),
        ("a branch that starts with main is off main", "refs/heads/main-2", this, "false", "", "internal", "false", "none"),
        ("a branch that ends with main is off main", "refs/heads/x/main", this, "false", "", "internal", "false", "none"),
        ("a pull request's ref is off main", "refs/pull/1/merge", this, "false", "", "internal", "false", "none"),
        ("no commit refuses the run", main, "", "false", "", "internal", None, None),
        ("no ref refuses the run", "", this, "false", "", "internal", None, None),
        ("an empty dry_run refuses the run", main, this, "", "", "internal", None, None),
        ("a dry_run that is neither true nor false refuses the run", main, this, "yes", "", "internal", None, None),
        ("an unknown track refuses the run", main, this, "false", "", "beta", None, None),
    )
    with tempfile.TemporaryDirectory() as tmp:
        for what, ref, sha, dry_run, head, track, signed, want_track in cases:
            r = run(guard, "decide", cwd=tmp, env={
                "GUARD_REF": ref, "GUARD_SHA": sha, "GUARD_DRY_RUN": dry_run, "GUARD_SIGNED_HEAD": head,
                "GUARD_PLAY_TRACK": track})
            out = outputs(r.stdout)
            if signed is None:
                if r.returncode == 0 or r.stdout.strip():
                    bad.append("release-guard.sh decide: %s (exit %d, wrote %r)" % (what, r.returncode, r.stdout))
            elif r.returncode != 0 or out.get("signed") != signed or out.get("play_track") != want_track:
                bad.append("release-guard.sh decide: %s (exit %d, wrote %r, said %r)" % (
                    what, r.returncode, r.stdout, r.stderr.strip()))
    return bad


def check_pin(scripts):
    """scripts/release-guard.sh pin: a run that signs builds only what the store line holds."""
    guard = os.path.join(scripts, "release-guard.sh")
    if not os.path.isfile(guard):
        return []
    bad = []
    pin = "c0de" * 10
    with tempfile.TemporaryDirectory() as tmp:
        box = os.path.join(tmp, "scripts")
        os.mkdir(box)
        for name in ("release-guard.sh", "gate-api.sh"):
            shutil.copy2(os.path.join(scripts, name), os.path.join(box, name))
        with open(os.path.join(box, "ghostlane-core-pin.sh"), "w") as f:
            f.write('GHOSTLANE_CORE_REPO="${GHOSTLANE_CORE_REPO:-fake-owner/fake-core}"\n' + "GHOSTLANE_CORE_COMMIT=" + pin + "\n")
        route = "/repos/fake-owner/fake-core/compare/%s...ghostlane" % pin
        # what, GUARD_SIGNED, the comparison GitHub answers (None: 404) -> exit
        cases = (
            ("a pin that is the store line's head passes", "true", {"status": "identical"}, 0),
            ("a pin the store line is ahead of passes", "true", {"status": "ahead", "ahead_by": 3}, 0),
            ("a pin ahead of the store line refuses a run that signs", "true", {"status": "behind", "behind_by": 2}, 1),
            ("a pin beside the store line refuses a run that signs", "true", {"status": "diverged"}, 1),
            ("a comparison GitHub does not give refuses a run that signs", "true", None, 1),
            ("an answer without a status refuses a run that signs", "true", {}, 1),
            ("a dry run only reports a pin off the store line", "false", {"status": "diverged"}, 0),
            ("a dry run only reports a comparison GitHub does not give", "false", None, 0),
            ("a run that was not told it signs only reports", "", {"status": "behind"}, 0),
        )
        for what, signed, answer, want in cases:
            with FakeGitHub({route: (200, answer)} if answer is not None else {}) as gh:
                r = run(os.path.join(box, "release-guard.sh"), "pin", cwd=tmp, env={
                    "GITHUB_API_URL": gh.url, "GUARD_SIGNED": signed, "GH_TOKEN": "fake-token",
                    "GHOSTLANE_CORE_REPO": "another-owner/another-core"})
                if r.returncode != want:
                    bad.append("release-guard.sh pin: %s (exit %d, said %r)" % (what, r.returncode, r.stderr.strip()))
                if gh.seen != [route]:
                    bad.append("release-guard.sh pin: %s: it must ask GitHub for the pin file's commit against `ghostlane` and nothing else (asked %r)" % (what, gh.seen))
                if want == 1 and "ghostlane" not in r.stderr:
                    bad.append("release-guard.sh pin: %s: the refusal must name the branch" % what)
                if "fake-token" in r.stdout + r.stderr:
                    bad.append("release-guard.sh pin: %s: the token is printed" % what)
    return bad


def check_notes(scripts):
    """scripts/release-guard.sh notes: a run that signs has its page of news in both languages."""
    guard = os.path.join(scripts, "release-guard.sh")
    if not os.path.isfile(guard):
        return []
    bad = []
    english, russian = "# 1.0.999\n\n- A light theme.\n", "# 1.0.999\n\n- Светлая тема.\n"
    # what, GUARD_SIGNED, GUARD_VERSION, en, ru -> exit, a word of the refusal
    cases = (
        ("both pages pass", "true", "1.0.999", english, russian, 0, ""),
        ("no page at all refuses a run that signs", "true", "1.0.999", None, None, 1, "docs/site/en/whats-new/1.0.999.md is not there"),
        ("no Russian page refuses a run that signs", "true", "1.0.999", english, None, 1, "docs/site/ru/whats-new/1.0.999.md is not there"),
        ("no English page refuses a run that signs", "true", "1.0.999", None, russian, 1, "docs/site/en/whats-new/1.0.999.md is not there"),
        ("a page with a heading alone refuses a run that signs", "true", "1.0.999", "# 1.0.999\n", russian, 1, "no point to read"),
        ("an English page under ru refuses a run that signs", "true", "1.0.999", english, english, 1, "not in Russian"),
        ("the pages of another version are not this one's", "true", "1.0.998", english, russian, 1, "1.0.998.md is not there"),
        ("a version that is no version is refused", "true", "", english, russian, 1, "not 1.0.N"),
        ("a dry run only reports a missing page", "false", "1.0.999", None, None, 0, "is not there"),
        ("a run that was not told it signs only reports", "", "1.0.999", english, None, 0, "is not there"),
    )
    for what, signed, version, en, ru, want, word in cases:
        with tempfile.TemporaryDirectory() as tmp:
            os.mkdir(os.path.join(tmp, "scripts"))
            shutil.copy2(guard, os.path.join(tmp, "scripts", "release-guard.sh"))
            for lang, text in (("en", en), ("ru", ru)):
                if text is not None:
                    folder = os.path.join(tmp, "docs", "site", lang, "whats-new")
                    os.makedirs(folder)
                    with open(os.path.join(folder, "1.0.999.md"), "w", encoding="utf-8") as f:
                        f.write(text)
            r = run(os.path.join(tmp, "scripts", "release-guard.sh"), "notes", cwd=tmp,
                    env={"GUARD_SIGNED": signed, "GUARD_VERSION": version})
            if r.returncode != want or word not in r.stderr:
                bad.append("release-guard.sh notes: %s (exit %d, said %r)" % (what, r.returncode, r.stderr.strip()))
    return bad


def check_phone(scripts):
    """scripts/release-guard.sh phone: what the iPhone is told of the tunnel was tried on a phone first."""
    guard = os.path.join(scripts, "release-guard.sh")
    if not os.path.isfile(guard):
        return []
    bad = []
    tunnel = ("ProfileFlags.swift", "TunPlatform.swift", "TunArrangement.swift", "HevConfiguration.swift", "HevTunnel.swift",
              "Info.plist", "PacketTunnel.entitlements", "../../scripts/hev-pins.sh")
    # what, GUARD_SIGNED, GUARD_PLATFORMS, the file changed after the phone, a record -> exit, a word of what it says
    cases = [
        ("what a phone tried goes out with the rest", "true", "all", None, True, 0, "1.0.998"),
        ("no record refuses a run that signs", "true", "all", None, False, 1, "no phone has tried"),
        ("Android and iPhone together are no trial", "true", "mobile", tunnel[0], True, 1, "no phone has tried"),
        ("an iPhone build alone is the trial", "true", "ios", tunnel[0], True, 0, ""),
        ("a desktop release has no iPhone in it", "true", "desktop", tunnel[0], True, 0, ""),
        ("a console release has no iPhone in it", "true", "cli", tunnel[0], True, 0, ""),
        ("a dry run only reports", "false", "all", tunnel[0], True, 0, "no phone has tried"),
        ("a run that was not told it signs only reports", "", "all", tunnel[0], True, 0, "no phone has tried"),
        ("platforms nobody knows are refused", "true", "everything", None, True, 1, "platforms"),
        ("no platforms are refused", "true", "", None, True, 1, "platforms"),
    ] + [("a change of %s refuses a run that signs" % name, "true", "all", name, True, 1, "no phone has tried") for name in tunnel]
    for what, signed, platforms, changed, record, want, word in cases:
        with tempfile.TemporaryDirectory() as tmp:
            box = os.path.join(tmp, "scripts", "release-guard.sh")
            os.makedirs(os.path.join(tmp, "iosApp", "PacketTunnel"))
            os.mkdir(os.path.join(tmp, "scripts"))
            shutil.copy2(guard, box)
            for name in tunnel:
                with open(os.path.join(tmp, "iosApp", "PacketTunnel", name), "w") as f:
                    f.write("%s as the phone had it\n" % name)
            if record:
                line = run(box, "phone-record", "1.0.998", cwd=tmp, env={}).stdout
                with open(os.path.join(tmp, "scripts", "iphone-tried.record"), "w") as f:
                    f.write("# a word on the record\n" + line)
            if changed:
                with open(os.path.join(tmp, "iosApp", "PacketTunnel", changed), "a") as f:
                    f.write("and one thing more\n")
            r = run(box, "phone", cwd=tmp, env={"GUARD_SIGNED": signed, "GUARD_PLATFORMS": platforms})
            if r.returncode != want or word not in r.stderr:
                bad.append("release-guard.sh phone: %s (exit %d, said %r)" % (what, r.returncode, r.stderr.strip()))
    return bad


def check_resolve(scripts):
    """scripts/gate-resolve.sh: which runs of the gate walk no leg."""
    bad = []
    rev = "0123456789ab"
    sha = rev + "c" * 28
    engine = "/repos/ghostlane-project/olcrtc"
    with tempfile.TemporaryDirectory() as tmp:
        box = os.path.join(tmp, "scripts")
        os.mkdir(box)
        for name in ("olcrtc-pin.sh", "gate-api.sh", "gate-resolve.sh", "gate-run.sh"):
            shutil.copy2(os.path.join(scripts, name), os.path.join(box, name))
        with open(os.path.join(box, "cores-pins.sh"), "w") as f:
            f.write('GO_VERSION="${GO_VERSION:-1.99.9}"\nOLCRTC_VERSION="${OLCRTC_VERSION:-v0.0.0-20260102030405-%s}"\n' % rev)
        paths = run(os.path.join(box, "gate-run.sh"), "paths", cwd=tmp, env={}).stdout.split()
        if not paths:
            return ["gate-run.sh paths names nothing, so the offline engine cannot be made up"]
        pin_only = {
            "%s/commits/%s" % (engine, rev): (200, {"sha": sha, "commit": {"committer": {"date": "2026-01-02T03:04:05Z"}}}),
            "%s/compare/%s...proofkit" % (engine, sha): (200, {"status": "ahead", "ahead_by": 2}),
        }
        with_gate = dict(pin_only)
        for path in paths:
            with_gate["%s/contents/%s?ref=%s" % (engine, path, sha)] = (200, [])
        release = {"GATE_EVENT": "workflow_dispatch", "GATE_CALL_MODE": "release", "GATE_CALL_ENGINE_SHA": sha,
                   "GATE_CALL_APP_VERSION": "1.0.999", "GATE_CALL_SKIP": "false"}
        main, topic = "refs/heads/main", "refs/heads/rust/all"
        live = "jitsi,mtslink"
        # what, routes, env -> dry, skip
        cases = (
            ("a push to main walks the legs", with_gate, {"GATE_EVENT": "push", "GITHUB_REF": main}, "false", "false"),
            ("the daily run walks the legs", with_gate, {"GATE_EVENT": "schedule", "GITHUB_REF": main}, "false", "false"),
            ("a manual run on main walks the legs", with_gate, {"GATE_EVENT": "workflow_dispatch", "GITHUB_REF": main}, "false", "false"),
            ("a release that signs walks the legs", with_gate, dict(release, GATE_CALL_DRY="false", GITHUB_REF=main), "false", "false"),
            ("a release that signs off main walks the legs", with_gate, dict(release, GATE_CALL_DRY="false", GITHUB_REF=topic), "false", "false"),
            ("a branch that only starts with rust is no branch under rust/", with_gate,
             {"GATE_EVENT": "push", "GITHUB_REF": "refs/heads/rustacean"}, "false", "false"),
            ("a push to rust/all walks no leg", pin_only, {"GATE_EVENT": "push", "GITHUB_REF": topic}, "true", "true"),
            ("a push to a topic under rust/ walks no leg", pin_only,
             {"GATE_EVENT": "push", "GITHUB_REF": "refs/heads/rust/t/R0-dry-runs"}, "true", "true"),
            ("a manual run under rust/ walks no leg", pin_only,
             {"GATE_EVENT": "workflow_dispatch", "GITHUB_REF": topic, "GATE_PROVIDERS": "vkcalls"}, "true", "true"),
            ("a dry release walks no leg", pin_only, dict(release, GATE_CALL_DRY="true", GITHUB_REF=topic), "true", "true"),
            ("a dry release on main walks no leg", pin_only, dict(release, GATE_CALL_DRY="true", GITHUB_REF=main), "true", "true"),
            ("a dry that is not plainly false is dry", pin_only, dict(release, GATE_CALL_DRY="yes", GITHUB_REF=main), "true", "true"),
            ("a break-glass skip is a skip and not a dry run", pin_only,
             dict(release, GATE_CALL_SKIP="true", GATE_CALL_SKIP_REASON="the relay is down", GATE_CALL_DRY="false", GITHUB_REF=main),
             "false", "true"),
        )
        for what, routes, env, dry, skip in cases:
            with FakeGitHub(routes) as gh:
                r = run(os.path.join(box, "gate-resolve.sh"), cwd=tmp, env=dict(
                    env, GITHUB_API_URL=gh.url, GITHUB_REF_NAME=env["GITHUB_REF"].split("/", 2)[2], GITHUB_SHA="1234567" + "0" * 33))
            out = outputs(r.stdout)
            reason = DRY_REASON if dry == "true" else ""
            if r.returncode != 0 or (out.get("dry"), out.get("skip"), out.get("dry_reason")) != (dry, skip, reason):
                bad.append("gate-resolve.sh: %s (exit %d; dry %r, skip %r, dry_reason %r; said %r)" % (
                    what, r.returncode, out.get("dry"), out.get("skip"), out.get("dry_reason"), r.stderr.strip()[-300:]))
            elif skip == "false" and out.get("providers") != live:
                bad.append("gate-resolve.sh: %s: the legs changed (%r)" % (what, out.get("providers")))
    return bad


def check_report(scripts):
    """The skipped report a dry run takes carries the fixed reason, and the verdict passes on it."""
    bad = []
    merge = os.path.join(scripts, "gate-merge-reports.py")
    with tempfile.TemporaryDirectory() as tmp:
        report = os.path.join(tmp, "gate-report.json")
        r = subprocess.run(["python3", "-I", merge, "skipped", "--reason", DRY_REASON, "--engine-commit", "f" * 40,
                            "--engine-ref", "v0.0.0", "--app-version", "1.0.999", "--mode", "release",
                            "--out-json", report, "--out-md", os.path.join(tmp, "gate-report.md")],
                           capture_output=True, text=True, timeout=60)
        if r.returncode != 0:
            return ["gate-merge-reports.py skipped failed: %s" % r.stderr.strip()]
        with open(report) as f:
            rep = json.load(f)
        if rep.get("skipped") is not True or rep.get("reason") != DRY_REASON:
            bad.append("the skipped report does not carry the dry run's reason whole: %r" % rep.get("reason"))
        r = subprocess.run(["python3", "-I", merge, "decide", "--report", report, "--skip", "true",
                            "--unit-result", "skipped", "--suite-result", "skipped", "--step", "upload=success"],
                           capture_output=True, text=True, timeout=60)
        if r.returncode != 0:
            bad.append("the verdict fails on a dry run's skipped report: %s" % r.stdout.strip())
    return bad


# What a release is made of and what may start it: see the head of this file.
PINNED = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_./-]+@[0-9a-f]{40}$")
# An action that keeps a cache unless it is told not to: the input and the value that tells it.
CACHES_BY_DEFAULT = {
    "gradle/actions/setup-gradle": ("cache-disabled", True),
    "actions/setup-go": ("cache", False),
    "docker/setup-qemu-action": ("cache-image", False),
    "docker/setup-buildx-action": ("cache-binary", False),
}
# Inputs that switch a cache on.
CACHE_INPUTS = ("cache", "cache-from", "cache-to")


def local_path(uses):
    """The file of a `./` workflow or action: release.yml checks this repository out into olcbox/."""
    rel = uses[2:]
    if rel.startswith("olcbox/"):
        rel = rel[len("olcbox/"):]
    return rel if rel.endswith((".yml", ".yaml")) else rel + "/action.yml"


def released_files(load_doc):
    """release.yml, every workflow it calls with secrets and all that one calls, and their composite actions."""
    seen, queue = {}, [(RELEASE, False)]
    while queue:
        rel, inside = queue.pop()
        if rel in seen:
            continue
        doc = load_doc(rel)
        if doc is None:
            continue
        seen[rel] = doc
        jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}
        steps = [s for j in jobs.values() if isinstance(j, dict) for s in steps_of(j)]
        steps += steps_of(doc.get("runs") or {})
        for step in steps:
            if str(step.get("uses", "")).startswith("./"):
                queue.append((local_path(step["uses"]), inside))
        for job in jobs.values():
            if isinstance(job, dict) and str(job.get("uses", "")).startswith("./") and (inside or "secrets" in job):
                queue.append((local_path(job["uses"]), True))
    return seen


def check_supply(files):
    """A release restores no cache and runs no action that can change under its name."""
    bad = []
    for rel, doc in files.items():
        jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}
        units = [("job %s" % n, j) for n, j in jobs.items() if isinstance(j, dict)]
        if "runs" in doc:
            units.append(("the action", doc["runs"]))
        for label, unit in units:
            for step in [unit] + steps_of(unit):
                uses = str(step.get("uses", ""))
                if not uses or uses.startswith("./"):
                    continue
                at = "%s, %s" % (rel, label)
                if not PINNED.match(uses):
                    bad.append("%s: %s is not pinned by a full commit id" % (at, uses))
                action = uses.split("@")[0]
                w = step.get("with") or {}
                if action == "actions/cache" or action.startswith("actions/cache/"):
                    bad.append("%s: %s restores or saves a cache; a release builds from its pins" % (at, action))
                elif action in CACHES_BY_DEFAULT:
                    name, off = CACHES_BY_DEFAULT[action]
                    if w.get(name) is not off:
                        bad.append("%s: %s keeps a cache unless told not to (%s: %s)" % (at, action, name, str(off).lower()))
                if action not in CACHES_BY_DEFAULT:
                    for name in CACHE_INPUTS:
                        if w.get(name) not in (None, "", False):
                            bad.append("%s: %s is told to use a cache (%s)" % (at, action, name))
    return bad


# The leak check each platform's build needs. None: no runner can run one for it yet.
LEAKS = {"build-windows": "windows-leaks", "build-macos": "mac-leaks", "build-linux": "linux-leaks",
         "build-cli": "linux-leaks", "build-cli-router": "linux-leaks", "build-android": "android-leaks",
         "build-ios": None}
# And the plan output that says the platform of a check is being built.
BUILT = {"windows-leaks": ("windows",), "mac-leaks": ("macos_any",), "linux-leaks": ("linux", "cli"),
         "android-leaks": ("android",)}
PLATFORMS = ("windows", "macos_any", "linux", "cli", "android", "ios")
EXPR_TOKEN = re.compile(r"\s*('(?:[^']|'')*'|&&|\|\||==|!=|!|\(|\)|[A-Za-z_][A-Za-z0-9_.*-]*)")
STATUS = ("success(", "failure(", "always(", "cancelled(")


def evaluate(expr, names, functions):
    """The part of GitHub's expression language the job conditions of release.yml use."""
    tokens, at = [], 0
    while at < len(expr):
        m = EXPR_TOKEN.match(expr, at)
        if not m:
            if expr[at:].strip():
                raise ValueError("cannot read %r in %r" % (expr[at:], expr))
            break
        tokens.append(m.group(1))
        at = m.end()

    def take(want=None):
        token = tokens.pop(0)
        if want is not None and token != want:
            raise ValueError("expected %r in %r" % (want, expr))
        return token

    def either():
        value = both()
        while tokens and tokens[0] == "||":
            take()
            other = both()
            value = value or other
        return value

    def both():
        value = equal()
        while tokens and tokens[0] == "&&":
            take()
            other = equal()
            value = value and other
        return value

    def equal():
        value = unary()
        while tokens and tokens[0] in ("==", "!="):
            op = take()
            other = unary()
            value = (value == other) if op == "==" else (value != other)
        return value

    def unary():
        token = take()
        if token == "!":
            return not unary()
        if token == "(":
            value = either()
            take(")")
            return value
        if token.startswith("'"):
            return token[1:-1].replace("''", "'")
        if token in ("true", "false"):
            return token == "true"
        if tokens and tokens[0] == "(":
            take()
            take(")")
            return functions[token]()
        return names.get(token, "")

    value = either()
    if tokens:
        raise ValueError("left over %r in %r" % (tokens, expr))
    return value


def simulate(doc, built, gate="required", signed=True, outcome=None):
    """Each job's result as GitHub would give it. `outcome` fixes the result of a job that runs; a job
    named in it with 'skipped' is skipped whatever its `if` says."""
    outcome = outcome or {}
    jobs = doc["jobs"]
    names = {"inputs.gate": gate}
    for p in PLATFORMS:
        names["needs.plan.outputs.%s" % p] = "true" if p in built else "false"
    every = set(PLATFORMS) <= set(built)
    names["needs.plan.outputs.signed"] = "true" if signed else "false"
    names["needs.plan.outputs.publish"] = "true" if every and signed else "false"
    result, ancestors = {}, {}
    while len(result) < len(jobs):
        ready = [n for n, j in jobs.items() if n not in result and all(d in result for d in needs_of(j))]
        if not ready:
            raise ValueError("the jobs' needs form a ring")
        for name in ready:
            job = jobs[name]
            needs = needs_of(job)
            ancestors[name] = set(needs).union(*[ancestors[d] for d in needs]) if needs else set()
            cond = unwrap(job["if"]) if "if" in job else "true"
            status = [result[a] for a in ancestors[name]]
            functions = {"success": lambda: all(r == "success" for r in status),
                         "failure": lambda: any(r == "failure" for r in status),
                         "cancelled": lambda: False, "always": lambda: True}
            runs = bool(evaluate(cond, names, functions))
            if not any(f in cond for f in STATUS):
                runs = runs and functions["success"]()
            fixed = outcome.get(name)
            result[name] = "skipped" if not runs or fixed == "skipped" else (fixed or "success")
            names["needs.%s.result" % name] = result[name]
    return result


def check_leaks(doc):
    """A platform whose leak check is not green is not built, and nothing is published; `gate: skip`
    alone leaves the checks out, and the run says so."""
    bad = []
    label = "release.yml"
    jobs = doc.get("jobs") if isinstance(doc.get("jobs"), dict) else {}
    for name in sorted(n for n in jobs if n.startswith("build-")):
        if name not in LEAKS:
            bad.append("%s, job %s: name its leak check here (LEAKS), or say that there is none" % (label, name))
        elif LEAKS[name] and LEAKS[name] not in needs_of(jobs[name]):
            bad.append("%s, job %s: must need %s" % (label, name, LEAKS[name]))
    for leak in sorted(BUILT):
        job = jobs.get(leak)
        if not isinstance(job, dict):
            bad.append("%s: the job %s is missing" % (label, leak))
            continue
        uses = "./.github/workflows/%s.yml" % leak
        if job.get("uses") != uses or "secrets" in job or "with" in job or job.get("continue-on-error"):
            bad.append("%s, job %s: calls %s with no secret and no input, so it checks the commit being released "
                       "with the pins that commit holds" % (label, leak, uses))
        path = os.path.join(ROOT, local_path(uses))
        if os.path.isfile(path):
            with open(path, encoding="utf-8") as f:
                called = yaml.safe_load(f)
            if "workflow_call" not in triggers(called):
                bad.append("%s: %s cannot be called (no workflow_call)" % (label, uses))
    if bad:
        return bad
    told = [s for s in steps_of(jobs.get("plan") or {}) if "inputs.gate == 'skip'" in str(s.get("if"))
            and "GITHUB_STEP_SUMMARY" in str(s.get("run")) and "leak" in str(s.get("run"))]
    if len(told) != 1:
        bad.append("%s, job plan: a step must write on the run's summary that the leak checks are skipped (gate: skip)" % label)
    builds = [n for n in LEAKS if n in jobs]
    after = [n for n in jobs if n.startswith(("publish-", "check-", "staple-", "notarise-")) or n == "speed"]
    everything = list(PLATFORMS)
    try:
        for signed in (True, False):
            run = "a signed run" if signed else "a dry run"
            green = simulate(doc, everything, signed=signed)
            want = builds + list(BUILT) + (after if signed else ["check-windows-installer", "speed"])
            for name in want:
                if green.get(name) != "success":
                    bad.append("%s: %s with every check green must run %s" % (label, run, name))
            for leak in BUILT:
                for red in ("failure", "cancelled", "skipped"):
                    got = simulate(doc, everything, signed=signed, outcome={leak: red})
                    for name in builds:
                        held = LEAKS[name] == leak
                        if (got[name] == "success") == held:
                            bad.append("%s: %s with %s %s: %s is %s" % (label, run, leak, red, name, got[name]))
                    for name in [n for n in jobs if n.startswith("publish-")]:
                        if got[name] != "skipped":
                            bad.append("%s: %s with %s %s must publish nothing (%s runs)" % (label, run, leak, red, name))
        skipped = simulate(doc, everything, gate="skip")
        for name in builds + after:
            if skipped.get(name) != "success":
                bad.append("%s: gate: skip must still run %s" % (label, name))
        for leak in BUILT:
            if skipped[leak] != "skipped":
                bad.append("%s: gate: skip must leave %s out" % (label, leak))
        for leak, outputs_of in BUILT.items():
            others = [p for p in PLATFORMS if p not in outputs_of]
            got = simulate(doc, others)
            if got[leak] != "skipped":
                bad.append("%s: %s runs though its platform is not built" % (label, leak))
            for name in builds:
                if LEAKS[name] != leak and got[name] != "success" and name in (
                        "build-windows", "build-macos", "build-android", "build-ios"):
                    bad.append("%s: without %s's platform %s must still be built" % (label, leak, name))
        for name in ("gate", "release_version", "plan"):
            got = simulate(doc, everything, outcome={name: "failure"})
            for job in builds + [n for n in jobs if n.startswith("publish-")]:
                if got[job] != "skipped":
                    bad.append("%s: with %s red, %s must not run" % (label, name, job))
    except (ValueError, KeyError) as error:
        bad.append("%s: the job conditions could not be read: %s" % (label, error))
    return bad


# Secrets a signed run may go without: the closed module (an open checkout releases without it) and the
# token with a fallback.
OPTIONAL = ("EXT_MODULE_DEPLOY_KEY", "EXT_MODULE_REPO", "RELEASE_TOKEN", "GITHUB_TOKEN")
PREFLIGHT = "release-secrets.sh"


def names_read(node):
    return {name for path, text in walk(node) for name, _ in secret_reads(path, text) if name}


def check_preflight(doc):
    """A signed run that lacks a secret stops and names it, before the job does anything else with one."""
    bad = []
    for jobname, job in (doc.get("jobs") or {}).items():
        if not isinstance(job, dict) or jobname == "gate":
            continue
        steps = steps_of(job)
        needed = names_read([s for s in steps] + [job.get("env") or {}]) - set(HARMLESS) - set(OPTIONAL)
        if not needed:
            continue
        label = "release.yml, job %s" % jobname
        at = [i for i, s in enumerate(steps) if PREFLIGHT in str(s.get("run"))]
        if len(at) != 1:
            bad.append("%s: one step must run scripts/%s for its secrets (%s)" % (label, PREFLIGHT, ", ".join(sorted(needed))))
            continue
        step = steps[at[0]]
        if step.get("continue-on-error") or not (signed_job(job) or unwrap(step.get("if", "")) == SIGNED):
            bad.append("%s: the step that checks the secrets runs in every signed run and can fail it" % label)
        env = step.get("env") or {}
        for name in sorted(needed):
            if env.get("HAS_" + name) != "${{ secrets.%s != '' }}" % name or not re.search(r"\b%s\b" % name, str(step.get("run"))):
                bad.append("%s: the step that checks the secrets leaves out %s" % (label, name))
        if any(names_read(s) - set(HARMLESS) - set(OPTIONAL) for s in steps[:at[0]]):
            bad.append("%s: a step reads a secret before the secrets are checked" % label)
    return bad


def check_preflight_script(scripts):
    script = os.path.join(scripts, "release-secrets.sh")
    if not os.path.isfile(script):
        return ["scripts/release-secrets.sh is missing"]
    bad = []
    with tempfile.TemporaryDirectory() as tmp:
        cases = (("all there", {"HAS_A_KEY": "true", "HAS_B_KEY": "true"}, 0, ()),
                 ("one missing", {"HAS_A_KEY": "true", "HAS_B_KEY": "false"}, 1, ("B_KEY",)),
                 ("one not told", {"HAS_A_KEY": "true"}, 1, ("B_KEY",)),
                 ("both missing", {}, 1, ("A_KEY", "B_KEY")))
        for what, env, want, named in cases:
            r = run(script, "A_KEY", "B_KEY", env=env, cwd=tmp)
            if r.returncode != want or not all(n in r.stdout + r.stderr for n in named):
                bad.append("release-secrets.sh: %s (exit %d, said %r)" % (what, r.returncode, r.stdout + r.stderr))
        if run(script, env={}, cwd=tmp).returncode == 0:
            bad.append("release-secrets.sh: passes when it is asked about nothing")
    return bad


# The workflows that hold a store's or a publisher's credential.
CREDENTIALS = (RELEASE, ".github/workflows/play-listing.yml", ".github/workflows/cli-repo.yml",
               ".github/workflows/cli-repo-resign.yml")


def check_credentials(rel, doc):
    """No secret for a whole job, and no package of Python's beside one unless its file and hash were
    named: it is installed in a step of its own, before any secret reaches the job."""
    bad = []
    for path, text in walk({"env": doc.get("env") or {},
                            "jobs": {n: {"env": j.get("env") or {}} for n, j in doc["jobs"].items()}}):
        for name, _ in secret_reads(path, text):
            if name not in HARMLESS:
                bad.append("%s, %s: secrets.%s is in the environment of every step; give it to the step that needs it"
                           % (rel, where(doc, path), name))
    for jobname, job in doc["jobs"].items():
        steps = steps_of(job)
        secretive = [i for i, s in enumerate(steps)
                     if names_read(s) - set(HARMLESS) - set(OPTIONAL) and PREFLIGHT not in str(s.get("run"))]
        for i, step in enumerate(steps):
            script = str(step.get("run", ""))
            for line in script.splitlines():
                if not re.search(r"\bpip[3]?[\"']?\s+install\b", line) or line.lstrip().startswith("#"):
                    continue
                label = "%s, job %s, step '%s'" % (rel, jobname, step.get("name"))
                if "--require-hashes" not in line or "--only-binary" not in line or not re.search(r"-r \S*requirements-[a-z]+\.txt", line):
                    bad.append("%s: pip install takes a requirements file with hashes (--require-hashes --only-binary=:all: -r ...)" % label)
                if i in secretive:
                    bad.append("%s: installs packages while a secret is in its environment" % label)
                if any(k < i for k in secretive):
                    bad.append("%s: installs packages after a secret has been in the job" % label)
    return bad


def check_requirements():
    bad = []
    for name in ("requirements-play.txt", "requirements-apple.txt"):
        path = os.path.join(SCRIPTS, name)
        if not os.path.isfile(path):
            bad.append("scripts/%s is missing" % name)
            continue
        with open(path, encoding="utf-8") as f:
            text = f.read().replace("\\\n", " ")
        lines = [l.strip() for l in text.splitlines() if l.strip() and not l.lstrip().startswith("#")]
        for line in lines:
            if not re.match(r"^[A-Za-z0-9._-]+==[A-Za-z0-9.]+(\s*;[^-]+)?(\s+--hash=sha256:[0-9a-f]{64})+$", line):
                bad.append("scripts/%s: not one exact version with its hashes: %s" % (name, line[:60]))
        if not lines:
            bad.append("scripts/%s names nothing" % name)
    return bad


def check_assets(doc):
    """The sums name each file once: what is for a reader of stack traces is no release asset."""
    bad = []
    for jobname, job in doc["jobs"].items():
        for step in steps_of(job):
            w = step.get("with") or {}
            if (str(step.get("uses", "")).startswith("actions/upload-artifact@")
                    and str(w.get("name", "")).startswith("Ghostlane-") and "symbols" in str(w.get("path"))):
                bad.append("release.yml, job %s: the native symbols are in an artifact the release takes" % jobname)
    sums = [s for s in steps_of(doc["jobs"]["publish-nightly"]) if s.get("name") == "Generate checksums and release notes"]
    if len(sums) != 1 or "uniq -d" not in str(sums[0].get("run")):
        bad.append("release.yml, job publish-nightly: must stop when two assets share a name, before it writes their sums")
    return bad


def planted(doc, check, plants):
    """Each plant changes a copy of the document; the check must then say `expect`."""
    bad = []
    for what, plant, expect in plants:
        mutant = copy.deepcopy(doc)
        try:
            plant(mutant)
        except (KeyError, IndexError, TypeError, StopIteration) as e:
            bad.append("self-test: '%s' could not be planted (%s: %s)" % (what, type(e).__name__, e))
            continue
        if not any(expect in line for line in check(mutant)):
            bad.append("self-test: planted '%s' and the check did not say '%s'" % (what, expect))
    return bad


def step_named(job, name):
    return next(s for s in job["steps"] if s.get("name") == name)


def step_moved(job, name, before):
    """Puts the step `name` in front of the step `before`."""
    step = step_named(job, name)
    job["steps"].remove(step)
    job["steps"].insert(job["steps"].index(step_named(job, before)), step)


def step_edited(job, name, old, new):
    step = step_named(job, name)
    if old not in step["run"]:
        raise KeyError(old)
    step["run"] = step["run"].replace(old, new)


def selftest(release, gate, scripts):
    j = lambda d: d["jobs"]  # noqa: E731
    win = lambda d: d["jobs"]["build-windows"]  # noqa: E731
    trial = lambda d: d["jobs"]["check-windows-installer"]  # noqa: E731
    finish, tables = "Finish and sign the installers", "The installers hold what the Store and an update need"
    leak = {"name": "A new step", "env": {"KEY": "${{ secrets.NEW_SIGNING_KEY }}"}, "run": "true"}
    release_plants = (
        ("the WiX that Compose downloads",
         lambda d: win(d)["steps"].remove(step_named(win(d), "Pack with the WiX of the image")), "must name the image's WiX"),
        ("the WiX named after the folder is built",
         lambda d: step_moved(win(d), "Pack with the WiX of the image", "Build Windows installers and portable zip"), "must name the image's WiX"),
        ("Skiko's library left unsigned",
         lambda d: step_edited(win(d), "Sign the program", "'app/skiko-windows-x64.dll', ", ""), "leaves out app/skiko-windows-x64.dll"),
        ("JNA's library left unsigned",
         lambda d: step_edited(win(d), "Sign the program", ", 'app/jnidispatch.dll'", ""), "leaves out app/jnidispatch.dll"),
        ("the app folder signed after it is packed",
         lambda d: step_moved(win(d), "Sign the program", "Prepare asset"), "signed in one step between building it and packing it"),
        ("installers nobody finishes",
         lambda d: win(d)["steps"].remove(step_named(win(d), finish)), "must finish the installers"),
        ("installers finished in a signed run alone",
         lambda d: step_named(win(d), finish).update({"if": SIGNED + " && env.SIGN_READY == '1'"}), "must run in a dry run too"),
        ("a finishing step that may fail",
         lambda d: step_named(win(d), finish).update({"continue-on-error": True}), "must be able to fail the run"),
        ("installers that stay unsigned in a signed run",
         lambda d: step_edited(win(d), finish, " -Sign:($env:SIGN_READY -eq '1')", ""), "signs exactly when the run is ready to"),
        ("a check that reads the installers before they are finished",
         lambda d: step_moved(win(d), "No Go in the Windows assets", finish), "step 'No Go in the Windows assets': reads the installers before they are finished"),
        ("installers uploaded before they are finished",
         lambda d: step_moved(win(d), "Upload artifact", finish), "step 'Upload artifact': reads the installers before they are finished"),
        ("an installer signed again after the EXE took the MSI",
         lambda d: win(d)["steps"].append({"name": "Sign once more", "run": "./scripts/windows-sign.ps1 dist/Ghostlane-1.0.1-windows-amd64.msi"}),
         "step 'Sign once more': signs after the finishing step"),
        ("no look at what the installers hold",
         lambda d: win(d)["steps"].remove(step_named(win(d), tables)), "parts 1 and 2 of scripts/windows-installer/check.ps1 must run"),
        ("a look at what the installers hold in a signed run alone",
         lambda d: step_named(win(d), tables).update({"if": SIGNED}), "parts 1 and 2 of scripts/windows-installer/check.ps1 must run"),
        ("a signed run whose missing signatures nobody asks for",
         lambda d: step_edited(win(d), tables, " -Signed:($env:SIGN_READY -eq '1')", ""), "must ask for signatures exactly when the run signs"),
        ("no removal and no update on a machine",
         lambda d: j(d).pop("check-windows-installer"), "nobody installs, updates and removes"),
        ("the removal and the update in a signed run alone",
         lambda d: trial(d).update({"if": SIGNED}), "whenever Windows is built, a dry run included"),
        ("the removal and the update without the update",
         lambda d: trial(d)["strategy"]["matrix"].update({"part": [3, 5]}), "must run parts 3, 4 and 5"),
        ("the removal and the update without the planted faults of a removal",
         lambda d: trial(d)["strategy"]["matrix"].update({"part": [3, 4]}), "must run parts 3, 4 and 5"),
        ("the machine that installs in the signing environment",
         lambda d: trial(d).update({"environment": "windows-signing"}), "no environment, no secret"),
        ("a secret on the machine that installs",
         lambda d: trial(d)["env"].update({"K": "${{ %s && secrets.NEW || '' }}" % SIGNED}), "no environment, no secret"),
        ("another run's installers",
         lambda d: next(s for s in trial(d)["steps"] if "download-artifact" in str(s.get("uses")))["with"].update({"name": "other"}), "must take the installers this run built"),
        ("an unguarded secret in a new step of a build job",
         lambda d: j(d)["build-linux"]["steps"].append(dict(leak)), "secrets.NEW_SIGNING_KEY is read where a dry run reaches"),
        ("an unguarded secret in a new job",
         lambda d: j(d).update({"deploy": {"runs-on": "ubuntu-latest", "steps": [dict(leak)]}}), "job deploy, step 'A new step': secrets.NEW_SIGNING_KEY"),
        ("an unguarded secret in a job's env",
         lambda d: j(d)["build-android"]["env"].update({"NEW": "${{ secrets.NEW_STORE_KEY }}"}), "job build-android: secrets.NEW_STORE_KEY"),
        ("an unguarded secret in a step's with",
         lambda d: j(d)["build-linux"]["steps"].append({"uses": "some/action@v1", "with": {"token": "${{ secrets.NEW_TOKEN }}"}}), "secrets.NEW_TOKEN is read"),
        ("an unguarded secret inside a script",
         lambda d: j(d)["build-linux"]["steps"].append({"run": 'curl -H "Authorization: ${{ secrets.NEW_TOKEN }}" https://example.invalid'}), "secrets.NEW_TOKEN is read"),
        ("an unguarded secret in a step's if",
         lambda d: j(d)["build-linux"]["steps"].append({"if": "secrets.NEW_TOKEN != ''", "run": "true"}), "secrets.NEW_TOKEN is read"),
        ("a secret in the workflow's own env",
         lambda d: d["env"].update({"NEW": "${{ secrets.NEW_TOKEN }}"}), "the workflow's own env: secrets.NEW_TOKEN is read outside any job"),
        ("a guard with a way round it",
         lambda d: j(d)["build-linux"]["steps"].append(dict(leak, **{"if": SIGNED + " || always()"})), "secrets.NEW_SIGNING_KEY is read where a dry run reaches"),
        ("a guard inside a bracket",
         lambda d: j(d)["build-linux"]["steps"].append(dict(leak, **{"if": "always() && (" + SIGNED + " || failure())"})), "secrets.NEW_SIGNING_KEY is read where a dry run reaches"),
        ("a guard compared with true and not with 'true'",
         lambda d: j(d)["build-linux"]["steps"].append(dict(leak, **{"if": "needs.plan.outputs.signed == true"})), "compare needs.plan.outputs.signed with 'true'"),
        ("a guard that is the bare output",
         lambda d: j(d)["build-linux"]["steps"].append(dict(leak, **{"if": "needs.plan.outputs.signed"})), "compare needs.plan.outputs.signed with 'true'"),
        ("a guarded value that falls back to the secret",
         lambda d: j(d)["build-linux"]["steps"].append({"run": "true", "env": {"K": "${{ %s && secrets.NEW || secrets.NEW }}" % SIGNED}}), "secrets.NEW is read where a dry run reaches"),
        ("the whole secrets context",
         lambda d: j(d)["build-linux"]["steps"].append({"run": "true", "env": {"ALL": "${{ toJSON(secrets) }}"}}), "reads the secrets context whole"),
        ("a secret by index",
         lambda d: j(d)["build-linux"]["steps"].append({"run": "true", "env": {"K": "${{ secrets['NEW'] }}"}}), "reads the secrets context whole"),
        ("a secret spelled in another case",
         lambda d: j(d)["build-linux"]["steps"].append({"run": "true", "env": {"K": "${{ SECRETS.NEW }}"}}), "secrets.NEW is read where a dry run reaches"),
        ("a secret behind a brace in a quoted text",
         lambda d: j(d)["build-linux"]["steps"].append({"run": "true", "env": {"K": "${{ format('}}{0}', secrets.NEW) }}"}}), "secrets.NEW is read where a dry run reaches"),
        ("a guarded value in another case, which is not the guard",
         lambda d: j(d)["build-linux"]["steps"].append({"run": "true", "env": {"K": "${{ %s && Secrets.NEW || '' }}" % SIGNED}}), "secrets.NEW is read where a dry run reaches"),
        ("secrets: inherit",
         lambda d: j(d)["gate"].update({"secrets": "inherit"}), "hands every secret to another workflow"),
        ("a room handed to another job",
         lambda d: j(d)["build-linux"].update({"env": {"ROOM": "${{ secrets.GATE_VKCALLS_ROOMS }}"}}), "job build-linux: secrets.GATE_VKCALLS_ROOMS"),
        ("a job with write permissions and no guard",
         lambda d: j(d).update({"tag": {"runs-on": "ubuntu-latest", "needs": ["plan"], "permissions": {"contents": "write"}, "steps": [{"run": "true"}]}}),
         "job tag: has more than read permissions"),
        ("a publish job without the guard",
         lambda d: j(d)["publish-nightly"].update({"if": "needs.plan.outputs.publish == 'true'"}), "job publish-nightly: has more than read permissions"),
        ("a release that does not ask for the iPhone's build",
         lambda d: j(d)["publish-nightly"].update({"if": j(d)["publish-nightly"]["if"].replace("&& needs.build-ios.result == 'success'", "")}),
         "ask for needs.build-ios.result == 'success'"),
        ("a release that does not ask how the Windows installers behaved",
         lambda d: j(d)["publish-nightly"].update({"if": j(d)["publish-nightly"]["if"].replace("&& needs.check-windows-installer.result == 'success'", "")}),
         "ask for needs.check-windows-installer.result == 'success'"),
        ("a release that only looks for failed and cancelled builds",
         lambda d: j(d)["publish-nightly"].update({"if": SIGNED + " && !contains(needs.*.result, 'failure') && !contains(needs.*.result, 'cancelled')"}),
         "ask for needs.build-macos.result == 'success'"),
        ("a new build publishing does not wait for",
         lambda d: j(d).update({"build-new": dict(j(d)["build-linux"])}), "must need build-new"),
        ("a guarded job that does not need plan",
         lambda d: j(d).update({"tag": {"runs-on": "ubuntu-latest", "if": SIGNED, "permissions": {"contents": "write"}, "steps": [{"run": "true"}]}}),
         "job tag: names plan's outputs without needing plan"),
        ("a login by GitHub's token in a build that enters no environment",
         lambda d: j(d)["build-linux"].update({"permissions": {"contents": "read", "id-token": "write"}}),
         "job build-linux: has more than read permissions"),
        ("a dry run that enters the signing environment",
         lambda d: j(d)["build-windows"].update({"environment": "windows-signing"}), "job build-windows: has more than read permissions"),
        ("a signing build that may write to the repository",
         lambda d: j(d)["build-windows"]["permissions"].update({"contents": "write"}), "job build-windows: has more than read permissions"),
        ("wider permissions for the whole workflow",
         lambda d: d.update({"permissions": {"contents": "write"}}), "the workflow's own permissions"),
        ("a gate that is not told the run is dry",
         lambda d: j(d)["gate"]["with"].pop("dry"), "must call the gate dry"),
        ("a gate told dry the wrong way round",
         lambda d: j(d)["gate"]["with"].update({"dry": "${{ needs.plan.outputs.signed == 'true' }}"}), "must call the gate dry"),
        ("a Play upload on the input's track",
         lambda d: next(s for s in j(d)["build-android"]["steps"] if s.get("id") == "play_upload").update(
             {"if": SIGNED + " && env.PLAY_UPLOAD_ENABLED == 'true' && inputs.play_track != 'none'"}),
         "the Play track is the guard's"),
        ("a Play upload without the guard",
         lambda d: next(s for s in j(d)["build-android"]["steps"] if s.get("id") == "play_upload").update(
             {"if": "env.PLAY_UPLOAD_ENABLED == 'true' && needs.plan.outputs.play_track != 'none'"}),
         "the upload to Google Play must ask"),
        ("a second trigger",
         lambda d: d[True if True in d else "on"].update({"push": {"branches": ["main"]}}), "must start by workflow_dispatch alone"),
        ("dry_run that defaults to true",
         lambda d: d[True if True in d else "on"]["workflow_dispatch"]["inputs"]["dry_run"].update({"default": True}), "the input dry_run"),
        ("a guard step that may fail quietly",
         lambda d: next(s for s in j(d)["plan"]["steps"] if s.get("id") == "guard").update({"continue-on-error": True}), "the guard step must run always"),
        ("a pin step that may fail quietly",
         lambda d: next(s for s in j(d)["plan"]["steps"] if "release-guard.sh pin" in str(s.get("run"))).update({"continue-on-error": True}),
         "the pin step must run always"),
        ("a phone step that may fail quietly",
         lambda d: next(s for s in j(d)["plan"]["steps"] if "release-guard.sh phone" in str(s.get("run"))).update({"continue-on-error": True}),
         "the phone step must run always"),
        ("a signed output from another step",
         lambda d: j(d)["plan"]["outputs"].update({"signed": "${{ steps.p.outputs.signed }}"}), "plan's output signed"),
        ("a build job that only a signed run reaches",
         lambda d: j(d)["build-linux"].update({"if": SIGNED + " && needs.plan.outputs.linux == 'true'"}), "is not reached in a dry run"),
        ("a build of another commit",
         lambda d: j(d)["build-linux"]["steps"][0]["with"].update({"ref": "main"}), "checks out another commit"),
    )
    # A leg needs no secret: the salutejazz leg makes its own rooms, and the
    # jitsi leg starts its own server. So a job is a leg by what it runs, and
    # these hold no secret at all.
    def leg(entry="run", **more):
        return dict({"runs-on": "ubuntu-latest", "needs": "resolve", "env": {"GATE_PROVIDER": "salutejazz"},
                     "steps": [{"run": 'olcbox/scripts/gate-run.sh %s cli "$RUNNER_TEMP/cli"' % entry}]}, **more)

    def strip_suite(d):
        """Today's legs with every secret taken out of them and their `if` cut."""
        suite = j(d)["suite"]
        suite.pop("if")
        for step in suite["steps"]:
            env = step.get("env") or {}
            for key in [k for k, v in env.items() if any(True for _ in secret_reads((), str(v)))]:
                del env[key]

    all_three = " && ".join(LEG_GUARDS)
    gate_plants = (
        ("a leg that needs no secret",
         lambda d: j(d).update({"jazz": leg()}), "job jazz: can join a room (gate-run.sh run)"),
        ("a leg that needs no secret and asks resolve alone, as the unit tests do",
         lambda d: j(d).update({"jazz": leg(**{"if": LEG_GUARDS[0]})}), "job jazz: can join a room (gate-run.sh run)"),
        ("a leg that needs no secret and does not need resolve",
         lambda d: j(d).update({"jazz": dict(leg(**{"if": all_three}), needs=[])}), "job jazz: can join a room (gate-run.sh run)"),
        ("a leg whose entry is a variable",
         lambda d: j(d).update({"jazz": leg('"$ENTRY"')}), 'job jazz: can join a room (gate-run.sh "$ENTRY")'),
        ("the suite run from the unit tests' job",
         lambda d: j(d)["unit"]["steps"].append({"run": 'olcbox/scripts/gate-run.sh run mobile "$RUNNER_TEMP/mobile"'}),
         "job unit: can join a room (gate-run.sh run)"),
        ("today's legs with every secret taken out and their if cut",
         strip_suite, "job suite: can join a room (gate-run.sh run)"),
        ("a push trigger without the exclusions",
         lambda d: d[True if True in d else "on"]["push"].update({"branches": ["**"]}), "a push starts the gate on every branch but those under rust/"),
        ("a push trigger without Dependabot's exclusion",
         lambda d: d[True if True in d else "on"]["push"].update({"branches": ["**", "!rust/**"]}), "a push starts the gate on every branch but those under rust/"),
        ("the exclusion before the match",
         lambda d: d[True if True in d else "on"]["push"].update({"branches": ["!rust/**", "**"]}), "a push starts the gate on every branch but those under rust/"),
        ("legs that do not ask the caller",
         lambda d: j(d)["suite"].update({"if": " && ".join(g for g in LEG_GUARDS if g != "!inputs.dry")}), "job suite: holds a secret"),
        ("legs that do not ask the ref",
         lambda d: j(d)["suite"].update({"if": " && ".join(LEG_GUARDS[:2])}), "job suite: holds a secret"),
        ("legs that run when resolve skipped or anything else holds",
         lambda d: j(d)["suite"].update({"if": " && ".join(LEG_GUARDS) + " || always()"}), "job suite: holds a secret"),
        ("a new job that holds a room",
         lambda d: j(d).update({"probe": {"runs-on": "ubuntu-latest", "steps": [{"run": "true", "env": {"R": "${{ secrets.GATE_VKCALLS_ROOMS }}"}}]}}),
         "job probe: holds a secret"),
        ("a dry input that defaults to true",
         lambda d: d[True if True in d else "on"]["workflow_call"]["inputs"]["dry"].update({"default": True}), "a caller's input dry"),
        ("a resolve that is not told",
         lambda d: next(s for s in j(d)["resolve"]["steps"] if s.get("id") == "r")["env"].pop("GATE_CALL_DRY"), "must hand the caller's dry"),
        ("a skipped report with the caller's reason only",
         lambda d: next(s for s in j(d)["verdict"]["steps"] if s.get("id") == "skipped")["env"].update({"REASON": "${{ inputs.skip_reason }}"}),
         "must take a dry run's fixed reason"),
    )
    build = lambda d, n: d["jobs"][n]  # noqa: E731
    supply = lambda d: check_supply({RELEASE: d})  # noqa: E731
    add = lambda d, n, step: build(d, n)["steps"].append(step)  # noqa: E731
    a40 = "@" + "a" * 40
    supply_plants = (
        ("a restored cache", lambda d: add(d, "build-linux", {"uses": "actions/cache/restore" + a40}), "restores or saves a cache"),
        ("a kept cache", lambda d: add(d, "build-android", {"uses": "actions/cache" + a40}), "restores or saves a cache"),
        ("Gradle's cache left on", lambda d: next(s for s in build(d, "build-android")["steps"] if "setup-gradle" in str(s.get("uses"))).pop("with"),
         "keeps a cache unless told not to"),
        ("Go's cache left on", lambda d: add(d, "build-linux", {"uses": "actions/setup-go" + a40}), "keeps a cache unless told not to"),
        ("a cache switched on", lambda d: add(d, "build-linux", {"uses": "actions/setup-node" + a40, "with": {"cache": "npm"}}), "is told to use a cache"),
        ("an action by its tag", lambda d: add(d, "build-linux", {"uses": "some/action@v1"}), "is not pinned by a full commit id"),
    )
    leak_plants = (
        ("a build that does not need its check", lambda d: build(d, "build-android")["needs"].remove("android-leaks"), "must need android-leaks"),
        ("a build that runs whatever its check said",
         lambda d: build(d, "build-linux").update({"if": "!cancelled() && needs.plan.outputs.linux == 'true' && needs.gate.result == 'success' && needs.release_version.result == 'success'"}),
         "linux-leaks failure: build-linux is success"),
        ("a build that takes a check skipped for no reason",
         lambda d: build(d, "build-windows").update({"if": build(d, "build-windows")["if"].replace("inputs.gate == 'skip' && ", "")}),
         "windows-leaks skipped: build-windows is success"),
        ("a check that runs when its platform is not built", lambda d: build(d, "mac-leaks").pop("if"), "runs though its platform is not built"),
        ("a build that a skipped check takes with it", lambda d: build(d, "build-android").update({"if": "needs.plan.outputs.android == 'true'"}),
         "gate: skip must still run build-android"),
        ("a docker image that a skipped check takes with it",
         lambda d: build(d, "publish-cli-docker").update({"if": SIGNED + " && needs.publish-nightly.result == 'success' && needs.build-cli.result == 'success'"}),
         "gate: skip must still run publish-cli-docker"),
        ("a check that is handed a secret", lambda d: build(d, "linux-leaks").update({"secrets": "inherit"}), "with no secret and no input"),
        ("a skip nobody is told of", lambda d: build(d, "plan")["steps"].remove(next(s for s in build(d, "plan")["steps"] if "inputs.gate == 'skip'" in str(s.get("if")))),
         "must write on the run's summary"),
    )
    preflight_plants = (
        ("a signed build that does not ask for its key",
         lambda d: next(s for s in build(d, "build-android")["steps"] if PREFLIGHT in str(s.get("run")))["env"].pop("HAS_ANDROID_RELEASE_KEY_ALIAS"),
         "leaves out ANDROID_RELEASE_KEY_ALIAS"),
        ("a signed build that asks for nothing",
         lambda d: build(d, "build-macos")["steps"].remove(next(s for s in build(d, "build-macos")["steps"] if PREFLIGHT in str(s.get("run")))),
         "one step must run scripts/release-secrets.sh"),
    )
    credential_plants = (
        ("a store account for a whole job", lambda d: build(d, "build-android")["env"].update({"P": "${{ %s && secrets.PLAY_SERVICE_ACCOUNT_JSON || '' }}" % SIGNED}),
         "is in the environment of every step"),
        ("a package by name alone", lambda d: add(d, "build-linux", {"name": "p", "run": "pip install requests"}), "takes a requirements file with hashes"),
        ("packages after a secret", lambda d: add(d, "build-android", {"name": "p", "run": "pip install --require-hashes --only-binary=:all: -r scripts/requirements-play.txt"}),
         "installs packages after a secret"),
    )
    asset_plants = (
        ("symbols among the assets", lambda d: next(s for s in build(d, "build-android")["steps"] if (s.get("with") or {}).get("name") == "Ghostlane-android-apks")["with"].update({"path": "olcbox/dist/symbols/**"}),
         "the native symbols are in an artifact"),
    )
    bad = planted(release, supply, supply_plants) + planted(release, check_leaks, leak_plants)
    bad += planted(release, check_preflight, preflight_plants) + planted(release, check_assets, asset_plants)
    bad += planted(release, lambda d: check_credentials(RELEASE, d), credential_plants)
    bad += planted(release, check_release, release_plants) + planted(gate, check_gate, gate_plants)

    # And the other way round: a leg without a secret that asks for all three
    # is let through, so the check refuses the missing guard and not the leg.
    mutant = copy.deepcopy(gate)
    j(mutant)["jazz"] = leg(**{"if": all_three})
    for line in check_gate(mutant):
        if "job jazz" in line:
            bad.append("self-test: a leg that asks for all three was refused: %s" % line)

    # The two scripts too: with the rule cut out of a copy, the check must go red.
    cuts = (
        ("gate-resolve.sh", "refs/heads/rust/*) dry=true ;;", "refs/heads/rust/*) ;;", check_resolve, "walks no leg"),
        ("release-guard.sh", '[ "${ref}" = refs/heads/main ]', '[ -n "${ref}" ]', check_decide, "off main is dry"),
        ("release-guard.sh", '[ "${tried}" = "${now}" ]', '[ -n "${now}" ]', check_phone, "refuses a run that signs"),
    )
    twin_plants = (
        ("a twin named like the macOS asset the updater looks for",
         dict(STABLE_NAMES, **{"Ghostlane-{v}-macos-arm64.dmg": "Ghostlane-macos-arm64.dmg"}), "would take"),
        ("a twin for the Android bundle",
         dict(STABLE_NAMES, **{"Ghostlane-{v}-android-play.aab": "Ghostlane-play.aab"}), "expected exactly one"),
    )
    for what, names, expect in twin_plants:
        if not any(expect in line for line in check_stable_names(release, names)):
            bad.append("self-test: planted %s and the check did not say '%s'" % (what, expect))
    for name, old, new, check, expect in cuts:
        with tempfile.TemporaryDirectory() as tmp:
            box = os.path.join(tmp, "scripts")
            shutil.copytree(scripts, box, ignore=shutil.ignore_patterns("patches", "play", "*.png", "macos-helper-check", "android-hev-restart"))
            path = os.path.join(box, name)
            with open(path) as f:
                text = f.read()
            if old not in text:
                bad.append("self-test: %s no longer holds the line '%s'; plant the cut where the rule now is" % (name, old))
                continue
            with open(path, "w") as f:
                f.write(text.replace(old, new))
            if not any(expect in line for line in check(box)):
                bad.append("self-test: cut the rule out of %s and the check did not say '%s'" % (name, expect))
    return bad


# The names a panel's button points at: releases/latest/download/<name>. Public
# URLs that never change again, so they are listed here and nowhere else. The
# key is the versioned asset with the version as {v}; the value is its twin.
# None of them holds the words the in-app updater matches on (see below).
STABLE_NAMES = {
    "Ghostlane-{v}-macos-arm64.dmg": "Ghostlane-mac-arm64.dmg",
    "Ghostlane-{v}-macos-amd64.dmg": "Ghostlane-mac-x64.dmg",
    "Ghostlane-{v}-windows-amd64.exe": "Ghostlane-win-x64.exe",
    "Ghostlane-{v}-windows-amd64.msi": "Ghostlane-win-x64.msi",
    "Ghostlane-{v}-linux-amd64.AppImage": "Ghostlane-linux-x64.AppImage",
    "Ghostlane-{v}-android-release.apk": "Ghostlane-universal.apk",
}
# Everything else a release carries, which must get no twin.
NO_TWIN = ("Ghostlane-{v}-android-play.aab", "Ghostlane-{v}-android-armeabi-v7a-release.apk",
           "Ghostlane-{v}-windows-amd64-portable.zip", "Ghostlane-{v}-ios-unsigned.ipa",
           "ghostlane-cli-{v}-linux-arm7.tar.gz", "ghostlane_{v}_aarch64.ipk", "SHA256SUMS.txt")
STABLE_STEP = "Stable names for the installers"
STABLE_SCRIPT = "scripts/release-stable-names.sh"
UPDATER = "sharedUI/src/commonMain/kotlin/org/olcbox/app/update/AppUpdateService.kt"


def updater_would_pick(name, platform_os, arch):
    """A port of AppUpdateService.selectAsset's candidate test: all the tokens in the lowercased name."""
    n = name.lower()
    if platform_os == "android":
        return "android" in n
    tokens = {"windows": ("windows", "amd64"), "macos": ("macos", arch), "linux": ("linux", arch)}[platform_os]
    return all(t in n for t in tokens)


def check_stable_names(doc, names, version="1.0.509"):
    bad = []
    label = "release.yml publish-nightly"
    steps = steps_of(doc["jobs"]["publish-nightly"])
    order = [s.get("name") for s in steps]
    if STABLE_STEP not in order:
        return ["%s: has no step '%s' (the twins of the installers without the version)" % (label, STABLE_STEP)]
    at = order.index(STABLE_STEP)
    run_text = steps[at].get("run", "")
    if STABLE_SCRIPT not in run_text:
        bad.append("%s: step '%s' does not run %s" % (label, STABLE_STEP, STABLE_SCRIPT))
    # Before whatever sums, attests, notes or uploads what is in dist/.
    for later in ("Generate checksums and release notes", "Attest release assets",
                  "Publish permanent versioned release", "Publish public GitHub Release assets"):
        if later not in order:
            bad.append("%s: the step '%s' this check orders against is gone" % (label, later))
        elif order.index(later) < at:
            bad.append("%s: '%s' runs before '%s', so the twins would be left out of it" % (label, later, STABLE_STEP))
    # Comments are not in the parsed YAML: read the lines above the step.
    with open(os.path.join(ROOT, RELEASE), encoding="utf-8") as f:
        raw = f.read()
    above = raw.split("- name: " + STABLE_STEP, 1)[0].rsplit("\n\n", 1)[-1]
    if "/releases/latest" not in above or "prerelease" not in above:
        bad.append("%s: step '%s' must say in a comment that /releases/latest ignores prereleases" % (label, STABLE_STEP))

    script = os.path.join(SCRIPTS, "release-stable-names.sh")
    if not os.path.exists(script):
        return bad + ["%s is missing" % STABLE_SCRIPT]
    twins = [t.format(v=version) for t in names.values()]
    with tempfile.TemporaryDirectory() as tmp:
        dist = os.path.join(tmp, "dist")
        made = {}
        # actions/download-artifact puts each artifact in a directory of its own.
        for i, name in enumerate(list(names) + list(NO_TWIN)):
            d = os.path.join(dist, "Ghostlane-art%d" % i)
            os.makedirs(d)
            real = name.format(v=version)
            with open(os.path.join(d, real), "wb") as f:
                f.write(("bytes of %s\n" % real).encode())
            made[real] = os.path.join(d, real)
        r = subprocess.run(["bash", script, dist, version], capture_output=True, text=True)
        if r.returncode != 0:
            return bad + ["%s failed on a full dist: %s" % (STABLE_SCRIPT, (r.stderr or r.stdout).strip()[-200:])]
        found = {}
        for dp, _, fs in os.walk(dist):
            for fn in fs:
                found.setdefault(fn, []).append(os.path.join(dp, fn))
        for real, twin in zip(names, twins):
            real = real.format(v=version)
            if len(found.get(twin, [])) != 1:
                bad.append("%s: expected exactly one %s in dist, found %d" % (STABLE_SCRIPT, twin, len(found.get(twin, []))))
                continue
            if real not in found:
                bad.append("%s: removed the versioned %s (copies, not renames)" % (STABLE_SCRIPT, real))
                continue
            with open(found[twin][0], "rb") as a, open(made[real], "rb") as b:
                if a.read() != b.read():
                    bad.append("%s: %s is not the bytes of %s, so its sum would differ" % (STABLE_SCRIPT, twin, real))
        expected = {n.format(v=version) for n in list(names) + list(NO_TWIN)} | set(twins)
        extra = sorted(set(found) - expected)
        if extra:
            bad.append("%s: made files beyond the list: %s" % (STABLE_SCRIPT, ", ".join(extra)))
        # The sums are taken by basename over find dist: no two files may share one.
        dup = sorted(n for n, p in found.items() if len(p) > 1)
        if dup:
            bad.append("%s: a name twice in dist: %s" % (STABLE_SCRIPT, ", ".join(dup)))
        # A missing original must stop the release, not leave a link that 404s.
        gone = os.path.join(tmp, "dist2")
        shutil.copytree(dist, gone)
        victim = next(iter(names)).format(v=version)
        for dp, _, fs in os.walk(gone):
            for fn in fs:
                if fn == victim or fn in twins:
                    os.remove(os.path.join(dp, fn))
        if subprocess.run(["bash", script, gone, version], capture_output=True, text=True).returncode == 0:
            bad.append("%s: succeeded with %s missing" % (STABLE_SCRIPT, victim))

    # The in-app updater picks an asset whose lowercased name holds all of its
    # platform's tokens. A twin must hold none of those sets, for every platform
    # an installer could be asked for, or a versionless file could be offered
    # (and on the nightly channel read as a version of its own).
    with open(os.path.join(ROOT, UPDATER), encoding="utf-8") as f:
        text = f.read()
    for must in ('"windows" -> listOf("windows", "amd64")', '"macos" -> listOf("macos", arch)',
                 '"linux" -> listOf("linux", arch)', '"android" -> listOf("android")',
                 "tokens.all { it in name }", '"android" in name && knownAndroidArchTokens.none { it in name }'):
        if must not in text:
            bad.append("%s: the updater's matching changed (%s gone); re-read this check against it" % (UPDATER, must))
    platforms = (("windows", "amd64"), ("macos", "arm64"), ("macos", "amd64"), ("linux", "amd64"),
                 ("linux", "arm64"), ("android", "arm64"), ("android", "amd64"), ("android", "armeabi-v7a"))
    for twin in twins:
        for p_os, arch in platforms:
            if updater_would_pick(twin, p_os, arch):
                bad.append("the updater of %s %s would take %s, a file with no version" % (p_os, arch, twin))
    # The port is not vacuous: each versioned installer is taken by some platform.
    for real in names:
        real = real.format(v=version)
        if not any(updater_would_pick(real, o, a) for o, a in platforms):
            bad.append("the port of the updater's match takes no platform for %s: it has drifted" % real)
    return bad


def load(rel, bad):
    path = os.path.join(ROOT, rel)
    try:
        with open(path, encoding="utf-8") as f:
            doc = yaml.safe_load(f)
    except OSError:
        bad.append("%s is missing" % rel)
        return None
    except yaml.YAMLError as e:
        bad.append("%s is not YAML: %s" % (rel, e))
        return None
    if not isinstance(doc, dict):
        bad.append("%s is not a workflow" % rel)
        return None
    return doc


bad = []
release = load(RELEASE, bad)
gate = load(GATE, bad)
dry_workflow = load(DRY_WORKFLOW, bad)
if release is not None:
    bad += check_release(release)
if gate is not None:
    bad += check_gate(gate)
if dry_workflow is not None:
    bad += check_dry_workflow(dry_workflow)
if release is not None:
    bad += check_stable_names(release, STABLE_NAMES)
    bad += check_supply(released_files(lambda rel: load(rel, bad)))
    bad += check_leaks(release)
    bad += check_preflight(release)
    bad += check_assets(release)
bad += check_preflight_script(SCRIPTS)
bad += check_requirements()
for rel in CREDENTIALS:
    doc = load(rel, bad)
    if doc is not None:
        bad += check_credentials(rel, doc)
bad += check_decide(SCRIPTS)
bad += check_pin(SCRIPTS)
bad += check_notes(SCRIPTS)
bad += check_phone(SCRIPTS)
bad += check_resolve(SCRIPTS)
bad += check_report(SCRIPTS)
if not bad:
    bad += selftest(release, gate, SCRIPTS)
bad = list(dict.fromkeys(bad))
for line in bad:
    print("FAIL " + line)
if bad:
    print("%d failure(s)" % len(bad))
    sys.exit(1)
print("ok   a dry run reads no signing, store or publish secret, has no write permission, uploads to no Play track and calls the gate dry")
print("ok   the gate walks no leg in a dry run or on a branch under rust/, and a push there starts none")
print("ok   off main a run is dry unless signed_head is its commit; a run that signs refuses a core pin off `ghostlane`")
print("ok   the Windows installers are finished before anything reads them, their programs are signed before they are packed, and both are checked in a dry run too")
print("ok   a release restores no cache, pins every action, and builds a platform only past its leak check")
print("ok   a signed run names the secret it lacks; no secret is a whole job's, and Python's packages are pinned by hash")
print("ok   every planted violation was found")
PY
