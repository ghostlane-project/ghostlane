"""Offline checks for the release gate's scripts: the decisions, not the network.

    python3 scripts/test_gate_scripts.py

GitHub is a local HTTP server (GITHUB_API_URL points at it), `go` is a stub on
PATH that records what it was asked and answers like the engine's suite, and
cores-pins.sh is replaced by a fake pin, so none of this depends on the real
pin or on anything outside the machine. Every secret here is made up.
"""

import hashlib
import http.server
import io
import importlib.util
import json
import os
import re
import shutil
import subprocess
import tempfile
import threading
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parent


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, HERE / file)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


scrub = load("gate_scrub", "gate-scrub.py")
merge = load("gate_merge_reports", "gate-merge-reports.py")

# Made-up values in the shapes the real ones take.
TELEMOST_URL = "https://telemost.example.invalid/j/10000000000001?from=fake&x=1"
TELEMOST_ID = "10000000000001"
TELEMOST_SPARE = "20000000000002"
WB_ROOM = "fakewbroom0001"
WB_SPARE = "fakewbroom0002"
WB_TOKEN = "fake.wb-token.0123456789abcdefghij"
JITSI_HOST = "jitsi.example.invalid"
VK_ROOM = "https://vk.example.invalid/call/join/FakeVkRoom0001"
VK_ID = "FakeVkRoom0001"
VK_SPARE = "https://vk.example.invalid/call/join/FakeVkRoom0002"
MTS_ROOM = "https://mts.example.invalid/j/100200300/400500600700"
MTS_OWNER = "100200300"
MTS_EVENT = "400500600700"
MTS_SPARE = "https://mts.example.invalid/j/100200301/400500600701"
DION_ROOM = "https://dion.vc/event/abc-def-ghi"
DION_SLUG = "abc-def-ghi"
DION_SPARE = "https://dion.vc/event/zzz-yyy-xxx"
KTALK_ROOM = "https://acme.ktalk.ru/abcdefghijkl"
KTALK_SPARE = "https://acme.ktalk.ru/mnopqrstuvwx"
KTALK_HOST = "acme.ktalk.ru"
KTALK_LABEL = "acme"
KTALK_ID = "abcdefghijkl"
KTALK_CONFERENCE = KTALK_ID + "_" + "0123456789abcdef" * 4
KTALK_TOKEN = "tok-0123456789abcdef"
VKTEAMS_ROOM = "https://calls.myteam.mail.ru/join/FakeVkTeamsHash0001"
VKTEAMS_HASH = "FakeVkTeamsHash0001"
VKTEAMS_SPARE = "https://calls.myteam.mail.ru/join/FakeVkTeamsHash0002"
B24_ROOM = "https://acme-fake.bitrix24.ru/video/AbCd1234"
B24_HOST = "acme-fake.bitrix24.ru"
B24_LABEL = "acme-fake"
B24_ALIAS = "AbCd1234"
B24_SPARE = "https://acme-fake.bitrix24.ru/video/WxYz5678"
# A Cookie header's value: a long value, one percent-encoded, one that a log would
# encode, and two too short to be a secret.
B24_UIDH = "madeuidhvalue0001"
B24_LOGIN = "made%40example.com"
B24_NOTE = "mk+ab/cd=ef"
B24_SESSION = (f"BITRIX_SM_UIDH={B24_UIDH}; BITRIX_SM_UIDL={B24_LOGIN}; BITRIX_SM_NOTE={B24_NOTE}; "
               "BITRIX_SM_SOUND=Y; lang=ru")
B24_GUESTS = "FakeGuestHash0001,FakeGuestHash0002"
B24_SECRETS = {"GATE_BITRIX24_ROOMS": f"{B24_ROOM},{B24_SPARE}", "GATE_BITRIX24_SESSION": B24_SESSION,
               "GATE_BITRIX24_GUESTS": B24_GUESTS}
SESSION_KEY = "ab" * 32
JITSI_ROOM = "gate-0123456789ab"
FAKE_JWT = "eyJhbGciOiJub25lIn0.eyJmYWtlIjoidGVzdCJ9.ZmFrZS1zaWduYXR1cmU"

# The fake engine pin cores-pins.sh carries in these tests.
PIN_TIME = "20260102030405"
PIN_REV = "0123456789ab"
PIN_VERSION = f"v0.0.0-{PIN_TIME}-{PIN_REV}"
PIN_SHA = "0123456789abcdef0123456789abcdef01234567"
PIN_DATE = "2026-01-02T03:04:05Z"
ENGINE = "/repos/ghostlane-project/olcrtc"

# gate-resolve.sh's two lists: every provider a leg can be named for, and the
# legs of a run that names none.
PROVIDERS = ["jitsi", "telemost", "wbstream", "salutejazz", "vkcalls", "mtslink"]
DEFAULT_PROVIDERS = ["jitsi", "mtslink"]

# Where a leg runs: GitHub's runner, or the project's own (scripts/gate-runner/).
HOSTED = "ubuntu-latest"
OWN = ["self-hosted", "gl-gate"]
# The refs the project's own runner takes a leg from; its list names a workflow
# for each (scripts/gate-runner/allowed-workflows).
OWN_RUNNER_REFS = ["refs/heads/main", "refs/heads/rust/all"]


def pin_routes(date=PIN_DATE, sha=PIN_SHA, gate=True):
    routes = {
        f"{ENGINE}/commits/{PIN_REV}": (200, {"sha": sha, "commit": {"committer": {"date": date}}}),
        f"{ENGINE}/compare/{sha}...proofkit": (200, {"status": "ahead", "ahead_by": 2}),
    }
    if gate:
        for path in ("internal/gate", "cmd/gate-report"):
            routes[f"{ENGINE}/contents/{path}?ref={sha}"] = (200, [])
    return routes


class FakeGitHub:
    """api.github.com on 127.0.0.1: exact path (query included) -> (status, body)."""

    def __init__(self, routes):
        self.routes = routes
        self.seen = []
        fake = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):  # noqa: N802 - http.server's name
                fake.seen.append((self.path, self.headers.get("Authorization")))
                status, body = fake.routes.get(self.path, (404, {"message": "Not Found"}))
                data = body if isinstance(body, bytes) else json.dumps(body).encode()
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
        return f"http://127.0.0.1:{self.server.server_address[1]}"


STUB_GO = r'''#!/usr/bin/env python3
import json, os, sys
args = sys.argv[1:]
seen = {k: v for k, v in os.environ.items() if k.startswith(("OLCRTC_GATE_", "GATE_"))}
with open(os.environ["STUB_GO_LOG"], "a") as log:
    log.write(json.dumps({"argv": args, "env": seen, "cwd": os.getcwd()}) + "\n")
if "-olcrtc.gate-dry" in args:
    print("=== RUN   TestGate")
    for line in os.environ.get("STUB_GO_PLAN", "").split(";"):
        print(line)
    print("--- PASS: TestGate (0.00s)")
    sys.exit(0)
gate_dir = next((a.split("=", 1)[1] for a in args if a.startswith("-olcrtc.gate-dir=")), None)
if gate_dir and os.environ.get("STUB_GO_LIVE_REPORT"):
    provider = next(a.split("=", 1)[1] for a in args if a.startswith("-olcrtc.gate-providers="))
    os.makedirs(os.path.join(gate_dir, "live-" + provider), exist_ok=True)
    # The relay cell's run has a report of its own, when the test gives one.
    relay = "-olcrtc.gate-rust-live-scenarios=S8R" in args and os.environ.get("STUB_GO_RELAY_REPORT")
    with open(os.path.join(gate_dir, "live-" + provider, "gate-report.json"), "w") as f:
        f.write(relay or os.environ["STUB_GO_LIVE_REPORT"])
    if relay == "none":
        os.remove(os.path.join(gate_dir, "live-" + provider, "gate-report.json"))
if gate_dir and os.environ.get("STUB_GO_REPORT"):
    with open(os.path.join(gate_dir, "gate-report.json"), "w") as f:
        f.write(os.environ["STUB_GO_REPORT"])
if os.environ.get("STUB_GO_STDERR"):
    print(os.environ["STUB_GO_STDERR"], file=sys.stderr)
sys.exit(int(os.environ.get("STUB_GO_EXIT", "0")))
'''


class Sandbox:
    """A copy of the scripts with a fake cores-pins.sh, a stub go and a clean env."""

    def __init__(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.scripts = self.root / "scripts"
        self.scripts.mkdir()
        for name in ("olcrtc-pin.sh", "gate-api.sh", "gate-resolve.sh", "gate-run.sh", "gate-mask.sh",
                     "gate-previous-report.sh", "gate-merge-reports.py", "gate-scrub.py"):
            shutil.copy2(HERE / name, self.scripts / name)
        (self.scripts / "cores-pins.sh").write_text(
            'GO_VERSION="${GO_VERSION:-1.99.9}"\n'
            f'OLCRTC_VERSION="${{OLCRTC_VERSION:-{PIN_VERSION}}}"\n'
        )
        self.bin = self.root / "bin"
        self.bin.mkdir()
        go = self.bin / "go"
        go.write_text(STUB_GO)
        go.chmod(0o755)
        self.go_log = self.root / "go.log"
        self.engine = self.root / "olcrtc"
        self.engine.mkdir()

    def env(self, api=None, **extra):
        env = {
            "PATH": f"{self.bin}:{os.environ.get('PATH', '/usr/bin:/bin')}",
            "HOME": str(self.root),
            "LANG": "C.UTF-8",
            "NO_PROXY": "*",
            "no_proxy": "*",
            "STUB_GO_LOG": str(self.go_log),
            "GATE_ENGINE_DIR": str(self.engine),
            "GITHUB_API_URL": api or "http://127.0.0.1:9",
        }
        env.update({k: v for k, v in extra.items() if v is not None})
        return env

    def run(self, script, *args, env):
        return subprocess.run(["bash", str(self.scripts / script), *args], env=env, capture_output=True,
                              text=True, timeout=120, cwd=self.root)

    def go_calls(self):
        if not self.go_log.exists():
            return []
        return [json.loads(line) for line in self.go_log.read_text().splitlines()]

    def close(self):
        self.tmp.cleanup()


def outputs(text):
    return dict(line.split("=", 1) for line in text.splitlines() if "=" in line)


class Pin(unittest.TestCase):
    def setUp(self):
        self.box = Sandbox()

    def tearDown(self):
        self.box.close()

    def test_the_pin_resolves_to_its_full_commit_whatever_the_env_says(self):
        with FakeGitHub(pin_routes()) as gh:
            r = self.box.run("olcrtc-pin.sh", env=self.box.env(gh.url, OLCRTC_VERSION="v9.9.9", GO_VERSION="0.1"))
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual(PIN_SHA, out["olcrtc_sha"])
        self.assertEqual(PIN_VERSION, out["olcrtc_version"])
        self.assertEqual(PIN_REV, out["olcrtc_rev"])
        self.assertEqual("1.99.9", out["go_version"])
        self.assertEqual("true", out["olcrtc_on_proofkit"])
        self.assertEqual("2", out["olcrtc_proofkit_ahead_by"])
        self.assertEqual("true", out["olcrtc_pinned"])

    def test_a_pseudo_version_whose_time_is_not_the_commits_is_refused(self):
        with FakeGitHub(pin_routes(date="2026-01-02T03:04:06Z")) as gh:
            r = self.box.run("olcrtc-pin.sh", env=self.box.env(gh.url))
        self.assertEqual(1, r.returncode)
        self.assertIn("does not describe this commit", r.stderr)
        self.assertEqual("", r.stdout)

    def test_a_revision_that_resolves_elsewhere_is_refused(self):
        other = "fedcba9876543210fedcba9876543210fedcba98"
        with FakeGitHub(pin_routes(sha=other)) as gh:
            r = self.box.run("olcrtc-pin.sh", env=self.box.env(gh.url))
        self.assertEqual(1, r.returncode)
        self.assertIn("which is not it", r.stderr)

    def test_an_unknown_revision_is_refused(self):
        with FakeGitHub({}) as gh:
            r = self.box.run("olcrtc-pin.sh", env=self.box.env(gh.url))
        self.assertEqual(1, r.returncode)
        self.assertIn("GitHub does not know", r.stderr)

    def test_a_failed_comparison_is_only_a_warning(self):
        routes = pin_routes()
        del routes[f"{ENGINE}/compare/{PIN_SHA}...proofkit"]
        with FakeGitHub(routes) as gh:
            r = self.box.run("olcrtc-pin.sh", env=self.box.env(gh.url))
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual("unknown", outputs(r.stdout)["olcrtc_on_proofkit"])

    def test_a_candidate_ref_is_encoded_and_is_not_the_pin(self):
        routes = {
            f"{ENGINE}/commits/fix%2Ffake-candidate": (200, {"sha": PIN_SHA, "commit": {"committer": {"date": PIN_DATE}}}),
            f"{ENGINE}/compare/{PIN_SHA}...proofkit": (200, {"status": "diverged", "ahead_by": 5}),
        }
        with FakeGitHub(routes) as gh:
            r = self.box.run("olcrtc-pin.sh", "--ref", "fix/fake-candidate", env=self.box.env(gh.url, GH_TOKEN="fake-token-for-tests"))
            seen = list(gh.seen)
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual("false", out["olcrtc_pinned"])
        self.assertEqual("fix/fake-candidate", out["olcrtc_version"])
        self.assertEqual("false", out["olcrtc_on_proofkit"])
        self.assertTrue(all(auth == "Bearer fake-token-for-tests" for _, auth in seen), seen)

    def test_a_ref_that_is_no_ref_is_refused_before_any_request(self):
        with FakeGitHub({}) as gh:
            r = self.box.run("olcrtc-pin.sh", "--ref", "../etc", env=self.box.env(gh.url))
            self.assertEqual([], gh.seen)
        self.assertEqual(1, r.returncode)


class Resolve(unittest.TestCase):
    def setUp(self):
        self.box = Sandbox()

    def tearDown(self):
        self.box.close()

    def resolve(self, routes, **env):
        with FakeGitHub(routes) as gh:
            return self.box.run("gate-resolve.sh", env=self.box.env(
                gh.url, GITHUB_REF_NAME="main", GITHUB_SHA="1234567" + "0" * 33, **env))

    def legs(self, out):
        return [leg["provider"] for leg in json.loads(out["legs"])["include"]]

    def test_a_scheduled_run_is_a_leg_per_default_provider_against_the_pin(self):
        r = self.resolve(pin_routes(), GATE_EVENT="schedule")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual("scheduled", out["mode"])
        self.assertEqual(PIN_SHA, out["engine_sha"])
        self.assertEqual({"include": [{"provider": "jitsi", "runner": HOSTED}, {"provider": "mtslink", "runner": HOSTED}]},
                         json.loads(out["legs"]))
        self.assertEqual("jitsi,mtslink", out["providers"])
        self.assertEqual("false", out["skip"])
        self.assertEqual("false", out["limited"])
        self.assertEqual("warn", out["severity"])
        self.assertEqual("main@1234567", out["app_version"])
        self.assertEqual("", out["current_tag"])

    # Where the legs run. The repository variable GATE_OWN_RUNNER_PROVIDERS names
    # the providers whose leg goes to the project's own runner; the runner takes
    # a job only from the refs in its list, so from any other ref a leg stays on
    # GitHub's.
    def runners(self, out):
        return {leg["provider"]: leg["runner"] for leg in json.loads(out["legs"])["include"]}

    def test_with_no_variable_every_leg_runs_on_githubs_runner(self):
        for ref in OWN_RUNNER_REFS:
            r = self.resolve(pin_routes(), GATE_EVENT="schedule", GITHUB_REF=ref, GATE_OWN_RUNNER_PROVIDERS="")
            self.assertEqual(0, r.returncode, r.stderr)
            self.assertEqual({p: HOSTED for p in DEFAULT_PROVIDERS}, self.runners(outputs(r.stdout)), ref)

    def test_the_legs_the_variable_names_run_on_the_projects_own_runner(self):
        # salutejazz is named too, and is accepted, though it is no default leg:
        # it gets a leg only when a manual run names it (below).
        r = self.resolve(pin_routes(), GATE_EVENT="schedule", GITHUB_REF="refs/heads/main",
                         GATE_OWN_RUNNER_PROVIDERS=" salutejazz,\n mtslink ")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual({"jitsi": HOSTED, "mtslink": OWN},
                         self.runners(outputs(r.stdout)))

    def test_a_release_that_signs_uses_the_own_runner_from_each_ref_it_lists(self):
        for ref in OWN_RUNNER_REFS:
            r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_CALL_MODE="release",
                             GATE_CALL_ENGINE_SHA=PIN_SHA, GATE_CALL_ENGINE_VERSION=PIN_VERSION,
                             GATE_CALL_APP_VERSION="1.0.7", GATE_CALL_DRY="false", GITHUB_REF=ref,
                             GATE_OWN_RUNNER_PROVIDERS="salutejazz,mtslink")
            self.assertEqual(0, r.returncode, r.stderr)
            self.assertEqual({"jitsi": HOSTED, "mtslink": OWN},
                             self.runners(outputs(r.stdout)), ref)

    def test_from_a_ref_the_own_runner_does_not_list_every_leg_stays_on_githubs(self):
        # The own runner ends a job from any other ref (scripts/gate-runner/job-started.sh),
        # so a leg sent there would only fail.
        for ref in ("refs/heads/fix/a-topic", "refs/heads/rust/t/a-batch", "refs/tags/v1.0.7", "refs/heads/main2",
                    "refs/heads/rust/all/x", ""):
            r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_CALL_MODE="release",
                             GATE_CALL_ENGINE_SHA=PIN_SHA, GATE_CALL_ENGINE_VERSION=PIN_VERSION,
                             GATE_CALL_APP_VERSION="1.0.7", GATE_CALL_DRY="false", GITHUB_REF=ref,
                             GATE_OWN_RUNNER_PROVIDERS="salutejazz,mtslink")
            self.assertEqual(0, r.returncode, r.stderr)
            self.assertEqual({p: HOSTED for p in DEFAULT_PROVIDERS}, self.runners(outputs(r.stdout)), ref)

    def test_a_manual_run_that_names_salutejazz_puts_its_leg_on_the_own_runner_the_variable_names(self):
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GITHUB_REF="refs/heads/main",
                         GATE_PROVIDERS="salutejazz", GATE_OWN_RUNNER_PROVIDERS="salutejazz,mtslink")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual({"salutejazz": OWN}, self.runners(outputs(r.stdout)))

    def test_a_provider_the_variable_names_and_the_run_does_not_walk_adds_no_leg(self):
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GITHUB_REF="refs/heads/main",
                         GATE_PROVIDERS="jitsi", GATE_OWN_RUNNER_PROVIDERS="salutejazz,mtslink")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual({"jitsi": HOSTED}, self.runners(outputs(r.stdout)))

    def test_the_variable_may_name_dion_though_no_go_suite_leg_is_dions(self):
        # dion has a live Rust leg and no Go suite leg: the variable accepts it
        # and adds no leg; a manual run cannot name it as a Go leg.
        r = self.resolve(pin_routes(), GATE_EVENT="schedule", GITHUB_REF="refs/heads/main",
                         GATE_OWN_RUNNER_PROVIDERS="dion, mtslink")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual({"jitsi": HOSTED, "mtslink": OWN}, self.runners(outputs(r.stdout)))
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS="dion")
        self.assertEqual(1, r.returncode)
        self.assertIn("unknown provider 'dion'", r.stderr)

    # The Rust client's live leg is no suite leg: its routing is the output
    # rust_own, by the rule of the Go legs (the variable names the carrier AND the
    # ref is one the own runner lists).
    def rust_own(self, variable, ref):
        r = self.resolve(pin_routes(), GATE_EVENT="schedule", GITHUB_REF=ref, GATE_OWN_RUNNER_PROVIDERS=variable)
        self.assertEqual(0, r.returncode, r.stderr)
        return r, outputs(r.stdout)

    def test_rust_own_names_dion_when_the_variable_does_on_a_ref_the_runner_lists(self):
        for ref in OWN_RUNNER_REFS:
            r, out = self.rust_own("mtslink,dion", ref)
            self.assertEqual("dion", out["rust_own"], ref)
            self.assertEqual({"jitsi": HOSTED, "mtslink": OWN}, self.runners(out), ref)

    def test_rust_own_names_ktalk_with_dion_when_the_variable_does(self):
        for ref in OWN_RUNNER_REFS:
            r, out = self.rust_own("mtslink,ktalk,dion", ref)
            self.assertEqual("dion,ktalk", out["rust_own"], ref)
            r, out = self.rust_own("ktalk", ref)
            self.assertEqual("ktalk", out["rust_own"], ref)
            self.assertEqual({"jitsi": HOSTED, "mtslink": HOSTED}, self.runners(out), ref)
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS="ktalk")
        self.assertEqual(1, r.returncode)
        self.assertIn("unknown provider 'ktalk'", r.stderr)

    def test_rust_own_names_vkteams_and_bitrix24_when_the_variable_does(self):
        for ref in OWN_RUNNER_REFS:
            r, out = self.rust_own("bitrix24,mtslink,vkteams,dion", ref)
            self.assertEqual("dion,vkteams,bitrix24", out["rust_own"], ref)
            self.assertEqual({"jitsi": HOSTED, "mtslink": OWN}, self.runners(out), ref)
        for name in ("vkteams", "bitrix24"):
            r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS=name)
            self.assertEqual(1, r.returncode)
            self.assertIn(f"unknown provider '{name}'", r.stderr)
        _, out = self.rust_own("bitrix24,vkteams", "refs/heads/fix/a-topic")
        self.assertEqual("", out["rust_own"])

    def test_rust_own_is_empty_from_any_other_ref(self):
        for ref in ("refs/heads/fix/a-topic", "refs/heads/rust/t/a-batch", "refs/tags/v1.0.7", "refs/heads/main2", ""):
            r, out = self.rust_own("mtslink,dion", ref)
            self.assertEqual("", out["rust_own"], ref)

    def test_rust_own_is_empty_when_the_variable_does_not_name_dion(self):
        for variable in ("salutejazz,mtslink", ""):
            for ref in OWN_RUNNER_REFS:
                r, out = self.rust_own(variable, ref)
                self.assertEqual("", out["rust_own"], (variable, ref))

    def test_the_rust_live_leg_runs_where_rust_own_says(self):
        wf = HERE.parent / ".github" / "workflows"
        live = (wf / "gate-rust-live.yml").read_text()
        leg = live.split("\n  leg:\n", 1)[1]
        self.assertIn("\n    runs-on: ${{ matrix.runner }}\n", leg)
        self.assertNotIn("runs-on: ubuntu-latest", leg)
        call = live.split("  workflow_call:\n", 1)[1].split("  workflow_dispatch:\n", 1)[0]
        dispatch = live.split("  workflow_dispatch:\n", 1)[1].split("\npermissions:", 1)[0]
        self.assertIn("      own_runner_providers:\n", call)
        self.assertNotIn("own_runner_providers", dispatch)
        gate = (wf / "gate.yml").read_text()
        resolve = gate.split("\n  resolve:\n", 1)[1].split("\n  unit:\n", 1)[0]
        self.assertIn("rust_own: ${{ steps.r.outputs.rust_own }}", resolve)
        rust_live = gate.split("\n  rust_live:\n", 1)[1].split("\n  verdict:\n", 1)[0]
        self.assertIn("own_runner_providers: ${{ needs.resolve.outputs.rust_own }}", rust_live)

    def test_the_jitsi_leg_stays_on_githubs_runner_whatever_the_variable_says(self):
        # Its server is a set of containers the job starts with sudo; the
        # project's own runner gives a job neither.
        r = self.resolve(pin_routes(), GATE_EVENT="schedule", GITHUB_REF="refs/heads/main",
                         GATE_OWN_RUNNER_PROVIDERS="jitsi,mtslink")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual({"jitsi": HOSTED, "mtslink": OWN}, self.runners(outputs(r.stdout)))
        self.assertIn("the jitsi leg stays on GitHub's runner", r.stderr)

    def test_a_name_in_the_variable_that_is_no_provider_fails_the_run(self):
        r = self.resolve(pin_routes(), GATE_EVENT="schedule", GITHUB_REF="refs/heads/main",
                         GATE_OWN_RUNNER_PROVIDERS="salutejaz")
        self.assertEqual(1, r.returncode)
        self.assertIn("GATE_OWN_RUNNER_PROVIDERS", r.stderr)
        self.assertIn("salutejaz", r.stderr)

    def test_the_own_runners_list_names_the_gate_on_main_and_a_release_on_each_ref(self):
        want = {"ghostlane-project/ghostlane/.github/workflows/gate.yml@refs/heads/main"}
        want |= {f"ghostlane-project/ghostlane/.github/workflows/release.yml@{ref}" for ref in OWN_RUNNER_REFS}
        listed = (HERE / "gate-runner" / "allowed-workflows").read_text().split()
        self.assertEqual(sorted(want), sorted(listed))
        # And the script's own list is this file's.
        script = (HERE / "gate-resolve.sh").read_text()
        self.assertIn("readonly OWN_RUNNER_REFS=(%s)" % " ".join(OWN_RUNNER_REFS), script)

    def test_the_suite_job_runs_where_its_leg_says(self):
        gate = (HERE.parent / ".github" / "workflows" / "gate.yml").read_text()
        suite = gate.split("\n  suite:\n", 1)[1].split("\n  fakes:\n", 1)[0]
        self.assertIn("\n    runs-on: ${{ matrix.runner }}\n", suite)
        resolve = gate.split("\n  resolve:\n", 1)[1].split("\n  unit:\n", 1)[0]
        self.assertIn("GATE_OWN_RUNNER_PROVIDERS: ${{ vars.GATE_OWN_RUNNER_PROVIDERS }}", resolve)

    def test_a_push_is_the_pin_mode(self):
        r = self.resolve(pin_routes(), GATE_EVENT="push")
        self.assertEqual("pin", outputs(r.stdout)["mode"], r.stderr)

    def test_a_release_is_the_caller_mode_even_though_the_event_is_the_callers(self):
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_CALL_MODE="release",
                         GATE_CALL_ENGINE_SHA=PIN_SHA, GATE_CALL_ENGINE_VERSION=PIN_VERSION,
                         GATE_CALL_APP_VERSION="1.0.999", GATE_CALL_SKIP="false", GATE_CALL_SEVERITY="warn")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual("release", out["mode"])
        self.assertEqual("v1.0.999", out["current_tag"])
        self.assertEqual(len(DEFAULT_PROVIDERS), len(json.loads(out["legs"])["include"]))

    def test_a_release_walks_the_default_legs_and_wbstream_is_not_one(self):
        # WB Stream closed to the public on 2026-10-10 and answers every join
        # 401, so its leg can only fail: nothing walks it but a manual run that
        # names it. A release names no providers, whatever its env holds.
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_CALL_MODE="release",
                         GATE_CALL_ENGINE_SHA=PIN_SHA, GATE_CALL_APP_VERSION="1.0.999", GATE_PROVIDERS="wbstream")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual(DEFAULT_PROVIDERS, self.legs(out))
        self.assertNotIn("wbstream", out["legs"] + out["providers"])
        self.assertEqual("false", out["limited"])

    def test_a_release_for_another_engine_than_the_pin_is_refused(self):
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_CALL_MODE="release",
                         GATE_CALL_ENGINE_SHA="f" * 40, GATE_CALL_APP_VERSION="1.0.999")
        self.assertEqual(1, r.returncode)
        self.assertIn("pins 0123456789ab", r.stderr)

    def test_a_pin_without_the_gate_fails_with_the_re_pin_message(self):
        r = self.resolve(pin_routes(gate=False), GATE_EVENT="schedule")
        self.assertEqual(1, r.returncode)
        self.assertIn("has no internal/gate", r.stderr)
        self.assertIn("Re-pin to an engine commit that carries internal/gate", r.stderr)
        self.assertEqual("", r.stdout)

    def test_a_skipped_release_needs_a_reason_and_no_gate(self):
        common = dict(GATE_EVENT="workflow_dispatch", GATE_CALL_MODE="release", GATE_CALL_ENGINE_SHA=PIN_SHA,
                      GATE_CALL_APP_VERSION="1.0.999", GATE_CALL_SKIP="true")
        r = self.resolve(pin_routes(gate=False), GATE_CALL_SKIP_REASON="  ", **common)
        self.assertEqual(1, r.returncode)
        self.assertIn("needs a gate_reason", r.stderr)
        r = self.resolve(pin_routes(gate=False), GATE_CALL_SKIP_REASON="the relay is down today", **common)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual("true", outputs(r.stdout)["skip"])

    def test_a_manual_run_can_narrow_the_legs_and_says_so(self):
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS="wbstream, jitsi,wbstream",
                         GATE_TRANSPORTS="vp8channel")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual("manual", out["mode"])
        self.assertEqual(["jitsi", "wbstream"], [leg["provider"] for leg in json.loads(out["legs"])["include"]])
        self.assertEqual("true", out["limited"])
        self.assertEqual("vp8channel", out["transports"])

    def test_a_manual_run_can_gate_salutejazz_alone(self):
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS=" salutejazz ")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual({"include": [{"provider": "salutejazz", "runner": HOSTED}]}, json.loads(out["legs"]))
        self.assertEqual("true", out["limited"])

    def test_a_manual_run_that_names_no_provider_walks_the_default_legs(self):
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS="  ")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual("manual", out["mode"])
        self.assertEqual(DEFAULT_PROVIDERS, self.legs(out))
        self.assertEqual("false", out["limited"])

    def test_wbstream_is_a_leg_only_when_a_manual_run_names_it(self):
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS="wbstream")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual({"include": [{"provider": "wbstream", "runner": HOSTED}]}, json.loads(out["legs"]))
        self.assertEqual("true", out["limited"])
        # Named beside every default leg it is one more, in its place in the
        # list, and nothing is left out: not a limited run.
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch",
                         GATE_PROVIDERS=",".join(DEFAULT_PROVIDERS + ["wbstream"]))
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual([p for p in PROVIDERS if p not in ("telemost", "salutejazz", "vkcalls")], self.legs(out))
        self.assertEqual("false", out["limited"])
        # With the other three too it is every provider there is, in the list's order.
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch",
                         GATE_PROVIDERS=",".join(DEFAULT_PROVIDERS + ["wbstream", "telemost", "salutejazz", "vkcalls"]))
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual(PROVIDERS, self.legs(out))
        self.assertEqual(",".join(PROVIDERS), out["providers"])
        self.assertEqual("false", out["limited"])
        # In a default leg's place it makes two legs again, and a limited run.
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch",
                         GATE_PROVIDERS="jitsi,wbstream")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual(2, len(self.legs(out)))
        self.assertEqual("true", out["limited"])

    def test_telemost_is_a_leg_only_when_a_manual_run_names_it(self):
        # Telemost carries guests' streams at a trickle (olcrtc#58) and the
        # engine of olcrtc#66 on no longer counts its cells as known failures,
        # so a run that names no provider leaves it out.
        for event in ("schedule", "push", "workflow_dispatch"):
            r = self.resolve(pin_routes(), GATE_EVENT=event)
            self.assertEqual(0, r.returncode, r.stderr)
            self.assertNotIn("telemost", self.legs(outputs(r.stdout)), event)
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS="telemost")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual({"include": [{"provider": "telemost", "runner": HOSTED}]}, json.loads(out["legs"]))
        self.assertEqual("true", out["limited"])

    def test_salutejazz_is_a_leg_only_when_a_manual_run_names_it(self):
        # On 2026-11-29 SaluteJazz stopped making rooms for guests without an
        # account (403, "anonymous rooms are disabled"), so a run that names no
        # provider leaves its leg out, and leaving it out is not a limited run.
        for event in ("schedule", "push", "workflow_dispatch"):
            r = self.resolve(pin_routes(), GATE_EVENT=event)
            self.assertEqual(0, r.returncode, r.stderr)
            out = outputs(r.stdout)
            self.assertNotIn("salutejazz", self.legs(out), event)
            self.assertEqual("false", out["limited"], event)
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_CALL_MODE="release",
                         GATE_CALL_ENGINE_SHA=PIN_SHA, GATE_CALL_APP_VERSION="1.0.999", GATE_PROVIDERS="salutejazz")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertNotIn("salutejazz", self.legs(outputs(r.stdout)))
        # Named beside every default leg it is a third, in its place in the
        # list, and nothing is left out: not a limited run.
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch",
                         GATE_PROVIDERS=",".join(DEFAULT_PROVIDERS + ["salutejazz"]))
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual(["jitsi", "salutejazz", "mtslink"], self.legs(out))
        self.assertEqual("false", out["limited"])

    def test_vkcalls_is_a_leg_only_when_a_manual_run_names_it(self):
        # On 2026-12-02 VK stopped admitting guests to calls: it ended the guests'
        # sessions call by call and answers a guest's preview of a call with
        # error 960, "Call requires auth: anonymous calls are disabled". The leg
        # joins a call as a guest, so a run that names no provider leaves it
        # out, and leaving it out is not a limited run.
        for event in ("schedule", "push", "workflow_dispatch"):
            r = self.resolve(pin_routes(), GATE_EVENT=event)
            self.assertEqual(0, r.returncode, r.stderr)
            out = outputs(r.stdout)
            self.assertNotIn("vkcalls", self.legs(out), event)
            self.assertEqual("false", out["limited"], event)
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_CALL_MODE="release",
                         GATE_CALL_ENGINE_SHA=PIN_SHA, GATE_CALL_APP_VERSION="1.0.999", GATE_PROVIDERS="vkcalls")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertNotIn("vkcalls", self.legs(outputs(r.stdout)))
        # Named alone it is the one leg, and a limited run: the default legs
        # are left out.
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS="vkcalls")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual({"include": [{"provider": "vkcalls", "runner": HOSTED}]}, json.loads(out["legs"]))
        self.assertEqual("true", out["limited"])
        # Named beside every default leg it is a third, in its place in the
        # list, and nothing is left out: not a limited run.
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch",
                         GATE_PROVIDERS=",".join(DEFAULT_PROVIDERS + ["vkcalls"]))
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual(["jitsi", "vkcalls", "mtslink"], self.legs(out))
        self.assertEqual("false", out["limited"])

    def test_a_manual_run_refuses_an_unknown_provider_or_none(self):
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS="zoom")
        self.assertEqual(1, r.returncode)
        self.assertIn("unknown provider", r.stderr)
        # The refusal lists every name it would have taken, wbstream among them.
        named = re.search(r"unknown provider 'zoom' \(([^)]*)\)", r.stderr)
        self.assertIsNotNone(named, r.stderr)
        self.assertEqual(PROVIDERS, named.group(1).split(", "))
        r = self.resolve(pin_routes(), GATE_EVENT="workflow_dispatch", GATE_PROVIDERS=" , ,")
        self.assertEqual(1, r.returncode)
        self.assertIn("no provider chosen", r.stderr)

    def test_a_candidate_ref_is_gated_instead_of_the_pin(self):
        routes = pin_routes()
        routes[f"{ENGINE}/commits/fake-candidate"] = routes.pop(f"{ENGINE}/commits/{PIN_REV}")
        r = self.resolve(routes, GATE_EVENT="workflow_dispatch", GATE_ENGINE_REF=" fake-candidate ")
        self.assertEqual(0, r.returncode, r.stderr)
        out = outputs(r.stdout)
        self.assertEqual(("fake-candidate", "false", PIN_SHA), (out["engine_version"], out["engine_pinned"], out["engine_sha"]))


class Check(unittest.TestCase):
    """gate-resolve.sh check: a leg without its secrets fails, naming them, printing no value."""

    def setUp(self):
        self.box = Sandbox()

    def tearDown(self):
        self.box.close()

    def check(self, provider, **secrets):
        return self.box.run("gate-resolve.sh", "check", provider, env=self.box.env(**secrets))

    def assert_no_value(self, r):
        for value in (TELEMOST_URL, TELEMOST_ID, WB_ROOM, WB_TOKEN, JITSI_HOST, VK_ROOM, VK_ID, MTS_ROOM, MTS_EVENT,
                      MTS_OWNER, "abc"):
            self.assertNotIn(value, r.stdout + r.stderr)

    def test_the_wbstream_leg_needs_its_rooms_and_its_token(self):
        r = self.check("wbstream", GATE_WBSTREAM_ROOMS=WB_ROOM, GATE_TELEMOST_ROOMS=TELEMOST_URL)
        self.assertEqual(1, r.returncode)
        self.assertIn("needs the repository secret GATE_WBSTREAM_TOKEN", r.stderr)
        self.assertIn("never skipped", r.stderr)
        self.assert_no_value(r)
        r = self.check("wbstream", GATE_WBSTREAM_TOKEN=WB_TOKEN)
        self.assertEqual(1, r.returncode)
        self.assertIn("GATE_WBSTREAM_ROOMS", r.stderr)
        self.assert_no_value(r)

    def test_the_telemost_leg_needs_its_pool(self):
        r = self.check("telemost", GATE_WBSTREAM_ROOMS=WB_ROOM, GATE_WBSTREAM_TOKEN=WB_TOKEN)
        self.assertEqual(1, r.returncode)
        self.assertIn("GATE_TELEMOST_ROOMS", r.stderr)
        self.assert_no_value(r)

    def test_an_entry_too_short_to_mask_is_refused_by_its_position(self):
        r = self.check("telemost", GATE_TELEMOST_ROOMS=f"{TELEMOST_URL}, abc")
        self.assertEqual(1, r.returncode)
        self.assertIn("GATE_TELEMOST_ROOMS, entry 2", r.stderr)
        self.assert_no_value(r)

    def test_a_jitsi_host_is_a_name_with_or_without_a_port_and_is_optional(self):
        self.assertEqual(0, self.check("jitsi").returncode)
        r = self.check("jitsi", GATE_JITSI_HOSTS=f"meet2.example.invalid, {JITSI_HOST}:8443")
        self.assertEqual(0, r.returncode, r.stderr)
        for entry in (f"https://{JITSI_HOST}/room", f"{JITSI_HOST}/room", f"{JITSI_HOST}:8443/room", f"{JITSI_HOST}:",
                      f"{JITSI_HOST}:0", f"{JITSI_HOST}:65536", f"{JITSI_HOST}:84x", f"{JITSI_HOST}:1:2"):
            r = self.check("jitsi", GATE_JITSI_HOSTS=f"meet2.example.invalid, {entry}")
            self.assertEqual(1, r.returncode, entry)
            self.assertIn("GATE_JITSI_HOSTS, entry 2: not a host name, with its port or without (no scheme, no path)",
                          r.stderr)
            self.assert_no_value(r)

    def test_a_jitsi_host_is_long_enough_to_mask_without_its_port(self):
        # A Go error prints the name alone ("lookup <host>").
        r = self.check("jitsi", GATE_JITSI_HOSTS="ab.io:8443")
        self.assertEqual(1, r.returncode)
        self.assertIn("GATE_JITSI_HOSTS, entry 1: the host is shorter than 6 characters", r.stderr)
        self.assertNotIn("ab.io", r.stdout + r.stderr)

    def test_the_salutejazz_leg_needs_no_secret(self):
        # The suite makes a fresh room per pair through Sber's anonymous
        # create call: there is nothing to check, and another leg's secrets
        # in the env change nothing and are never printed.
        for secrets in ({}, dict(GATE_TELEMOST_ROOMS=TELEMOST_URL, GATE_WBSTREAM_TOKEN=WB_TOKEN)):
            r = self.check("salutejazz", **secrets)
            self.assertEqual(0, r.returncode, r.stderr)
            self.assertIn("needs no secret", r.stderr)
            self.assert_no_value(r)

    def test_the_vkcalls_leg_needs_its_rooms(self):
        # A guest joins by link, so there is no token; without a room the leg
        # fails by name, and another leg's secret does not stand in for it.
        r = self.check("vkcalls", GATE_TELEMOST_ROOMS=TELEMOST_URL)
        self.assertEqual(1, r.returncode)
        self.assertIn("needs the repository secret GATE_VKCALLS_ROOMS", r.stderr)
        self.assertIn("never skipped", r.stderr)
        self.assert_no_value(r)
        r = self.check("vkcalls", GATE_VKCALLS_ROOMS=f"{VK_ROOM}, abc")
        self.assertEqual(1, r.returncode)
        self.assertIn("GATE_VKCALLS_ROOMS, entry 2", r.stderr)
        self.assert_no_value(r)
        r = self.check("vkcalls", GATE_VKCALLS_ROOMS=f"{VK_ROOM}\n{VK_SPARE}")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assert_no_value(r)

    def test_the_mtslink_leg_needs_its_rooms(self):
        # As vkcalls: a guest joins by link, so there is no token; without a
        # room the leg fails by name, and another leg's secret does not stand
        # in for it.
        r = self.check("mtslink", GATE_VKCALLS_ROOMS=VK_ROOM)
        self.assertEqual(1, r.returncode)
        self.assertIn("needs the repository secret GATE_MTSLINK_ROOMS", r.stderr)
        self.assertIn("https://my.mts-link.ru/j/<owner>/<event>", r.stderr)
        self.assertIn("never skipped", r.stderr)
        self.assert_no_value(r)
        r = self.check("mtslink", GATE_MTSLINK_ROOMS=f"{MTS_ROOM}, abc")
        self.assertEqual(1, r.returncode)
        self.assertIn("GATE_MTSLINK_ROOMS, entry 2", r.stderr)
        self.assert_no_value(r)
        r = self.check("mtslink", GATE_MTSLINK_ROOMS=f"{MTS_ROOM}\n{MTS_SPARE}")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assert_no_value(r)

    def test_an_mtslink_entry_is_a_join_link_whose_two_ids_can_be_masked(self):
        # The mask and the scrubber take the event from the last path segment
        # and the owner from the one before it. So an entry is the join link
        # and nothing else, each id long enough to mask: behind /session/<id>,
        # which the engine reads too, the last two segments are neither id.
        host = "https://mts.example.invalid"
        for entry, why in ((f"{host}/j/12345/{MTS_EVENT}", "the owner id is shorter than 6 characters"),
                           (f"{host}/j/{MTS_OWNER}/12345", "the event id is shorter than 6 characters"),
                           (f"{MTS_ROOM}/session/700800900", "not a join link"),
                           (f"{host}/lobby/j/{MTS_OWNER}/{MTS_EVENT}", "not a join link"),
                           (f"{host}/{MTS_OWNER}/{MTS_EVENT}", "not a join link"),
                           (f"mts.example.invalid/j/{MTS_OWNER}/{MTS_EVENT}", "not a join link"),
                           (MTS_EVENT, "not a join link"),
                           (f"{host}/j/{MTS_OWNER} /{MTS_EVENT}", "contains whitespace")):
            r = self.check("mtslink", GATE_MTSLINK_ROOMS=f"{MTS_SPARE},{entry}")
            self.assertEqual(1, r.returncode, entry)
            self.assertIn(f"GATE_MTSLINK_ROOMS, entry 2: {why}", r.stderr)
            self.assert_no_value(r)
        # A query, a fragment and a slash behind the event are not part of it.
        r = self.check("mtslink", GATE_MTSLINK_ROOMS=f" {MTS_ROOM}/?from=fake#top ")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assert_no_value(r)

    def test_the_dion_leg_needs_its_rooms(self):
        r = self.check("dion", GATE_MTSLINK_ROOMS=MTS_ROOM)
        self.assertEqual(1, r.returncode)
        self.assertIn("needs the repository secret GATE_DION_ROOMS", r.stderr)
        self.assertIn("never skipped", r.stderr)
        self.assert_no_value(r)
        # An event link, with a query or a slash behind it, the dion:// form and the bare slug all pass.
        for entry in (DION_ROOM, f" {DION_ROOM}/?from=fake#top ", f"HTTPS://DION.VC/event/{DION_SLUG}",
                      f"dion://{DION_SLUG}", DION_SLUG):
            r = self.check("dion", GATE_DION_ROOMS=f"{entry}\n{DION_SPARE}")
            self.assertEqual(0, r.returncode, (entry, r.stderr))
            self.assertNotIn(DION_SLUG, r.stdout + r.stderr)

    def test_resolve_accepts_a_dion_slug_with_an_underscore(self):
        for entry in ("https://dion.vc/event/abc_def-ghi", "abc_def-ghi", "dion://abc_def-ghi"):
            r = self.check("dion", GATE_DION_ROOMS=f"{entry}\n{DION_SPARE}")
            self.assertEqual(0, r.returncode, (entry, r.stderr))
        r = self.check("dion", GATE_DION_ROOMS=f"{DION_SPARE},https://dion.vc/event/abc.def")
        self.assertEqual(1, r.returncode)
        self.assertIn("GATE_DION_ROOMS, entry 2: not a DION event link", r.stderr)
        self.assertNotIn("abc.def", r.stdout + r.stderr)

    def test_resolve_refuses_a_bad_dion_line_without_printing_it(self):
        for entry, why in (("https://dion.example.invalid/event/mmm-nnn-ooo", "not a DION event link"),
                           ("https://dion.vc/event/mmm-nnn-ooo/extra", "not a DION event link"),
                           ("https://dion.vc/lobby/mmm-nnn-ooo", "not a DION event link"),
                           ("mmm.nnn.ooo", "not a DION event link"),
                           ("https://dion.vc/event/mmm-n", "the slug is shorter than 6 characters"),
                           ("https://dion.vc/event/mmm-nnn ooo", "contains whitespace")):
            r = self.check("dion", GATE_DION_ROOMS=f"{DION_SPARE},{entry}")
            self.assertEqual(1, r.returncode, entry)
            self.assertIn(f"GATE_DION_ROOMS, entry 2: {why}", r.stderr)
            for part in ("mmm-nnn-ooo", "mmm.nnn.ooo", "mmm-n", "dion.example.invalid", "zzz-yyy-xxx"):
                self.assertNotIn(part, r.stdout + r.stderr)

    def test_the_ktalk_leg_needs_its_rooms(self):
        r = self.check("ktalk", GATE_DION_ROOMS=DION_ROOM)
        self.assertEqual(1, r.returncode)
        self.assertIn("needs the repository secret GATE_KTALK_ROOMS", r.stderr)
        self.assertIn("never skipped", r.stderr)
        r = self.check("ktalk", GATE_KTALK_ROOMS=f"{KTALK_ROOM}\n{KTALK_SPARE}")
        self.assertEqual(0, r.returncode, r.stderr)
        for value in (KTALK_ROOM, KTALK_ID, KTALK_HOST, KTALK_LABEL):
            self.assertNotIn(value, r.stdout + r.stderr)
        for entry in ("https://acme.ktalk.ru/Abc_def-GHIJ", "https://a-b.ktalk.ru/abc_def-ghi"):
            r = self.check("ktalk", GATE_KTALK_ROOMS=f"{KTALK_SPARE},{entry}")
            self.assertEqual(0, r.returncode, (entry, r.stderr))

    def test_resolve_refuses_a_bad_ktalk_line_without_printing_it(self):
        for entry, why in (("http://acme.ktalk.ru/mmmnnnooopp", "not a Kontur Talk room link"),
                           ("https://Acme.ktalk.ru/mmmnnnooopp", "not a Kontur Talk room link"),
                           ("https://acme.ktalk.example.invalid/mmmnnnooopp", "not a Kontur Talk room link"),
                           ("https://acme.ktalk.ru/mm", "not a Kontur Talk room link"),
                           ("https://acme.ktalk.ru/mmmnnnooopp/extra", "not a Kontur Talk room link"),
                           ("https://acme.ktalk.ru/mmmnnnooopp?x=1", "not a Kontur Talk room link"),
                           ("acme.ktalk.ru/mmmnnnooopp", "not a Kontur Talk room link"),
                           ("https://acme.ktalk.ru/mmmnn", "the room is shorter than 6 characters"),
                           ("https://zz.ktalk.ru/mmmnnnooopp", "the space's label is shorter than 3 characters"),
                           ("https://acme.ktalk.ru/mmm nnn", "contains whitespace")):
            r = self.check("ktalk", GATE_KTALK_ROOMS=f"{KTALK_SPARE},{entry}")
            self.assertEqual(1, r.returncode, entry)
            self.assertIn(f"GATE_KTALK_ROOMS, entry 2: {why}", r.stderr)
            for part in ("mmmnnnooopp", "mmmnn", "ktalk.example.invalid", "zz.ktalk", KTALK_SPARE,
                         "mnopqrstuvwx", "acme"):
                self.assertNotIn(part, r.stdout + r.stderr)

    def test_the_vkteams_leg_needs_its_rooms(self):
        r = self.check("vkteams", GATE_DION_ROOMS=DION_ROOM)
        self.assertEqual(1, r.returncode)
        self.assertIn("needs the repository secret GATE_VKTEAMS_ROOMS", r.stderr)
        self.assertIn("https://calls.myteam.mail.ru/join/<hash>", r.stderr)
        self.assertNotIn(DION_SLUG, r.stdout + r.stderr)
        for entry in (VKTEAMS_ROOM, f" {VKTEAMS_ROOM}/ "):
            r = self.check("vkteams", GATE_VKTEAMS_ROOMS=f"{entry}\n{VKTEAMS_SPARE}")
            self.assertEqual(0, r.returncode, r.stderr)
            self.assertNotIn(VKTEAMS_HASH, r.stdout + r.stderr)

    def test_resolve_refuses_a_bad_vkteams_line_without_printing_it(self):
        base = "https://calls.myteam.mail.ru/join/"
        for entry, why in (("mmmnnnoooppp", "not a VK Teams join link"),
                           ("http://calls.myteam.mail.ru/join/mmmnnnoooppp", "not a VK Teams join link"),
                           ("https://calls.example.invalid/join/mmmnnnoooppp", "not a VK Teams join link"),
                           (base + "mmmnnnoooppp/extra", "not a VK Teams join link"),
                           (base + "mmmnnnoooppp?from=x", "not a VK Teams join link"),
                           (base + "mmm.nnn", "not a VK Teams join link"),
                           (base + "mmmnn", "the hash is shorter than 6 characters"),
                           (base + "mmm nnn", "contains whitespace")):
            r = self.check("vkteams", GATE_VKTEAMS_ROOMS=f"{VKTEAMS_SPARE},{entry}")
            self.assertEqual(1, r.returncode, entry)
            self.assertIn(f"GATE_VKTEAMS_ROOMS, entry 2: {why}", r.stderr)
            for part in ("mmmnnnoooppp", "mmmnn", "mmm.nnn", "calls.example.invalid", "FakeVkTeamsHash0002"):
                self.assertNotIn(part, r.stdout + r.stderr)

    def test_the_bitrix24_leg_needs_its_rooms_and_its_session(self):
        r = self.check("bitrix24", GATE_BITRIX24_SESSION=B24_SESSION)
        self.assertEqual(1, r.returncode)
        self.assertIn("needs the repository secret GATE_BITRIX24_ROOMS", r.stderr)
        self.assertIn("https://<portal>/video/<alias>", r.stderr)
        self.assertNotIn(B24_UIDH, r.stdout + r.stderr)
        r = self.check("bitrix24", GATE_BITRIX24_ROOMS=B24_ROOM)
        self.assertEqual(1, r.returncode)
        self.assertIn("needs the repository secret GATE_BITRIX24_SESSION", r.stderr)
        self.assertIn("Cookie header", r.stderr)
        self.assertNotIn(B24_LABEL, r.stdout + r.stderr)
        # The host in capitals, a trailing slash, the other zones; a session as a
        # secret written from standard input ends: with a line break.
        for entry in (B24_ROOM, "https://ACME-FAKE.Bitrix24.RU/video/AbCd1234/",
                      "https://acme.bitrix24.com.br/video/abcd", "https://a.bitrix24.by/video/AbCd1234AbCd1234"):
            r = self.check("bitrix24", GATE_BITRIX24_ROOMS=f"{entry}\n{B24_SPARE}",
                           GATE_BITRIX24_SESSION=B24_SESSION + "\n")
            if entry.startswith("https://a."):
                self.assertEqual(1, r.returncode)
                self.assertIn("the portal's label is shorter than 3 characters", r.stderr)
            else:
                self.assertEqual(0, r.returncode, r.stderr)
                for value in (B24_UIDH, "AbCd1234", "acme"):
                    self.assertNotIn(value, r.stdout + r.stderr)

    def test_resolve_refuses_a_bad_bitrix24_line_without_printing_it(self):
        why = "not a Bitrix24 conference link"
        for entry in ("mmmzzz.bitrix24.ru/video/MmmNnn99", "http://mmmzzz.bitrix24.ru/video/MmmNnn99",
                      "https://mmmzzz.example.invalid/video/MmmNnn99", "https://mmmzzz.bitrix24.zz/video/MmmNnn99",
                      "https://mmmzzz.bitrix24.ru/MmmNnn99", "https://mmmzzz.bitrix24.ru/video/MmmNnn99/extra",
                      "https://mmmzzz.bitrix24.ru/video/MmmNnn99?x=1", "https://mmmzzz.bitrix24.ru/video/Mm9",
                      "https://user@mmmzzz.bitrix24.ru/video/MmmNnn99", "https://mmmzzz.bitrix24.ru:443/video/MmmNnn99"):
            r = self.check("bitrix24", GATE_BITRIX24_ROOMS=f"{B24_SPARE},{entry}", GATE_BITRIX24_SESSION=B24_SESSION)
            self.assertEqual(1, r.returncode, entry)
            self.assertIn(f"GATE_BITRIX24_ROOMS, entry 2: {why}", r.stderr)
            for part in ("mmmzzz", "MmmNnn99", "Mm9", "WxYz5678", B24_LABEL, B24_UIDH):
                self.assertNotIn(part, r.stdout + r.stderr)
        r = self.check("bitrix24", GATE_BITRIX24_ROOMS=f"{B24_SPARE},https://mmmzzz.bitrix24.ru/video/Mmm Nnn99",
                       GATE_BITRIX24_SESSION=B24_SESSION)
        self.assertIn("GATE_BITRIX24_ROOMS, entry 2: contains whitespace", r.stderr)
        self.assertNotIn("mmmzzz", r.stdout + r.stderr)

    def test_resolve_refuses_a_bad_bitrix24_session_without_printing_it(self):
        for session in ("mmmnnnoooppp", "Cookie: PHPSESSID=mmmnnnoooppp", "PHPSESSID=mmmnn; lang=ru",
                        "PHPSESSID=mmmnnnoooppp\nBITRIX_SM_UIDH=qqqrrrsssttt", "PHPSESSID = mmmnnnoooppp",
                        "=mmmnnnoooppp"):
            r = self.check("bitrix24", GATE_BITRIX24_ROOMS=B24_ROOM, GATE_BITRIX24_SESSION=session)
            self.assertEqual(1, r.returncode, session)
            self.assertIn("GATE_BITRIX24_SESSION: ", r.stderr)
            self.assertIn("Cookie header", r.stderr)
            for part in ("mmmnn", "qqqrrr", "PHPSESSID"):
                self.assertNotIn(part, r.stdout + r.stderr)

    def test_a_leg_with_what_it_needs_passes(self):
        r = self.check("wbstream", GATE_WBSTREAM_ROOMS=f"{WB_ROOM}\n{WB_SPARE}", GATE_WBSTREAM_TOKEN=WB_TOKEN)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual(0, self.check("telemost", GATE_TELEMOST_ROOMS=f"{TELEMOST_URL},{TELEMOST_SPARE}").returncode)
        self.assertEqual(0, self.check("jitsi", GATE_JITSI_HOSTS=f"{JITSI_HOST}, meet2.example.invalid").returncode)


# What `gate-jitsi.sh up` calls that must not run here: the network, the
# containers and root. openssl is the real one.
JITSI_STUBS = {
    "ip": 'echo "1.1.1.1 via 10.1.2.1 dev eth0 src 10.1.2.3 uid 1001"',
    "curl": 'while [ $# -gt 0 ]; do [ "$1" = -o ] && : >"$2"; shift; done',
    "sha256sum": 'case "$1" in -c) cat >/dev/null ;; *) exec /usr/bin/sha256sum "$@" ;; esac',
    "tar": 'while [ $# -gt 0 ]; do [ "$1" = -C ] && d="$2"; shift; done\n'
           'printf "CONFIG=x\\nHTTP_PORT=1\\nHTTPS_PORT=2\\n" >"$d/env.example"; : >"$d/gen-passwords.sh"',
    "docker": 'case "$*" in "compose logs"*) echo "${STUB_JICOFO-Added new videobridge}" ;; esac',
    "sudo": ":",
    "sleep": ":",
}


class JitsiInJob(unittest.TestCase):
    """gate-jitsi.sh: the jitsi leg's own server, and the workflows that start it."""

    def setUp(self):
        self.box = Sandbox()
        shutil.copy2(HERE / "gate-jitsi.sh", self.box.scripts / "gate-jitsi.sh")
        for name, body in JITSI_STUBS.items():
            stub = self.box.bin / name
            stub.write_text(f"#!/usr/bin/env bash\n{body}\n")
            stub.chmod(0o755)
        self.github_env = self.box.root / "github.env"
        self.work = self.box.root / "gate-jitsi"

    def tearDown(self):
        self.box.close()

    def up(self, **env):
        return self.box.run("gate-jitsi.sh", "up", env=self.box.env(
            RUNNER_TEMP=str(self.box.root), GITHUB_ENV=str(self.github_env), **env))

    def test_up_hands_the_job_the_host_and_the_test_roots_pin(self):
        r = self.up()
        self.assertEqual(0, r.returncode, r.stderr)
        env = dict(line.split("=", 1) for line in self.github_env.read_text().splitlines())
        self.assertEqual({"GATE_JITSI_HOSTS", "OLC_TLS_TEST_PIN"}, set(env))
        self.assertEqual("gate.10-1-2-3.sslip.io:18443", env["GATE_JITSI_HOSTS"])
        self.assertRegex(env["OLC_TLS_TEST_PIN"], r"^[0-9a-f]{64}$")
        # The name the leg reads is one its check takes.
        checked = self.box.run("gate-resolve.sh", "check", "jitsi",
                               env=self.box.env(GATE_JITSI_HOSTS=env["GATE_JITSI_HOSTS"]))
        self.assertEqual(0, checked.returncode, checked.stderr)

    def test_the_server_presents_the_pinned_root_after_its_certificate(self):
        # The Rust client's test pin trusts a CA only when the server sends it
        # in its chain (the core's shaped_tls); a leaf alone is refused.
        r = self.up()
        self.assertEqual(0, r.returncode, r.stderr)
        pin = self.github_env.read_text().split("OLC_TLS_TEST_PIN=")[1].strip()
        served = (self.work / "config" / "web" / "keys" / "cert.crt").read_text()
        chain = [c + "-----END CERTIFICATE-----\n" for c in served.split("-----END CERTIFICATE-----\n") if c.strip()]
        self.assertEqual(2, len(chain))
        der = subprocess.run(["openssl", "x509", "-outform", "DER"], input=chain[1].encode(), capture_output=True,
                             check=True).stdout
        self.assertEqual(pin, hashlib.sha256(der).hexdigest())
        verified = subprocess.run(["openssl", "verify", "-CAfile", str(self.work / "tls" / "ca.crt"),
                                   "-verify_hostname", "gate.10-1-2-3.sslip.io"],
                                  input=chain[0].encode(), capture_output=True)
        self.assertEqual(0, verified.returncode, verified.stderr)

    def test_a_server_that_does_not_get_ready_fails_and_hands_the_job_nothing(self):
        r = self.up(STUB_JICOFO="")
        self.assertEqual(1, r.returncode)
        self.assertIn("did not get ready", r.stderr)
        self.assertFalse(self.github_env.exists())

    def legs(self):
        """The two jobs that walk a jitsi leg, as their text."""
        wf = HERE.parent / ".github" / "workflows"
        suite = (wf / "gate.yml").read_text().split("\n  suite:\n", 1)[1].split("\n  fakes:\n", 1)[0]
        leg = (wf / "gate-rust-live.yml").read_text().split("\n  leg:\n", 1)[1]
        return {"gate.yml suite": suite, "gate-rust-live.yml leg": leg}

    def step(self, job, run):
        steps = [s for s in job.split("\n      - ") if run in s]
        self.assertEqual(1, len(steps), run)
        return steps[0]

    def test_each_jitsi_leg_starts_its_server_before_anything_reads_the_host(self):
        for label, job in self.legs().items():
            start = self.step(job, "olcbox/scripts/gate-jitsi.sh up")
            self.assertIn("if: matrix.provider == 'jitsi'\n", start, label)
            at = job.index("olcbox/scripts/gate-jitsi.sh up")
            self.assertLess(job.index("name: Checkout ghostlane"), at, label)
            self.assertLess(at, job.index("name: Mask the leg's secrets"), label)
            said = self.step(job, "olcbox/scripts/gate-jitsi.sh logs")
            self.assertIn("if: ${{ failure() && matrix.provider == 'jitsi' }}\n", said, label)
            self.assertLess(job.index("gate-run.sh run"), job.index("gate-jitsi.sh logs"), label)

    def test_no_workflow_takes_a_jitsi_host_from_the_repository(self):
        # A step's env would override what the job's own server wrote.
        for name in ("gate.yml", "gate-rust-live.yml", "release.yml"):
            text = (HERE.parent / ".github" / "workflows" / name).read_text()
            self.assertNotIn("GATE_JITSI_HOSTS:", text, name)
            self.assertNotIn("secrets.GATE_JITSI_HOSTS", text, name)

    def test_only_the_rust_jitsi_leg_runs_the_build_that_trusts_the_test_root(self):
        live = (HERE.parent / ".github" / "workflows" / "gate-rust-live.yml").read_text()
        engine = live.split("\n  engine:\n", 1)[1].split("\n  leg:\n", 1)[0]
        shipped = self.step(engine, "--features boring\n")
        self.assertNotIn("tls-test-pin", shipped)
        build = self.step(engine, "--features boring,olc-net/tls-test-pin")
        self.assertIn("if: contains(inputs.providers, 'jitsi')\n", build)
        self.assertIn('engine-bin/ghostlane-engine-tlspin"', build)
        self.assertEqual(1, live.count("tls-test-pin\n"))
        run = self.step(live.split("\n  leg:\n", 1)[1], "gate-run.sh run-rust")
        self.assertIn('engine="$RUNNER_TEMP/engine-bin/ghostlane-engine"\n', run)
        self.assertIn('if [ "$GATE_PROVIDER" = jitsi ]; then engine="$RUNNER_TEMP/engine-bin/ghostlane-engine-tlspin"; fi\n', run)
        self.assertIn('gate-run.sh run-rust "$RUNNER_TEMP/core" "$engine" "$GATE_LEG_DIR"', run)


class Mask(unittest.TestCase):
    def setUp(self):
        self.box = Sandbox()

    def tearDown(self):
        self.box.close()

    def test_every_entry_its_id_and_the_token_are_masked_and_nothing_else_is_printed(self):
        r = self.box.run("gate-mask.sh", env=self.box.env(
            GATE_TELEMOST_ROOMS=f" {TELEMOST_URL} ,\n{TELEMOST_SPARE}", GATE_WBSTREAM_ROOMS=WB_ROOM,
            GATE_WBSTREAM_TOKEN=f" {WB_TOKEN} ", GATE_JITSI_HOSTS=f"{JITSI_HOST},abc"))
        self.assertEqual(0, r.returncode, r.stderr)
        lines = r.stdout.splitlines()
        self.assertTrue(all(line.startswith("::add-mask::") for line in lines), lines)
        masked = {line[len("::add-mask::"):] for line in lines}
        self.assertIn(TELEMOST_URL, masked)
        self.assertIn(TELEMOST_URL.split("?")[0], masked)
        self.assertIn(TELEMOST_ID, masked)
        self.assertIn(TELEMOST_SPARE, masked)
        self.assertIn(WB_ROOM, masked)
        self.assertIn(WB_TOKEN, masked)
        self.assertIn(JITSI_HOST, masked)
        self.assertNotIn("abc", masked)
        self.assertEqual("", r.stderr)

    def test_a_jitsi_host_is_masked_without_its_port_and_by_its_addresses(self):
        # An error prints the name alone, an ICE trace the address, and a name
        # made of an address spells it with dashes.
        getent = self.box.bin / "getent"
        getent.write_text(f"""#!/bin/sh
[ "$1 $2" = "ahosts {JITSI_HOST}" ] || exit 2
echo "203.0.113.77   STREAM {JITSI_HOST}"
echo "203.0.113.77   DGRAM"
echo "2001:db8::77   STREAM"
""")
        getent.chmod(0o755)
        r = self.box.run("gate-mask.sh", env=self.box.env(
            GATE_JITSI_HOSTS=f" {JITSI_HOST}:8443 , nowhere.example.invalid"))
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual("", r.stderr)
        self.assertEqual({f"{JITSI_HOST}:8443", JITSI_HOST, "203.0.113.77", "203-0-113-77", "2001:db8::77",
                          "nowhere.example.invalid"},
                         {line[len("::add-mask::"):] for line in r.stdout.splitlines()})

    def test_a_percent_is_escaped_so_the_runner_masks_the_value_itself(self):
        r = self.box.run("gate-mask.sh", env=self.box.env(GATE_WBSTREAM_TOKEN="fake%41token-value"))
        self.assertEqual("::add-mask::fake%2541token-value\n", r.stdout)

    def test_an_mtslink_entry_masks_its_owner_too_and_no_other_pools_entry_does(self):
        # .../j/<owner>/<event>: the link, the event and the account the room
        # belongs to, each on its own. In another pool the segment before the
        # id is a word of the path, and a masked word shreds the log.
        r = self.box.run("gate-mask.sh", env=self.box.env(
            GATE_MTSLINK_ROOMS=f" {MTS_ROOM}?from=fake ,\n{MTS_SPARE}/",
            GATE_VKCALLS_ROOMS="https://vk.example.invalid/call/joined/FakeVkRoom0001"))
        self.assertEqual(0, r.returncode, r.stderr)
        lines = r.stdout.splitlines()
        self.assertTrue(all(line.startswith("::add-mask::") for line in lines), lines)
        masked = {line[len("::add-mask::"):] for line in lines}
        for value in (f"{MTS_ROOM}?from=fake", MTS_ROOM, MTS_EVENT, MTS_OWNER, f"{MTS_SPARE}/", "400500600701",
                      "100200301", VK_ID):
            self.assertIn(value, masked)
        self.assertNotIn("joined", masked)
        self.assertEqual("", r.stderr)


class MaskDion(unittest.TestCase):
    def setUp(self):
        self.box = Sandbox()

    def tearDown(self):
        self.box.close()

    def test_mask_masks_every_dion_form(self):
        r = self.box.run("gate-mask.sh", env=self.box.env(
            GATE_DION_ROOMS=f" {DION_ROOM}?from=fake ,\n{DION_SPARE}/,bare-slug-one",
            GATE_VKCALLS_ROOMS="https://vk.example.invalid/call/joined/FakeVkRoom0001"))
        self.assertEqual(0, r.returncode, r.stderr)
        lines = r.stdout.splitlines()
        self.assertTrue(all(line.startswith("::add-mask::") for line in lines), lines)
        masked = {line[len("::add-mask::"):] for line in lines}
        for value in (f"{DION_ROOM}?from=fake", DION_ROOM, DION_SLUG, f"dion://{DION_SLUG}",
                      f"{DION_SPARE}/", "zzz-yyy-xxx", "dion://zzz-yyy-xxx",
                      "bare-slug-one", "dion://bare-slug-one", "https://dion.vc/event/bare-slug-one"):
            self.assertIn(value, masked)
        # The slug has no dash to encode: its percent-encoded form is itself.
        self.assertNotIn("event", masked)
        self.assertEqual("", r.stderr)


class MaskKtalk(unittest.TestCase):
    def setUp(self):
        self.box = Sandbox()

    def tearDown(self):
        self.box.close()

    def test_mask_masks_every_ktalk_form(self):
        r = self.box.run("gate-mask.sh", env=self.box.env(
            GATE_KTALK_ROOMS=f" {KTALK_ROOM} ,\n{KTALK_SPARE},https://other.ktalk.ru/MnOpQrStUvWx",
            GATE_DION_ROOMS=DION_ROOM))
        self.assertEqual(0, r.returncode, r.stderr)
        lines = r.stdout.splitlines()
        self.assertTrue(all(line.startswith("::add-mask::") for line in lines), lines)
        masked = {line[len("::add-mask::"):] for line in lines}
        for value in (KTALK_ROOM, f"{KTALK_HOST}/{KTALK_ID}", KTALK_HOST, KTALK_LABEL, KTALK_ID,
                      KTALK_SPARE, f"{KTALK_HOST}/mnopqrstuvwx", "mnopqrstuvwx",
                      "https://other.ktalk.ru/MnOpQrStUvWx", "other.ktalk.ru/MnOpQrStUvWx", "other.ktalk.ru",
                      "other", "MnOpQrStUvWx", "mnopqrstuvwx"):
            self.assertIn(value, masked)
        # A path word of the link is no secret and masks nothing.
        self.assertNotIn("https:", masked)
        self.assertNotIn("ktalk.ru", masked)
        self.assertEqual("", r.stderr)


class MaskVkTeams(unittest.TestCase):
    def setUp(self):
        self.box = Sandbox()

    def tearDown(self):
        self.box.close()

    def test_mask_masks_every_vkteams_form(self):
        r = self.box.run("gate-mask.sh", env=self.box.env(
            GATE_VKTEAMS_ROOMS=f" {VKTEAMS_ROOM} ,\n{VKTEAMS_SPARE}/"))
        self.assertEqual(0, r.returncode, r.stderr)
        lines = r.stdout.splitlines()
        self.assertTrue(all(line.startswith("::add-mask::") for line in lines), lines)
        masked = {line[len("::add-mask::"):].replace("%25", "%") for line in lines}
        for value in (VKTEAMS_ROOM, VKTEAMS_ROOM.lower(), VKTEAMS_HASH, VKTEAMS_HASH.lower(),
                      "https%3A%2F%2Fcalls.myteam.mail.ru%2Fjoin%2FFakeVkTeamsHash0001",
                      f"{VKTEAMS_SPARE}/", VKTEAMS_SPARE, "FakeVkTeamsHash0002", "fakevkteamshash0002"):
            self.assertIn(value, masked)
        # The service's host and the path's word are no secret.
        for value in ("calls.myteam.mail.ru", "join", "https:"):
            self.assertNotIn(value, masked)
        self.assertEqual("", r.stderr)


class MaskBitrix24(unittest.TestCase):
    def setUp(self):
        self.box = Sandbox()

    def tearDown(self):
        self.box.close()

    def masked(self, **secrets):
        r = self.box.run("gate-mask.sh", env=self.box.env(**secrets))
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual("", r.stderr)
        lines = r.stdout.splitlines()
        self.assertTrue(all(line.startswith("::add-mask::") for line in lines), lines)
        # The runner turns %25 back into %.
        return {line[len("::add-mask::"):].replace("%25", "%") for line in lines}

    def test_mask_masks_every_form_of_a_bitrix24_link(self):
        shouted = "https://Acme-Loud.Bitrix24.RU/video/QrSt9999/"
        masked = self.masked(GATE_BITRIX24_ROOMS=f" {B24_ROOM} ,\n{B24_SPARE},{shouted}")
        for value in (B24_ROOM, B24_ROOM.lower(), B24_HOST, B24_LABEL, B24_ALIAS, B24_ALIAS.lower(),
                      f"{B24_HOST}/video/{B24_ALIAS}", f"{B24_HOST}/{B24_ALIAS}",
                      "https%3A%2F%2Facme-fake.bitrix24.ru%2Fvideo%2FAbCd1234",
                      "https%3A%2F%2Facme-fake.bitrix24.ru%2Fvideo%2Fabcd1234",
                      "WxYz5678", "wxyz5678", B24_SPARE,
                      shouted, "Acme-Loud.Bitrix24.RU", "acme-loud.bitrix24.ru", "Acme-Loud", "acme-loud",
                      "QrSt9999", "qrst9999"):
            self.assertIn(value, masked)
        for value in ("https:", "video", "bitrix24.ru"):
            self.assertNotIn(value, masked)

    def test_mask_masks_an_alias_and_a_label_as_short_as_the_service_makes_them(self):
        masked = self.masked(GATE_BITRIX24_ROOMS="https://abc.bitrix24.ru/video/wxyz")
        for value in ("abc", "wxyz", "abc.bitrix24.ru"):
            self.assertIn(value, masked)

    def test_mask_masks_the_session_whole_and_each_cookie_value_in_every_form(self):
        masked = self.masked(GATE_BITRIX24_SESSION=f" {B24_SESSION}\n")
        for value in (B24_SESSION, B24_UIDH, B24_LOGIN, "made@example.com", B24_NOTE, "mk%2Bab%2Fcd%3Def"):
            self.assertIn(value, masked)
        for value in ("Y", "ru", "lang", "BITRIX_SM_UIDH"):
            self.assertNotIn(value, masked)

    def test_mask_masks_each_guest(self):
        masked = self.masked(GATE_BITRIX24_GUESTS=f" {B24_GUESTS},\nFakeGuestHash0003")
        for value in (*B24_GUESTS.split(","), "FakeGuestHash0003"):
            self.assertIn(value, masked)

    def test_mask_reads_a_session_that_holds_a_comma_as_one(self):
        session = 'PHPSESSID="quoted,value0001"; bare-value-0001'
        masked = self.masked(GATE_BITRIX24_SESSION=session)
        for value in (session, "quoted,value0001", "bare-value-0001"):
            self.assertIn(value, masked)


class Run(unittest.TestCase):
    """gate-run.sh: the engine's flags, and the secrets in the environment only."""

    PLAN = ";".join([
        "engine-linux/jitsi/datachannel/cli/S0",
        "engine-linux/jitsi/datachannel/mobile/S0",
        "engine-linux/jitsi/datachannel/cli/S6",
        "engine-linux/telemost/vp8channel/cli/S0",
        "ok  github.com/example/olcrtc/internal/gate 0.1s",
        "engine-linux/jitsi/datachannel/cli/S0",
    ])

    def setUp(self):
        self.box = Sandbox()
        self.leg = self.box.root / "gate-artifacts"

    def tearDown(self):
        self.box.close()

    def gate_run(self, *args, **env):
        base = dict(GATE_ENGINE_SHA=PIN_SHA, GATE_ENGINE_VERSION=PIN_VERSION, GATE_APP_VERSION="1.0.999",
                    STUB_GO_PLAN=self.PLAN)
        base.update(env)
        return self.box.run("gate-run.sh", *args, env=self.box.env(**base))

    def test_the_plan_is_the_flavours_own_cells_from_a_dry_run_without_secrets(self):
        d = self.leg / "jitsi" / "cli"
        r = self.gate_run("plan", "cli", str(d), GATE_PROVIDER="jitsi", GATE_JITSI_HOSTS=JITSI_HOST,
                          GATE_TELEMOST_ROOMS=TELEMOST_URL, GATE_VKTEAMS_ROOMS=VKTEAMS_ROOM, **B24_SECRETS)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual(["engine-linux/jitsi/datachannel/cli/S0", "engine-linux/jitsi/datachannel/cli/S6"],
                         (d / "plan.txt").read_text().splitlines())
        (call,) = self.box.go_calls()
        self.assertIn("-olcrtc.gate-dry", call["argv"])
        self.assertIn("-olcrtc.gate-clients=cli", call["argv"])
        self.assertNotIn("-tags", call["argv"])
        self.assertFalse([k for k in call["env"] if "ROOMS" in k or "TOKEN" in k or "HOSTS" in k or "SESSION" in k],
                         call["env"])

    def test_an_empty_plan_fails(self):
        r = self.gate_run("plan", "mobile", str(self.leg / "wbstream" / "mobile"), GATE_PROVIDER="wbstream")
        self.assertEqual(1, r.returncode)
        self.assertIn("planned no cells", r.stderr)

    def test_the_mobile_flavour_runs_the_lean_build_with_the_first_room_in_its_env(self):
        d = self.leg / "telemost" / "mobile"
        r = self.gate_run("run", "mobile", str(d), GATE_PROVIDER="telemost",
                          GATE_TELEMOST_ROOMS=f" {TELEMOST_URL} , {TELEMOST_SPARE}")
        self.assertEqual(0, r.returncode, r.stderr)
        (call,) = self.box.go_calls()
        argv = call["argv"]
        self.assertEqual(["test", "-count=1", "-tags", "olcrtc_lean", "-timeout", "30m", "-run", "^TestGate$", "-v",
                          "./internal/gate"], argv[:10])
        for flag in ("-olcrtc.gate", "-olcrtc.gate-target=local", "-olcrtc.gate-providers=telemost",
                     "-olcrtc.gate-clients=mobile", f"-olcrtc.gate-dir={d}"):
            self.assertIn(flag, argv)
        self.assertFalse([a for a in argv if TELEMOST_ID in a or TELEMOST_SPARE in a], argv)
        self.assertEqual(TELEMOST_URL, call["env"]["OLCRTC_GATE_TELEMOST_ROOMS"])
        self.assertEqual(PIN_SHA, call["env"]["OLCRTC_GATE_ENGINE_COMMIT"])
        self.assertEqual(PIN_VERSION, call["env"]["OLCRTC_GATE_ENGINE_REF"])
        self.assertEqual("1.0.999", call["env"]["OLCRTC_GATE_APP_VERSION"])
        self.assertNotIn("GATE_TELEMOST_ROOMS", call["env"])
        self.assertNotIn("OLCRTC_GATE_WBSTREAM_TOKEN", call["env"])

    def test_the_cli_flavour_is_the_default_build_and_the_token_reaches_wbstream_only_by_env(self):
        d = self.leg / "wbstream" / "cli"
        r = self.gate_run("run", "cli", str(d), GATE_PROVIDER="wbstream", GATE_WBSTREAM_ROOMS=f"{WB_ROOM},{WB_SPARE}",
                          GATE_WBSTREAM_TOKEN=WB_TOKEN, GATE_TRANSPORTS="vp8channel")
        self.assertEqual(0, r.returncode, r.stderr)
        (call,) = self.box.go_calls()
        self.assertNotIn("-tags", call["argv"])
        self.assertIn("20m", call["argv"])
        self.assertIn("-olcrtc.gate-transports=vp8channel", call["argv"])
        self.assertFalse([a for a in call["argv"] if WB_TOKEN in a or WB_ROOM in a])
        self.assertEqual(WB_ROOM, call["env"]["OLCRTC_GATE_WBSTREAM_ROOMS"])
        self.assertEqual(WB_TOKEN, call["env"]["OLCRTC_GATE_WBSTREAM_TOKEN"])
        self.assertNotIn(WB_TOKEN, r.stdout + r.stderr)

    def test_jitsi_hosts_pass_as_one_list_and_a_relative_dir_is_refused(self):
        r = self.gate_run("run", "cli", str(self.leg / "jitsi" / "cli"), GATE_PROVIDER="jitsi",
                          GATE_JITSI_HOSTS=f" {JITSI_HOST} ,\nmeet2.example.invalid")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual(f"{JITSI_HOST},meet2.example.invalid", self.box.go_calls()[0]["env"]["OLCRTC_GATE_JITSI_HOSTS"])
        r = self.gate_run("run", "cli", "gate-artifacts/jitsi/cli", GATE_PROVIDER="jitsi")
        self.assertEqual(1, r.returncode)
        self.assertIn("must be absolute", r.stderr)

    def test_the_vkcalls_leg_hands_the_engine_its_first_room_by_env_only(self):
        d = self.leg / "vkcalls" / "mobile"
        r = self.gate_run("run", "mobile", str(d), GATE_PROVIDER="vkcalls",
                          GATE_VKCALLS_ROOMS=f" {VK_ROOM} , {VK_SPARE}")
        self.assertEqual(0, r.returncode, r.stderr)
        (call,) = self.box.go_calls()
        self.assertIn("-olcrtc.gate-providers=vkcalls", call["argv"])
        self.assertFalse([a for a in call["argv"] if VK_ID in a], call["argv"])
        self.assertEqual(VK_ROOM, call["env"]["OLCRTC_GATE_VKCALLS_ROOMS"])
        self.assertNotIn("GATE_VKCALLS_ROOMS", call["env"])
        r = self.gate_run("run", "cli", str(self.leg / "vkcalls" / "cli"), GATE_PROVIDER="vkcalls")
        self.assertEqual(1, r.returncode)
        self.assertIn("the vkcalls leg needs GATE_VKCALLS_ROOMS", r.stderr)

    def test_the_mtslink_leg_hands_the_engine_its_first_room_by_env_only(self):
        d = self.leg / "mtslink" / "mobile"
        r = self.gate_run("run", "mobile", str(d), GATE_PROVIDER="mtslink",
                          GATE_MTSLINK_ROOMS=f" {MTS_ROOM} , {MTS_SPARE}")
        self.assertEqual(0, r.returncode, r.stderr)
        (call,) = self.box.go_calls()
        self.assertIn("-olcrtc.gate-providers=mtslink", call["argv"])
        self.assertFalse([a for a in call["argv"] if MTS_EVENT in a or MTS_OWNER in a], call["argv"])
        self.assertEqual(MTS_ROOM, call["env"]["OLCRTC_GATE_MTSLINK_ROOMS"])
        self.assertNotIn("GATE_MTSLINK_ROOMS", call["env"])
        r = self.gate_run("run", "cli", str(self.leg / "mtslink" / "cli"), GATE_PROVIDER="mtslink")
        self.assertEqual(1, r.returncode)
        self.assertIn("the mtslink leg needs GATE_MTSLINK_ROOMS", r.stderr)

    def test_the_mtslink_room_reaches_no_dry_run_and_no_other_leg(self):
        # Under the repository's name or the engine's, whatever the step's env holds.
        held = dict(GATE_MTSLINK_ROOMS=MTS_ROOM, OLCRTC_GATE_MTSLINK_ROOMS=MTS_SPARE)
        d = self.leg / "mtslink" / "cli"
        r = self.gate_run("plan", "cli", str(d), GATE_PROVIDER="mtslink",
                          STUB_GO_PLAN="engine-linux/mtslink/vp8channel/cli/S0", **held)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual(["engine-linux/mtslink/vp8channel/cli/S0"], (d / "plan.txt").read_text().splitlines())
        r = self.gate_run("run", "cli", str(self.leg / "salutejazz" / "cli"), GATE_PROVIDER="salutejazz", **held)
        self.assertEqual(0, r.returncode, r.stderr)
        plan, run = self.box.go_calls()
        self.assertIn("-olcrtc.gate-dry", plan["argv"])
        self.assertIn("-olcrtc.gate-providers=salutejazz", run["argv"])
        for call in (plan, run):
            self.assertFalse([k for k in call["env"] if "ROOMS" in k], call["env"])

    def test_the_salutejazz_leg_runs_with_no_room_or_token_and_an_unknown_provider_is_refused(self):
        d = self.leg / "salutejazz" / "mobile"
        r = self.gate_run("run", "mobile", str(d), GATE_PROVIDER="salutejazz")
        self.assertEqual(0, r.returncode, r.stderr)
        (call,) = self.box.go_calls()
        self.assertIn("-olcrtc.gate-providers=salutejazz", call["argv"])
        self.assertIn("-olcrtc.gate-clients=mobile", call["argv"])
        self.assertFalse([k for k in call["env"] if k.startswith("OLCRTC_GATE_") and
                          ("ROOMS" in k or "TOKEN" in k or "HOSTS" in k)], call["env"])
        r = self.gate_run("plan", "cli", str(self.leg / "zoom" / "cli"), GATE_PROVIDER="zoom")
        self.assertEqual(1, r.returncode)
        self.assertIn("GATE_PROVIDER must be", r.stderr)

    def test_a_red_run_is_a_red_step(self):
        r = self.gate_run("run", "cli", str(self.leg / "jitsi" / "cli"), GATE_PROVIDER="jitsi", STUB_GO_EXIT="1")
        self.assertEqual(1, r.returncode)

    def test_the_paths_a_revision_must_carry(self):
        r = self.gate_run("paths")
        self.assertEqual(["internal/gate", "cmd/gate-report"], r.stdout.split())

    def test_the_summary_names_each_flavour_and_its_counts(self):
        cli = self.leg / "jitsi" / "cli"
        cli.mkdir(parents=True)
        (cli / "plan.txt").write_text("engine-linux/jitsi/datachannel/cli/S0\n")
        (cli / "gate-report.json").write_text(json.dumps({"planned": 1, "executed": 1, "passed": 1, "failed": 0}))
        r = self.gate_run("summary", str(self.leg / "jitsi"))
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertIn("`jitsi/cli`: 1 planned; report: 1 passed, 0 failed of 1, 1 ran", r.stdout)
        self.assertIn("`jitsi/mobile`: no plan; no report", r.stdout)

    def test_the_summary_says_how_many_failures_are_known(self):
        mobile = self.leg / "jitsi" / "mobile"
        mobile.mkdir(parents=True)
        (mobile / "gate-report.json").write_text(json.dumps(
            {"planned": 25, "executed": 25, "passed": 22, "failed": 3, "failed_known": 2}))
        r = self.gate_run("summary", str(self.leg / "jitsi"))
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertIn("`jitsi/mobile`: no plan; report: 22 passed, 3 failed (2 known) of 25, 25 ran", r.stdout)

    def test_compare_needs_both_reports_and_puts_the_severity_before_them(self):
        prev, cur = self.box.root / "prev.json", self.box.root / "cur.json"
        cur.write_text("{}")
        r = self.gate_run("compare", "warn", str(prev), str(cur))
        self.assertEqual(1, r.returncode)
        self.assertIn("compare needs two report files", r.stderr)
        self.assertEqual([], self.box.go_calls())
        prev.write_text("{}")
        r = self.gate_run("compare", "fail", str(prev), str(cur))
        self.assertEqual(0, r.returncode, r.stderr)
        (call,) = self.box.go_calls()
        self.assertEqual(["run", "./cmd/gate-report", "compare", "-severity", "fail", str(prev), str(cur)], call["argv"])

    def test_a_regression_at_severity_fail_stays_exit_2_through_go_run(self):
        # `go run` turns the program's exit 2 into its own exit 1 and a last
        # line "exit status 2": gate.yml reads 2 as "a regression" and any other
        # non-zero code as "the comparison could not run".
        prev, cur = self.box.root / "prev.json", self.box.root / "cur.json"
        prev.write_text("{}")
        cur.write_text("{}")
        r = self.gate_run("compare", "fail", str(prev), str(cur), STUB_GO_EXIT="1", STUB_GO_STDERR="exit status 2")
        self.assertEqual(2, r.returncode, r.stderr)
        self.assertIn("exit status 2", r.stderr)
        # An error of the tool itself is still 1.
        r = self.gate_run("compare", "fail", str(prev), str(cur), STUB_GO_EXIT="1", STUB_GO_STDERR="gate-report: read report")
        self.assertEqual(1, r.returncode, r.stderr)
        self.assertIn("gate-report: read report", r.stderr)

    def test_the_unit_tests_run_race_under_the_asked_build(self):
        self.assertEqual(0, self.gate_run("unit", "lean").returncode)
        self.assertEqual(0, self.gate_run("unit", "default").returncode)
        lean, default = self.box.go_calls()
        self.assertEqual(["test", "-count=1", "-race", "-timeout", "15m", "-tags", "olcrtc_lean", "./..."], lean["argv"])
        self.assertEqual(["test", "-count=1", "-race", "-timeout", "15m", "./..."], default["argv"])


class Scrub(unittest.TestCase):
    ENV = {
        "GATE_TELEMOST_ROOMS": f"{TELEMOST_URL},{TELEMOST_SPARE}",
        "GATE_WBSTREAM_ROOMS": WB_ROOM,
        "GATE_WBSTREAM_TOKEN": WB_TOKEN,
        "GATE_JITSI_HOSTS": JITSI_HOST,
    }

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name) / "leg"
        (self.dir / "mobile" / "telemost-vp8channel").mkdir(parents=True)

    def tearDown(self):
        self.tmp.cleanup()

    def run_scrub(self, *args, env=None):
        return subprocess.run(["python3", str(HERE / "gate-scrub.py"), *args, str(self.dir)],
                              env={"PATH": os.environ.get("PATH", ""), **(env or {})},
                              capture_output=True, text=True, timeout=60)

    def test_a_log_with_the_runs_own_values_comes_out_clean(self):
        commit = "aaffe1e05c3b8ed6ac1a4fcbff33d5e08fab601f"
        log = self.dir / "mobile" / "telemost-vp8channel" / "mobile-S2.log"
        log.write_text(
            f"joining {TELEMOST_URL}\nroom {TELEMOST_ID} and {TELEMOST_ID.upper()} spare {TELEMOST_SPARE}\n"
            f"wb {WB_ROOM} token {WB_TOKEN}\nkey {SESSION_KEY} and {SESSION_KEY.upper()}\n"
            f"jitsi https://{JITSI_HOST.upper()}/{JITSI_ROOM}\nengine {commit}\nlivekit {FAKE_JWT}\n"
            f"dial tcp: lookup {JITSI_HOST} on 127.0.0.53:53: no such host\n"
        )
        report = self.dir / "mobile" / "gate-report.json"
        report.write_text(json.dumps({"engine_commit": commit, "cells": [
            {"failures": [f"client: join {TELEMOST_URL} failed", f"wb {WB_ROOM}", f"<{JITSI_HOST}>"]}]}))
        r = self.run_scrub(env=self.ENV)
        self.assertEqual(0, r.returncode, r.stderr)
        text = log.read_text() + report.read_text()
        for value in (TELEMOST_ID, TELEMOST_SPARE, WB_ROOM, WB_TOKEN, JITSI_HOST, SESSION_KEY, JITSI_ROOM, FAKE_JWT,
                      "telemost.example.invalid/j/1", "&x=1", "\\u0026x=1"):
            self.assertNotIn(value.lower(), text.lower())
        self.assertIn(commit, text)
        for placeholder in ("<room>", "<token>", "<key>", "<jitsi-host>", "gate-<room>", "<jwt>"):
            self.assertIn(placeholder, log.read_text())
        self.assertEqual(0, self.run_scrub("--check-only", env=self.ENV).returncode)

    def test_a_jitsi_host_goes_without_its_port_and_with_every_public_address(self):
        # The suite's trace names the bridge's address, not the host's name.
        leg = self.dir / "jitsi" / "mobile" / "jitsi-datachannel"
        leg.mkdir(parents=True)
        log = leg / "srv.log"
        kept = ("127.0.0.53:53", "10.1.0.4", "172.20.0.5:10000", "192.168.1.2", "169.254.0.7", "100.64.0.9", "[::1]:80",
                "fe80::1", "fd00::5", "0.0.0.0", "239.1.2.3", "13:31:04", "2026/12/27", "v1.26.5", "999.1.1.1")
        log.write_text(
            f"dial tcp: lookup {JITSI_HOST} on 127.0.0.53:53: no such host\nGET https://{JITSI_HOST}:8443/config.js\n"
            "candidate:1 1 udp 2130706431 203.0.113.77 10000 typ host\nudp4 host 203.0.113.77:10000 (resolved)\n"
            "valid for *.203-0-113-77.example.invalid\nudp6 [2001:db8::77]:10000 and 2001:DB8:0:0::77, raddr=203.0.113.77\n"
            + " ".join(kept) + "\n")
        env = {"GATE_JITSI_HOSTS": f"{JITSI_HOST}:8443"}
        self.assertEqual(1, self.run_scrub("--check-only").returncode, "the address alone fails the check, without a secret")
        r = self.run_scrub(env=env)
        self.assertEqual(0, r.returncode, r.stderr)
        text = log.read_text()
        for value in (JITSI_HOST, "203.0.113.77", "203-0-113-77", "db8"):
            self.assertNotIn(value.lower(), text.lower())
        for value in kept:
            self.assertIn(value, text)
        self.assertIn("candidate:1 1 udp 2130706431 <jitsi-address> 10000 typ host", text)
        self.assertEqual(0, self.run_scrub("--check-only", env=env).returncode)

    def test_another_services_relay_keeps_its_address(self):
        # Which relay a leg stood on is what its trace is read for.
        log = self.dir / "mobile" / "telemost-vp8channel" / "srv.log"
        log.write_text("udp4 host 203.0.113.77:10000\n")
        self.assertEqual(0, self.run_scrub(env=self.ENV).returncode)
        self.assertEqual("udp4 host 203.0.113.77:10000\n", log.read_text())

    def test_the_machine_a_leg_ran_on_leaves_no_address(self):
        # Our own runner's: a STUN answer names it and the trace calls it srflx.
        log = self.dir / "mobile" / "telemost-vp8channel" / "srv.log"
        for name_one in ("Ping STUN from udp4 srflx 203.0.113.77:33136 related 10.0.2.100:54519",
                         "a=candidate:1 1 udp 1694498815 203.0.113.77 33136 typ srflx raddr 0.0.0.0 rport 33136"):
            log.write_text(f"mapped 203.0.113.77:33136\n{name_one} to udp4 host 198.51.100.4:3478\n"
                           "not it: 203.0.113.7 and 203.0.113.177, inside: udp4 srflx 10.0.0.9:1\n")
            self.assertEqual(1, self.run_scrub("--check-only").returncode, name_one)
            r = self.run_scrub(env=self.ENV)
            self.assertEqual(0, r.returncode, r.stderr)
            self.assertEqual(f"mapped <runner-address>:33136\n{name_one} to udp4 host 198.51.100.4:3478\n".replace(
                "203.0.113.77", "<runner-address>")
                + "not it: 203.0.113.7 and 203.0.113.177, inside: udp4 srflx 10.0.0.9:1\n", log.read_text())

    def test_the_machine_a_leg_ran_on_leaves_no_address_in_any_spelling(self):
        log = self.dir / "mobile" / "telemost-vp8channel" / "srv.log"
        for line, own in (("candidates host=1 srflx=203.0.113.77 relay=0",
                           ("203.0.113.77", "203-0-113-77", "::ffff:203.0.113.77", "[::FFFF:203.0.113.77]:443", "::ffff:cb00:714d")),
                          ("udp4 srflx ::ffff:203.0.113.77:33136 related 10.0.2.100:1", ("203.0.113.77",)),
                          ("candidates srflx=203.0.113.77:33136", ("203.0.113.77",)),
                          ("candidates srflx=[2001:db8::77]:33136", ("2001:db8::77", "2001:DB8:0:0:0:0:0:77")),
                          ("udp6 srflx 2001:db8::77 related fe80::1", ("2001:db8::77",)),
                          ("a=candidate:1 1 udp 1694498815 2001:db8::77 33136 typ srflx raddr ::", ("2001:db8::77",))):
            rest = "\nto [2001:db8::7]:1 and [2001:db8::77a]:1 and 198.51.100.4:3478\n"
            log.write_text(line + "\nseen at " + " and ".join(own) + rest)
            self.assertEqual(1, self.run_scrub("--check-only").returncode, line)
            r = self.run_scrub(env=self.ENV)
            self.assertEqual(0, r.returncode, r.stderr)
            text = log.read_text()
            for value in own:
                self.assertIsNone(re.search(re.escape(value) + r"(?![0-9A-Za-z])", text), f"{line}: {text}")
            self.assertTrue(text.endswith(rest), f"the others stay: {text}")
            self.assertEqual(0, self.run_scrub("--check-only").returncode, line)

    def test_a_legs_other_files_hold_no_address_of_its_machine_either(self):
        # One log says what a STUN server saw, and the report beside it only names it.
        log = self.dir / "mobile" / "telemost-vp8channel" / "srv.log"
        report = self.dir / "mobile" / "gate-report.json"
        log.write_text("udp4 srflx 203.0.113.77:33136 related 10.0.2.100:54519\n")
        report.write_text('{"egress": "203.0.113.77", "to": "198.51.100.4"}')
        self.assertEqual(1, self.run_scrub("--check-only").returncode)
        self.assertEqual(0, self.run_scrub(env=self.ENV).returncode)
        self.assertEqual('{"egress": "<runner-address>", "to": "198.51.100.4"}', report.read_text())
        self.assertEqual(0, self.run_scrub("--check-only").returncode)

    def test_a_jitsi_leg_keeps_no_part_of_an_address(self):
        log = self.dir / "mobile" / "jitsi-datachannel" / "srv.log"
        log.parent.mkdir(parents=True, exist_ok=True)
        log.write_text("dial ::ffff:203.0.113.77, then [::ffff:203.0.113.77]:443, then 203.0.113.77:443 at 12:30:45.\n")
        self.assertEqual(0, self.run_scrub(env=self.ENV).returncode)
        self.assertEqual("dial <jitsi-address>, then [<jitsi-address>]:443, then <jitsi-address>:443 at 12:30:45.\n", log.read_text())

    def test_json_escaped_and_percent_encoded_forms_are_caught(self):
        report = self.dir / "mobile" / "gate-report.json"
        escaped = json.dumps(TELEMOST_URL)[1:-1].replace("&", "\\u0026")
        report.write_text('{"a": "%s", "b": "%s", "c": "%s"}' % (
            escaped, TELEMOST_URL.replace("/", "\\/"), "https%3A%2F%2Ftelemost.example.invalid%2Fj%2F" + TELEMOST_ID))
        self.assertEqual(0, self.run_scrub(env=self.ENV).returncode)
        text = report.read_text()
        self.assertNotIn(TELEMOST_ID, text)
        self.assertNotIn("from=fake", text)

    def test_what_may_not_be_uploaded_is_deleted(self):
        pair = self.dir / "mobile" / "telemost-vp8channel"
        (pair / "srv.yaml").write_text(f"room: {{ id: {TELEMOST_URL} }}\n")
        (self.dir / "olcrtc").write_bytes(b"\x7fELF fake binary")
        (pair / f"{WB_ROOM}.log").write_text("named after a room\n")
        (pair / "mobile-S0.log").write_text("fine\n")
        r = self.run_scrub(env=self.ENV)
        self.assertEqual(0, r.returncode, r.stderr)
        left = sorted(p.relative_to(self.dir).as_posix() for p in self.dir.rglob("*") if p.is_file())
        self.assertEqual(["mobile/telemost-vp8channel/mobile-S0.log"], left)
        self.assertNotIn(WB_ROOM, r.stdout + r.stderr)

    def test_the_check_fails_on_residue_and_never_prints_it(self):
        (self.dir / "gate-report.md").write_text(f"a {WB_ROOM} and a {SESSION_KEY} and {JITSI_ROOM} and {FAKE_JWT}\n")
        r = self.run_scrub("--check-only", env=self.ENV)
        self.assertEqual(1, r.returncode)
        self.assertIn("gate-report.md: 1 secret value(s), 1 key(s), 1 room name(s), 1 token(s) remain", r.stderr)
        for value in (WB_ROOM, SESSION_KEY, JITSI_ROOM, FAKE_JWT):
            self.assertNotIn(value, r.stdout + r.stderr)
        # Without the secrets in its env the check still sees the patterns.
        r = self.run_scrub("--check-only")
        self.assertEqual(1, r.returncode)
        self.assertIn("0 secret value(s), 1 key(s), 1 room name(s), 1 token(s)", r.stderr)

    def test_a_check_of_nothing_vouches_for_nothing(self):
        shutil.rmtree(self.dir)
        self.assertEqual(1, self.run_scrub("--check-only").returncode)
        self.assertEqual(0, self.run_scrub().returncode)

    def test_short_values_do_not_become_patterns(self):
        table = scrub.secret_table({"GATE_TELEMOST_ROOMS": "abc", "GATE_WBSTREAM_TOKEN": ""})
        self.assertEqual({}, table)

    def test_an_mtslink_room_its_event_and_its_owner_come_out_clean(self):
        env = {"GATE_MTSLINK_ROOMS": f"{MTS_ROOM},{MTS_SPARE}"}
        log = self.dir / "mobile" / "mtslink-vp8channel" / "mobile-S0.log"
        log.parent.mkdir(parents=True)
        log.write_text(f"joining {MTS_ROOM}\nevent {MTS_EVENT} of {MTS_OWNER}\nspare 400500600701 of 100200301\n")
        report = self.dir / "mobile" / "gate-report.json"
        report.write_text(json.dumps({"cells": [{"failures": [f"join {MTS_ROOM}: refused", f"owner {MTS_OWNER}"]}]}))
        r = self.run_scrub(env=env)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual("joining <room>\nevent <room> of <room>\nspare <room> of <room>\n", log.read_text())
        self.assertEqual({"cells": [{"failures": ["join <room>: refused", "owner <room>"]}]},
                         json.loads(report.read_text()))
        self.assertEqual(0, self.run_scrub("--check-only", env=env).returncode)

    def test_scrub_removes_dion_links(self):
        env = {"GATE_DION_ROOMS": f"{DION_ROOM},{DION_SPARE},bare-slug-one"}
        log = self.dir / "mobile" / "dion-vp8channel" / "mobile-S0.log"
        log.parent.mkdir(parents=True)
        log.write_text(f"joining {DION_ROOM}\nslug {DION_SLUG} and {DION_SLUG.upper()}\nscheme dion://{DION_SLUG}\n"
                       f"spare dion://zzz-yyy-xxx and https://DION.vc/event/ZZZ-YYY-XXX\nbare bare-slug-one\n")
        report = self.dir / "mobile" / "gate-report.json"
        report.write_text(json.dumps({"cells": [{"failures": [f"join {DION_ROOM}: refused", f"dion://{DION_SLUG}"]}]}))
        r = self.run_scrub(env=env)
        self.assertEqual(0, r.returncode, r.stderr)
        text = (log.read_text() + report.read_text()).lower()
        for value in (DION_SLUG, "zzz-yyy-xxx", "bare-slug-one", "dion.vc/event/"):
            self.assertNotIn(value, text)
        self.assertEqual(0, self.run_scrub("--check-only", env=env).returncode)
        # An entry that is only a bare slug scrubs the link built from it too.
        table = scrub.secret_table({"GATE_DION_ROOMS": "bare-slug-one"})
        for spelled in (b"dion://bare-slug-one", b"https://dion.vc/event/bare-slug-one"):
            self.assertEqual(b"<room>", table[spelled])

    def test_scrub_removes_ktalk_secrets(self):
        env = {"GATE_KTALK_ROOMS": f"{KTALK_ROOM},{KTALK_SPARE}"}
        log = self.dir / "ktalk" / "go-test.log"
        log.parent.mkdir(parents=True)
        log.write_text(
            f"joining {KTALK_ROOM}\nhost {KTALK_HOST} and ACME.ktalk.ru and {KTALK_HOST}/{KTALK_ID}\n"
            f"space {KTALK_LABEL} Acme\nroom {KTALK_ID} and {KTALK_ID.upper()} and mnopqrstuvwx\n"
            f"conference {KTALK_CONFERENCE}@conference.{KTALK_HOST}/srv00001\n"
            f"conference {KTALK_CONFERENCE.upper()}\n"
            f"wss://{KTALK_HOST}/ws?sessionToken={KTALK_TOKEN}&x=1\n"
            f"wss://{KTALK_HOST}/ws?sessionToken={KTALK_TOKEN}%2B%2F%3D\n"
            f"Authorization: Session {KTALK_TOKEN}\n")
        report = self.dir / "ktalk" / "gate-report.json"
        report.write_text(json.dumps({"cells": [{"failures": [f"join {KTALK_ROOM}: refused",
                                                               f"sessionToken={KTALK_TOKEN}+/=",
                                                               f"Authorization: Session {KTALK_TOKEN}"]}]}))
        r = self.run_scrub(env=env)
        self.assertEqual(0, r.returncode, r.stderr)
        text = (log.read_text() + report.read_text()).lower()
        for value in (KTALK_ID, "mnopqrstuvwx", KTALK_HOST, KTALK_LABEL, "0123456789abcdef", "tok-", "ktalk.ru"):
            self.assertNotIn(value, text)
        # Only the secrets went: the shape of the line stays readable.
        self.assertIn("srv00001", text)
        self.assertIn("sessiontoken=<token>", text)
        self.assertIn("authorization: session <token>", text)
        self.assertEqual(0, self.run_scrub("--check-only", env=env).returncode)
        # The patterns hold without any entry: a token and a conference id are never an artifact's.
        bare = self.dir / "bare.log"
        bare.write_text(f"sessionToken={KTALK_TOKEN} Authorization: Session {KTALK_TOKEN} {KTALK_CONFERENCE}\n")
        self.assertEqual(1, self.run_scrub("--check-only", env={}).returncode)
        self.assertEqual(0, self.run_scrub(env={}).returncode)
        self.assertEqual("sessionToken=<token> Authorization: Session <token> <conference>\n", bare.read_text())
        # The literal forms, from the table: the link, the host and the label each have a spelling.
        table = scrub.secret_table(env)
        for spelled in (KTALK_ROOM, f"{KTALK_HOST}/{KTALK_ID}", KTALK_ID, KTALK_HOST, KTALK_LABEL):
            self.assertIn(spelled.encode(), table, spelled)

    def test_scrub_removes_vkteams_links(self):
        env = {"GATE_VKTEAMS_ROOMS": f"{VKTEAMS_ROOM},{VKTEAMS_SPARE}/"}
        log = self.dir / "vkteams" / "go-test.log"
        log.parent.mkdir(parents=True)
        log.write_text(
            f"joining {VKTEAMS_ROOM}\nhash {VKTEAMS_HASH} and {VKTEAMS_HASH.lower()} and {VKTEAMS_HASH.upper()}\n"
            f"bare calls.myteam.mail.ru/join/{VKTEAMS_HASH}\n"
            "enc https%3A%2F%2Fcalls.myteam.mail.ru%2Fjoin%2FFakeVkTeamsHash0001\n"
            "page https://myteam.mail.ru/webim/vkcalls.html?saas=1&call_id=FakeVkTeamsHash0002\n")
        report = self.dir / "vkteams" / "gate-report.json"
        report.write_text(json.dumps({"cells": [{"failures": [f"join {VKTEAMS_ROOM}: refused"]}]}).replace("/", "\\/"))
        r = self.run_scrub(env=env)
        self.assertEqual(0, r.returncode, r.stderr)
        text = (log.read_text() + report.read_text()).lower()
        for value in (VKTEAMS_HASH, "FakeVkTeamsHash0002"):
            self.assertNotIn(value.lower(), text)
        self.assertIn("joining <room>", text)
        self.assertEqual(0, self.run_scrub("--check-only", env=env).returncode)
        (self.dir / "left.log").write_text(f"{VKTEAMS_HASH}\n")
        r = self.run_scrub("--check-only", env=env)
        self.assertEqual(1, r.returncode)
        self.assertNotIn(VKTEAMS_HASH, r.stdout + r.stderr)

    def test_scrub_removes_every_form_of_a_bitrix24_portal_and_session(self):
        session_forms = (B24_SESSION, B24_UIDH, B24_LOGIN, "made@example.com", B24_NOTE, "mk%2Bab%2Fcd%3Def",
                         "mk%2bab%2fcd%3def", "made%2540example.com")
        link_forms = (B24_ROOM, B24_ROOM.lower(), B24_HOST, "ACME-Fake.Bitrix24.RU", B24_LABEL, "Acme-Fake",
                      B24_ALIAS, B24_ALIAS.lower(), "WxYz5678", f"{B24_HOST}/{B24_ALIAS}",
                      "https%3A%2F%2Facme-fake.bitrix24.ru%2Fvideo%2FAbCd1234", "/video/AbCd1234")
        log = self.dir / "bitrix24" / "go-test.log"
        log.parent.mkdir(parents=True)
        log.write_text("".join(f"saw {value} here\n" for value in link_forms + session_forms)
                       + "cell engine-linux/bitrix24/datachannel/rust/S0 passed, lang ru\n")
        report = self.dir / "bitrix24" / "gate-report.json"
        report.write_text(json.dumps({"cells": [{"failures": [f"join {B24_ROOM}: refused", f"session {B24_SESSION}",
                                                               f"cookie {B24_NOTE}"]}]}).replace("/", "\\/"))
        r = self.run_scrub(env=B24_SECRETS)
        self.assertEqual(0, r.returncode, r.stderr)
        text = (log.read_text() + report.read_text()).lower()
        for value in link_forms + session_forms + ("acme-fake", "abcd1234", "made", "mk+ab", "uidh=made"):
            self.assertNotIn(value.lower(), text, value)
        # Only the secrets went: the carrier's name and a short cookie's value stay.
        self.assertIn("engine-linux/bitrix24/datachannel/rust/s0 passed, lang ru", text)
        for placeholder in ("<room>", "<bitrix24-host>", "<session>", "<cookie>"):
            self.assertIn(placeholder, text)
        self.assertEqual(0, self.run_scrub("--check-only", env=B24_SECRETS).returncode)
        (self.dir / "left.log").write_text(f"{B24_UIDH}\n")
        r = self.run_scrub("--check-only", env=B24_SECRETS)
        self.assertEqual(1, r.returncode)
        self.assertNotIn(B24_UIDH, r.stdout + r.stderr)

    def test_the_bitrix24_table_holds_an_alias_and_a_label_as_short_as_the_service_makes_them(self):
        table = scrub.secret_table({"GATE_BITRIX24_ROOMS": "https://abc.bitrix24.ru/video/wxyz"})
        self.assertEqual(b"<room>", table[b"wxyz"])
        self.assertEqual(b"<bitrix24-host>", table[b"abc"])
        self.assertEqual(b"<bitrix24-host>", table[b"abc.bitrix24.ru"])

    def test_only_an_mtslink_entry_has_an_owner(self):
        # The segment before another pool's id is a word of its path
        # (/call/join/<id>), which would leave the logs as a row of <room>.
        link = "https://rooms.example.invalid/owner-part/room-part"
        for name in ("GATE_TELEMOST_ROOMS", "GATE_WBSTREAM_ROOMS", "GATE_VKCALLS_ROOMS", "GATE_JITSI_HOSTS"):
            table = scrub.secret_table({name: link})
            self.assertIn(b"room-part", table, name)
            self.assertNotIn(b"owner-part", table, name)
        table = scrub.secret_table({"GATE_MTSLINK_ROOMS": link})
        self.assertEqual((b"<room>", b"<room>"), (table[b"room-part"], table[b"owner-part"]))
        # An owner too short to mask is no pattern: gate-resolve.sh check refuses the entry.
        self.assertNotIn(b"12345", scrub.secret_table({"GATE_MTSLINK_ROOMS": f"https://h.invalid/j/12345/{MTS_EVENT}"}))


# Issues of the engine's known list, as its report names them.
ISSUE9 = "https://github.com/ghostlane-project/olcrtc/issues/9"
ISSUE11 = "https://github.com/ghostlane-project/olcrtc/issues/11"
ISSUE15 = "https://github.com/ghostlane-project/olcrtc/issues/15"


def cell(provider, client, transport, scenario, status="pass", known=None):
    c = {
        "id": f"engine-linux/{provider}/{transport}/{client}/{scenario}", "platform": "engine-linux",
        "provider": provider, "transport": transport, "client": client, "scenario": scenario, "status": status,
        "metrics": {}, "thresholds": {}, "failures": [] if status == "pass" else ["something failed"],
        "duration_s": 1,
    }
    if known is not None:
        c["known"] = known
    return c


def report(cells, executed=None, commit=PIN_SHA, target="local", started="2026-01-02T03:04:05Z", duration=100):
    passed = sum(1 for c in cells if c["status"] == "pass")
    return {
        "schema": 1, "engine_commit": commit, "engine_ref": PIN_VERSION, "app_version": "1.0.999", "target": target,
        "runner": "Linux/fake", "started_at": started, "duration_s": duration, "planned": len(cells),
        "executed": len(cells) if executed is None else executed, "passed": passed, "failed": len(cells) - passed,
        "failed_known": sum(1 for c in cells if c["status"] != "pass" and c.get("known")), "cells": cells,
    }


class Merge(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.legs = self.root / "legs"

    def tearDown(self):
        self.tmp.cleanup()

    def part(self, provider, client, plan=None, rep=None):
        # What the verdict's download makes of the legs' artifacts (gate.yml):
        # merged into one directory, each under its provider.
        d = self.legs / provider / client
        d.mkdir(parents=True, exist_ok=True)
        if plan is not None:
            (d / "plan.txt").write_text("".join(f"{line}\n" for line in plan))
        if rep is not None:
            (d / "gate-report.json").write_text(rep if isinstance(rep, str) else json.dumps(rep))

    def merged(self, providers="jitsi,telemost,wbstream"):
        out = self.root / "gate-report.json"
        with redirect_stdout(StringIO()):
            code = merge.main(["merge", "--report-name", "gate-report.json", "--legs-dir", str(self.legs),
                               "--providers", providers, "--expect-commit", PIN_SHA, "--engine-ref", PIN_VERSION,
                               "--app-version", "1.0.999", "--mode", "release", "--out", str(out)])
        self.assertEqual(0, code)
        return json.loads(out.read_text())

    def by_id(self, rep):
        return {c["id"]: c for c in rep["cells"]}

    def full_leg(self, provider, transport):
        for client, scenarios in (("cli", ["S0"]), ("mobile", ["S0", "S1"])):
            cells = [cell(provider, client, transport, s) for s in scenarios]
            self.part(provider, client, [c["id"] for c in cells], report(cells, duration=50 if client == "cli" else 70))

    def test_three_whole_legs_merge_into_one_report(self):
        self.full_leg("jitsi", "datachannel")
        self.full_leg("telemost", "vp8channel")
        self.full_leg("wbstream", "vp8channel")
        rep = self.merged()
        self.assertEqual((9, 9, 9, 0), (rep["planned"], rep["executed"], rep["passed"], rep["failed"]))
        self.assertEqual(1, rep["schema"])
        self.assertEqual("local", rep["target"])
        self.assertEqual(PIN_SHA, rep["engine_commit"])
        self.assertEqual(120, rep["duration_s"])
        self.assertEqual(6, len(rep["legs"]))
        self.assertEqual(sorted(c["id"] for c in rep["cells"]), [c["id"] for c in rep["cells"]])
        self.assertEqual({"lean"}, {leg["build"] for leg in rep["legs"] if leg["client"] == "mobile"})
        green = self.root / "green.json"
        green.write_text(json.dumps(rep))
        with redirect_stdout(StringIO()):
            code = merge.main(["decide", "--report", str(green), "--unit-result", "success",
                               "--suite-result", "success", "--rust-client", "", "--step", "merge=success"])
        self.assertEqual(0, code)

    def test_a_one_provider_run_is_found_like_a_full_one(self):
        # A manual run for one provider uploads one artifact. Unmerged,
        # download-artifact would have put it straight into legs/ and this
        # green leg would have merged as two "never planned" failures.
        self.full_leg("telemost", "vp8channel")
        rep = self.merged(providers="telemost")
        self.assertEqual((3, 3, 3, 0), (rep["planned"], rep["executed"], rep["passed"], rep["failed"]))
        self.assertEqual(["present", "present"], [leg["report"] for leg in rep["legs"]])

    def test_a_missing_leg_becomes_did_not_run_cells(self):
        self.full_leg("jitsi", "datachannel")
        self.full_leg("telemost", "vp8channel")
        # wbstream: the plans were uploaded, the runs wrote nothing (timeout, crash, missing token).
        self.part("wbstream", "cli", ["engine-linux/wbstream/vp8channel/cli/S0"])
        self.part("wbstream", "mobile", ["engine-linux/wbstream/vp8channel/mobile/S0", "engine-linux/wbstream/vp8channel/mobile/S1"])
        rep = self.merged()
        cells = self.by_id(rep)
        lost = cells["engine-linux/wbstream/vp8channel/mobile/S1"]
        self.assertEqual("fail", lost["status"])
        self.assertTrue(lost["failures"][0].startswith("did not run: the wbstream/mobile run wrote no report"), lost)
        self.assertEqual((9, 6, 6, 3), (rep["planned"], rep["executed"], rep["passed"], rep["failed"]))
        self.assertEqual("missing", [leg for leg in rep["legs"] if leg["provider"] == "wbstream"][0]["report"])

    def test_a_leg_that_left_nothing_fails_as_a_marker_cell(self):
        self.full_leg("jitsi", "datachannel")
        rep = self.merged(providers="jitsi,telemost")
        marker = self.by_id(rep)["engine-linux/telemost/*/cli/*"]
        self.assertEqual("fail", marker["status"])
        self.assertIn("left neither a plan nor a report", marker["failures"][0])
        self.assertEqual(2, rep["failed"])
        self.assertLess(rep["executed"], rep["planned"])

    def test_a_planned_cell_the_report_does_not_carry_did_not_run(self):
        kept = cell("jitsi", "cli", "datachannel", "S0")
        self.part("jitsi", "cli", [kept["id"], "engine-linux/jitsi/datachannel/cli/S6"], report([kept]))
        self.part("jitsi", "mobile", ["engine-linux/jitsi/datachannel/mobile/S0"],
                  report([cell("jitsi", "mobile", "datachannel", "S0")]))
        rep = self.merged(providers="jitsi")
        lost = self.by_id(rep)["engine-linux/jitsi/datachannel/cli/S6"]
        self.assertEqual(["did not run: not in the jitsi/cli report"], lost["failures"])
        self.assertEqual((3, 2, 1), (rep["planned"], rep["executed"], rep["failed"]))

    def test_a_report_for_another_engine_or_target_is_rejected(self):
        c = cell("jitsi", "cli", "datachannel", "S0")
        self.part("jitsi", "cli", [c["id"]], report([c], commit="f" * 40))
        m = cell("jitsi", "mobile", "datachannel", "S0")
        self.part("jitsi", "mobile", [m["id"]], report([m], target="link"))
        rep = self.merged(providers="jitsi")
        cells = self.by_id(rep)
        self.assertIn("rejected (it names another engine commit)", cells[c["id"]]["failures"][0])
        self.assertIn("rejected (target 'link', not local)", cells[m["id"]]["failures"][0])
        self.assertEqual((2, 0, 0, 2), (rep["planned"], rep["executed"], rep["passed"], rep["failed"]))

    def test_repeated_or_foreign_cells_reject_the_report(self):
        c = cell("jitsi", "cli", "datachannel", "S0")
        self.part("jitsi", "cli", [c["id"]], report([c, dict(c)]))
        foreign = cell("jitsi", "cli", "datachannel", "S1")
        self.part("jitsi", "mobile", [], report([foreign]))
        self.part("jitsi", "mobile", ["engine-linux/jitsi/datachannel/mobile/S0"])
        rep = self.merged(providers="jitsi")
        legs = {leg["client"]: leg for leg in rep["legs"]}
        self.assertEqual(("rejected", "a cell is listed twice"), (legs["cli"]["report"], legs["cli"]["reason"]))
        self.assertEqual("a cell belongs to another leg or flavour", legs["mobile"]["reason"])
        self.assertNotIn(foreign["id"], self.by_id(rep))
        self.assertEqual(0, rep["passed"])

    def test_a_report_that_is_not_json_is_rejected(self):
        self.part("jitsi", "cli", ["engine-linux/jitsi/datachannel/cli/S0"], "{not json")
        rep = self.merged(providers="jitsi")
        self.assertIn("rejected (it is not JSON)", self.by_id(rep)["engine-linux/jitsi/datachannel/cli/S0"]["failures"][0])

    def decided(self, rep):
        path = self.root / "decide.json"
        path.write_text(json.dumps(rep))
        buf = StringIO()
        with redirect_stdout(buf):
            code = merge.main(["decide", "--report", str(path), "--unit-result", "success",
                               "--suite-result", "success", "--rust-client", "", "--step", "merge=success"])
        return code, buf.getvalue()

    def test_known_failures_are_kept_counted_per_leg_and_summed_and_fail_no_verdict(self):
        cli = [cell("jitsi", "cli", "seichannel", "S0", "fail", known=ISSUE9), cell("jitsi", "cli", "datachannel", "S0")]
        mobile = [cell("jitsi", "mobile", "seichannel", "S0", known=ISSUE9),
                  cell("jitsi", "mobile", "datachannel", "S2", "fail", known=ISSUE15),
                  cell("jitsi", "mobile", "datachannel", "S0")]
        self.part("jitsi", "cli", [c["id"] for c in cli], report(cli))
        self.part("jitsi", "mobile", [c["id"] for c in mobile], report(mobile))
        self.full_leg("telemost", "vp8channel")
        rep = self.merged(providers="jitsi,telemost")
        known = {f"{leg['provider']}/{leg['client']}": leg["failed_known"] for leg in rep["legs"]}
        self.assertEqual({"jitsi/cli": 1, "jitsi/mobile": 1, "telemost/cli": 0, "telemost/mobile": 0}, known)
        self.assertEqual((8, 2, 2), (rep["planned"], rep["failed"], rep["failed_known"]))
        self.assertEqual(rep["failed_known"], sum(known.values()))
        cells = self.by_id(rep)
        self.assertEqual(ISSUE15, cells["engine-linux/jitsi/datachannel/mobile/S2"]["known"])
        self.assertEqual(ISSUE9, cells["engine-linux/jitsi/seichannel/mobile/S0"]["known"], "a known cell that passed")
        self.assertNotIn("known", cells["engine-linux/jitsi/datachannel/cli/S0"])
        code, out = self.decided(rep)
        self.assertEqual(0, code, out)
        self.assertIn("the gate passed (2 known failure(s), tracked by issues)", out)

    def test_a_failure_off_the_known_list_still_fails_the_verdict(self):
        cli = [cell("jitsi", "cli", "seichannel", "S0", "fail", known=ISSUE9), cell("jitsi", "cli", "datachannel", "S0", "fail")]
        mobile = [cell("jitsi", "mobile", "datachannel", "S2", "fail", known=ISSUE15)]
        self.part("jitsi", "cli", [c["id"] for c in cli], report(cli))
        self.part("jitsi", "mobile", [c["id"] for c in mobile], report(mobile))
        rep = self.merged(providers="jitsi")
        self.assertEqual((3, 2), (rep["failed"], rep["failed_known"]))
        code, out = self.decided(rep)
        self.assertEqual(1, code)
        self.assertIn("::error title=Release gate::3 of 3 cells failed (2 known, tracked by issues)", out)

    def test_a_cell_the_merge_fails_is_never_known(self):
        # Both lost cells are on the engine's list (jitsi/datachannel/*/S6 and
        # jitsi/datachannel/mobile/S2), and the mobile report marks its other
        # cell known; but the cli run wrote no report and the mobile report
        # lost S2, so the merge fails both as not run, and never as known.
        self.part("jitsi", "cli", ["engine-linux/jitsi/datachannel/cli/S6"])
        kept = cell("jitsi", "mobile", "datachannel", "S5", "fail", known=ISSUE11)
        self.part("jitsi", "mobile", [kept["id"], "engine-linux/jitsi/datachannel/mobile/S2"], report([kept]))
        rep = self.merged(providers="jitsi")
        cells = self.by_id(rep)
        for cell_id in ("engine-linux/jitsi/datachannel/cli/S6", "engine-linux/jitsi/datachannel/mobile/S2"):
            self.assertTrue(cells[cell_id]["failures"][0].startswith("did not run"), cells[cell_id])
            self.assertNotIn("known", cells[cell_id])
        self.assertEqual((3, 1), (rep["failed"], rep["failed_known"]))
        self.assertEqual([0, 1], [leg["failed_known"] for leg in rep["legs"]])
        code, out = self.decided(rep)
        self.assertEqual(1, code)
        self.assertIn("3 of 3 cells failed (1 known, tracked by issues)", out)
        self.assertIn("2 of 3 planned cells did not run", out)

    def test_a_known_issue_that_is_not_text_rejects_the_report(self):
        c = cell("jitsi", "cli", "datachannel", "S0", "fail", known=9)
        self.part("jitsi", "cli", [c["id"]], report([c]))
        rep = self.merged(providers="jitsi")
        leg = rep["legs"][0]
        self.assertEqual(("rejected", "a cell's known issue is not text"), (leg["report"], leg["reason"]))
        self.assertNotIn("known", self.by_id(rep)[c["id"]])
        self.assertEqual(0, rep["failed_known"])

    def test_the_skipped_stub_says_why_and_is_no_baseline(self):
        out_json, out_md = self.root / "s.json", self.root / "s.md"
        with redirect_stdout(StringIO()):
            code = merge.main(["skipped", "--reason", "the relay <is> down\ntoday", "--engine-commit", PIN_SHA,
                               "--engine-ref", PIN_VERSION, "--app-version", "1.0.999",
                               "--run-url", "https://example.invalid/run",
                               "--out-json", str(out_json), "--out-md", str(out_md)])
            decided = merge.main(["decide", "--report", str(out_json), "--skip", "true", "--step", "upload=success"])
        self.assertEqual(0, code)
        rep = json.loads(out_json.read_text())
        self.assertEqual((1, True, "local", 0, []), (rep["schema"], rep["skipped"], rep["target"], rep["planned"], rep["cells"]))
        self.assertEqual("the relay <is> down today", rep["reason"])
        md = out_md.read_text()
        self.assertIn("Gate skipped by request", md)
        self.assertIn("the relay &lt;is&gt; down today", md)
        self.assertEqual(0, decided)

    def test_the_header_lists_the_legs_and_a_limited_run(self):
        self.full_leg("jitsi", "datachannel")
        path = self.root / "m.json"
        path.write_text(json.dumps(self.merged(providers="jitsi")))
        buf = StringIO()
        with redirect_stdout(buf):
            merge.main(["header", "--report", str(path), "--limited", "true", "--providers", "jitsi",
                        "--on-proofkit", "true", "--ahead-by", "3", "--unit-result", "success", "--suite-result", "success"])
        text = buf.getvalue()
        self.assertIn("| `jitsi/mobile` | lean | 2 | present | 2 | 0 |", text)
        self.assertIn("**Limited run**: providers `jitsi`", text)
        self.assertIn("which is 3 commit(s) ahead", text)


    def test_the_header_counts_known_failures_in_the_failed_column(self):
        cli = [cell("jitsi", "cli", "seichannel", "S0", "fail", known=ISSUE9), cell("jitsi", "cli", "datachannel", "S0")]
        self.part("jitsi", "cli", [c["id"] for c in cli], report(cli))
        self.part("jitsi", "mobile", ["engine-linux/jitsi/datachannel/mobile/S0"],
                  report([cell("jitsi", "mobile", "datachannel", "S0", "fail")]))
        path = self.root / "m.json"
        path.write_text(json.dumps(self.merged(providers="jitsi")))
        buf = StringIO()
        with redirect_stdout(buf):
            merge.main(["header", "--report", str(path)])
        text = buf.getvalue()
        self.assertIn("| `jitsi/cli` | default | 2 | present | 1 | 1 (1 known) |", text)
        self.assertIn("| `jitsi/mobile` | lean | 1 | present | 0 | 1 |", text)


class Decide(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name) / "r.json"

    def tearDown(self):
        self.tmp.cleanup()

    def decide(self, rep, *extra, unit="success", suite="success"):
        self.path.write_text(json.dumps(rep))
        return subprocess.run(["python3", str(HERE / "gate-merge-reports.py"), "decide", "--report", str(self.path),
                               "--unit-result", unit, "--suite-result", suite, "--rust-client", "",
                               "--step", "merge=success", *extra],
                              capture_output=True, text=True, timeout=60)

    def test_every_reason_is_listed(self):
        rep = report([cell("jitsi", "cli", "datachannel", "S0"), cell("jitsi", "cli", "datachannel", "S6", "fail")], executed=1)
        r = self.decide(rep, "--step", "leak check=failure", unit="failure", suite="cancelled")
        self.assertEqual(1, r.returncode)
        for reason in ("engine unit tests: failure", "suite legs: cancelled", "1 of 2 cells failed",
                       "1 of 2 planned cells did not run", "step 'leak check': failure"):
            self.assertIn(reason, r.stdout)

    def test_green_is_green_and_a_regression_fails_only_at_fail(self):
        rep = report([cell("jitsi", "cli", "datachannel", "S0")])
        self.assertEqual(0, self.decide(rep, "--regression", "true", "--severity", "warn").returncode)
        r = self.decide(rep, "--regression", "true", "--severity", "fail")
        self.assertEqual(1, r.returncode)
        self.assertIn("regression", r.stdout)

    def test_known_failures_alone_do_not_fail_the_gate(self):
        rep = report([cell("jitsi", "cli", "seichannel", "S0", "fail", known=ISSUE9),
                      cell("jitsi", "mobile", "datachannel", "S2", "fail", known=ISSUE15),
                      cell("jitsi", "cli", "datachannel", "S0")])
        r = self.decide(rep)
        self.assertEqual(0, r.returncode, r.stdout)
        self.assertIn("the gate passed (2 known failure(s), tracked by issues)", r.stdout)

    def test_an_unknown_failure_fails_the_gate_and_says_how_many_are_known(self):
        rep = report([cell("jitsi", "cli", "seichannel", "S0", "fail", known=ISSUE9),
                      cell("jitsi", "mobile", "datachannel", "S2", "fail", known=ISSUE15),
                      cell("jitsi", "mobile", "datachannel", "S3", "fail"), cell("jitsi", "cli", "datachannel", "S0")])
        r = self.decide(rep)
        self.assertEqual(1, r.returncode)
        self.assertIn("3 of 4 cells failed (2 known, tracked by issues)", r.stdout)

    def test_a_report_without_the_known_count_reads_every_failure_as_one(self):
        rep = report([cell("jitsi", "cli", "seichannel", "S0", "fail", known=ISSUE9)])
        del rep["failed_known"]
        r = self.decide(rep)
        self.assertEqual(1, r.returncode)
        self.assertIn("::error title=Release gate::1 of 1 cells failed\n", r.stdout)

    def test_nothing_planned_is_not_a_pass(self):
        self.assertEqual(1, self.decide(report([])).returncode)

    def test_a_skip_needs_a_report_that_says_so(self):
        r = self.decide(report([cell("jitsi", "cli", "datachannel", "S0")]), "--skip", "true")
        self.assertEqual(1, r.returncode)
        self.assertIn("does not say it was skipped", r.stdout)


class PreviousReport(unittest.TestCase):
    def setUp(self):
        self.box = Sandbox()
        self.out = self.box.root / "previous.json"

    def tearDown(self):
        self.box.close()

    def release(self, tag, body=None, draft=False, asset="gate-report.json"):
        rid = abs(hash(tag)) % 100000
        assets = [{"name": "Ghostlane-fake.apk", "url": f"/assets/{rid}0"}]
        if body is not None:
            assets.append({"name": asset, "url": f"/assets/{rid}"})
        return {"tag_name": tag, "draft": draft, "assets": assets}, (f"/assets/{rid}", body)

    def previous(self, releases, bodies, current=""):
        with FakeGitHub({}) as gh:
            for rel in releases:
                for a in rel["assets"]:
                    a["url"] = gh.url + a["url"]
            gh.routes["/repos/fake-owner/fake-app/releases?per_page=100&page=1"] = (200, releases)
            for path, body in bodies:
                if body is not None:
                    gh.routes[path] = (200, json.dumps(body).encode())
            return self.box.run("gate-previous-report.sh", str(self.out), current,
                                env=self.box.env(gh.url, GH_REPO="fake-owner/fake-app"))

    def test_the_newest_comparable_release_report_is_the_baseline(self):
        good = report([cell("jitsi", "cli", "datachannel", "S0")])
        entries = [
            self.release("v1.0.12", good),                                  # the current tag: never itself
            self.release("v1.0.11", {"schema": 1, "skipped": True, "target": "local", "planned": 0}),
            self.release("v1.0.10", report([cell("jitsi", "cli", "datachannel", "S0")], target="link")),
            self.release("v1.0.9", good),
            self.release("v1.0.8", report([cell("jitsi", "cli", "datachannel", "S1")])),
            self.release("nightly", good),
            self.release("ios-cores-fake-b1", good),
            self.release("v1.0.13", good, draft=True),
        ]
        r = self.previous([e[0] for e in entries], [e[1] for e in entries], current="v1.0.12")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual("previous_tag=v1.0.9", r.stdout.strip())
        self.assertEqual(good, json.loads(self.out.read_text()))

    def test_no_report_or_no_listing_is_nothing_and_never_a_failure(self):
        r = self.previous([self.release("v1.0.1")[0]], [])
        self.assertEqual((0, "previous_tag="), (r.returncode, r.stdout.strip()))
        self.assertEqual("", self.out.read_text())
        r = self.box.run("gate-previous-report.sh", str(self.out), env=self.box.env("http://127.0.0.1:9", GH_REPO="fake-owner/fake-app"))
        self.assertEqual((0, "previous_tag="), (r.returncode, r.stdout.strip()))


class Wiring(unittest.TestCase):
    """What the workflows promise, read off their text."""

    workflows = REPO / ".github" / "workflows"
    OWNER = {"GATE_TELEMOST_ROOMS": "telemost", "GATE_WBSTREAM_ROOMS": "wbstream",
             "GATE_WBSTREAM_TOKEN": "wbstream", "GATE_VKCALLS_ROOMS": "vkcalls",
             "GATE_MTSLINK_ROOMS": "mtslink"}
    # The secrets of the live Rust legs the release gate walks: no suite leg holds them.
    LIVE_RELEASE = ("GATE_DION_ROOMS", "GATE_KTALK_ROOMS", "GATE_VKTEAMS_ROOMS", "GATE_BITRIX24_ROOMS",
                    "GATE_BITRIX24_SESSION", "GATE_BITRIX24_GUESTS")
    # The steps of a suite leg that hold its secrets.
    HOLDERS = ("Mask the leg's secrets", "Check the leg's secrets", "Run the cli flavour (default build)",
               "Run the mobile flavour (lean build)", "Scrub the leg's artifacts")
    ENGINE_NAMES = r"-olcrtc\.gate|OLCRTC_GATE_|olcrtc_lean|cmd/gate-report"

    def read(self, name):
        return (self.workflows / name).read_text()

    def step(self, workflow, name):
        """One step's text, up to the next step or job."""
        text = self.read(workflow)
        rest = text[text.index(f"- name: {name}\n"):]
        end = re.search(r"\n(?:      - name: |  [A-Za-z0-9_-]+:\n)", rest)
        return rest[:end.start()] if end else rest

    def test_other_peoples_images_never_run_beside_a_secret(self):
        text = self.read("panels.yml")
        lab, rest = text.split("\n  lab:\n", 1)[1].split("\n  proofkit:\n", 1)
        proofkit = re.split(r"\n  [a-z_]+:\n", rest, maxsplit=1)[0]
        self.assertIn("scripts/panels/lab.py", lab)
        self.assertEqual(1, text.count("secrets."))
        self.assertIn("LIST: ${{ secrets.PANELS_PROOFKIT_LIST }}\n", proofkit)
        self.assertNotIn("lab.py", proofkit)
        self.assertNotRegex(proofkit, "docker|--stacktrace")
        self.assertIn("\npermissions:\n  contents: read\n\n", text)

    def test_gate_hands_a_secret_only_to_its_own_providers_leg(self):
        gate = self.read("gate.yml")
        # The Rust client's live call hands three of them on, by their own names,
        # and nothing else of gate.yml reads one without the leg's provider.
        live, panels = gate.split("\n  rust_live:\n", 1)[1].split("\n  verdict:\n", 1)[0].split("\n  panels:\n", 1)
        self.assertEqual(["PANELS_PROOFKIT_LIST: ${{ secrets.PANELS_PROOFKIT_LIST }}"],
                         [line.strip() for line in panels.splitlines() if "secrets." in line])
        handed = re.findall(r"^      (GATE_[A-Z0-9_]+): \$\{\{ secrets\.(GATE_[A-Z0-9_]+) \}\}$", live, re.M)
        # The live legs of DION, Kontur Talk, VK Teams and Bitrix24 are on in the release gate; the others stay held.
        self.assertEqual([(name, name) for name in self.LIVE_RELEASE], handed)
        self.assertEqual(len(self.LIVE_RELEASE), live.count("secrets."))
        self.assertIn("providers: dion,ktalk,vkteams,bitrix24\n", live)
        self.assertIn("--providers dion,ktalk,vkteams,bitrix24\n", gate)
        uses = [line.strip() for line in gate.replace(live, "").replace(panels, "").splitlines() if "secrets." in line]
        self.assertTrue(uses)
        for line in uses:
            m = re.fullmatch(r"(GATE_[A-Z_]+): \$\{\{ matrix\.provider == '([a-z]+)' && secrets\.(GATE_[A-Z_]+) \|\| '' \}\}", line)
            self.assertIsNotNone(m, line)
            self.assertEqual(m.group(1), m.group(3), line)
            self.assertEqual(self.OWNER[m.group(1)], m.group(2), line)

    def test_every_step_that_holds_a_legs_secrets_holds_them_all(self):
        # A step short of one runs, masks or scrubs without it, and the scrub
        # is what keeps a room out of an artifact anyone can download. The
        # caller hands over the same names, one by one.
        names = sorted(self.OWNER)
        gate = self.read("gate.yml")
        for name in self.HOLDERS:
            held = re.findall(r"^          (GATE_[A-Z_]+): .*secrets\.", self.step("gate.yml", name), re.M)
            self.assertEqual(names, sorted(held), name)
        live = gate.split("\n  rust_live:\n", 1)[1].split("\n  verdict:\n", 1)[0]
        self.assertEqual(len(self.HOLDERS) * len(names), gate.replace(live, "").count("secrets."))
        # The live Rust legs' secrets are theirs alone: declared and handed on, held by no suite leg.
        passed_on = sorted(names + list(self.LIVE_RELEASE))
        declared = gate.split("\n    secrets:\n", 1)[1].split("\n  workflow_dispatch:\n", 1)[0]
        self.assertEqual(passed_on, sorted(re.findall(r"^      (GATE_[A-Z0-9_]+):\n        required: false$", declared, re.M)))
        handed = re.findall(r"^      (GATE_[A-Z0-9_]+): \$\{\{ secrets\.(GATE_[A-Z0-9_]+) \}\}$", self.read("release.yml"), re.M)
        self.assertEqual([(name, name) for name in passed_on], sorted(handed))

    def test_the_verdict_finds_every_leg_in_one_layout_however_many_uploaded(self):
        # download-artifact extracts a pattern that matches one artifact
        # straight into its path and several into path/<artifact>/. Merged, with
        # every artifact rooted at gate-artifacts so it carries its provider's
        # directory, the merge's legs/<provider>/<client>/ holds for any count.
        download = self.step("gate.yml", "Download the legs")
        self.assertIn("pattern: gate-leg-*", download)
        self.assertIn("merge-multiple: true", download)
        upload = self.step("gate.yml", "Upload the leg's plans, reports and logs")
        paths = re.findall(r"^ +(gate-artifacts/\S*)$", upload, re.M)
        self.assertEqual(4, len(paths), upload)
        self.assertTrue(all(p.startswith("gate-artifacts/**/") for p in paths), paths)
        self.assertEqual("{provider}", merge.PART_DIR)
        # What is uploaded is what was scrubbed: the same root.
        self.assertIn("GATE_ARTIFACTS: ${{ github.workspace }}/gate-artifacts\n", self.read("gate.yml"))
        self.assertIn('gate-scrub.py "$GATE_ARTIFACTS"', self.step("gate.yml", "Scrub the leg's artifacts"))

    def test_every_provider_is_named_wherever_providers_are_listed(self):
        # One list, gate-resolve.sh's: a provider added there and missing from
        # a list a person or a script reads is a leg that fails or a doc that
        # lies. (salutejazz joined as the fourth, vkcalls as the fifth, mtslink
        # as the sixth.) wbstream stays in every such list: it is left out of
        # the default legs, not of what a manual run may name.
        resolve = (HERE / "gate-resolve.sh").read_text()
        providers = re.search(r"^readonly PROVIDERS=\(([^)]*)\)$", resolve, re.M).group(1).split()
        self.assertEqual(PROVIDERS, providers)
        run = (HERE / "gate-run.sh").read_text()
        accepted = re.search(r"^ +([a-z| ]+)\) ;;\n +\*\) die \"GATE_PROVIDER must be", run, re.M).group(1)
        self.assertEqual(providers, [p.strip() for p in accepted.split("|")])
        described = re.search(r"description: Providers, comma-separated \(([^)]*)\)", self.read("gate.yml")).group(1)
        self.assertEqual(providers, [p.strip() for p in described.split(",")])
        doc = (REPO / "docs" / "dev" / "release-gate.md").read_text()
        for p in providers:
            self.assertIn(f"`{p}`", doc, p)
            self.assertIn(p, resolve.split("check() {", 1)[1], f"gate-resolve.sh check has no arm for {p}")

    def test_gate_leaves_the_engine_names_to_gate_run_sh(self):
        self.assertNotRegex(self.read("gate.yml"), self.ENGINE_NAMES)

    def test_release_leaves_the_engine_names_to_gate_run_sh(self):
        self.assertNotRegex(self.read("release.yml"), self.ENGINE_NAMES)

    def test_release_builds_and_publishes_nothing_without_the_gate(self):
        release = self.read("release.yml")
        for job in ("build-windows", "build-macos", "build-linux", "build-android", "build-ios"):
            block = release.split(f"\n  {job}:\n", 1)[1]
            # Beside the gate a build may need its own leak check and nothing else.
            self.assertRegex(block.split("\n", 1)[0], r"needs: \[release_version, plan, gate(, [a-z]+-leaks)?\]$", job)
        publish = release.split("\n  publish-nightly:\n", 1)[1]
        self.assertIn("      - gate\n", publish)
        self.assertIn("needs.gate.result == 'success'", publish)
        self.assertIn("pattern: Ghostlane-*", publish)
        self.assertIn("uses: ./.github/workflows/gate.yml", release)
        self.assertNotIn("secrets: inherit", release)

    def test_release_resolves_the_pinned_commit_and_checks_it_out_nowhere(self):
        release = self.read("release.yml")
        self.assertNotIn("OLCBOX_OLCRTC_REF", release)
        # The pin is resolved once and handed to the Core build and the notes...
        self.assertIn("olcrtc_ref: ${{ steps.pin.outputs.olcrtc_sha }}", release)
        self.assertIn("engine_sha: ${{ needs.release_version.outputs.olcrtc_ref }}", release)
        # ...and no platform job checks the Go engine out or sets Go up for it.
        self.assertEqual(0, release.count("ref: ${{ needs.release_version.outputs.olcrtc_ref }}"))
        self.assertNotIn("repository: ghostlane-project/olcrtc", release)
        self.assertNotIn("actions/setup-go", release)

    def test_pr_checks_build_nothing_of_the_go_engine(self):
        checks = self.read("pr-checks.yml")
        self.assertNotIn("ref: proofkit", checks)
        self.assertNotIn("repository: ghostlane-project/olcrtc", checks)
        self.assertNotIn("actions/setup-go", checks)
        self.assertIn("python3 scripts/test_gate_scripts.py", checks)


class RustClient(unittest.TestCase):
    """The gate's Rust leg (D12, K4): ghostlane-engine on the fake carriers."""

    FAKES = {"salutejazz": "fakeroom", "vkcalls": "vkfake", "mtslink": "mtsfake", "dion": "dionfake",
             "ktalk": "ktalkfake", "telemost": "telemostfake"}

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.fakes = self.root / "fakes"

    def tearDown(self):
        self.tmp.cleanup()

    def fake_report(self, carrier, status="pass", target=None, client="rust", scenarios=("S0", "S1")):
        target = target or self.FAKES[carrier]
        cells = []
        for sc in scenarios:
            c = cell(carrier, client, "datachannel", sc, status)
            c["id"] = f"{target}-linux/{carrier}/datachannel/{client}/{sc}"
            c["platform"] = f"{target}-linux"
            cells.append(c)
        return report(cells, target=target)

    def put(self, carrier, rep):
        d = self.fakes / carrier
        d.mkdir(parents=True, exist_ok=True)
        (d / "gate-report.json").write_text(rep if isinstance(rep, str) else json.dumps(rep))

    def all_green(self):
        for carrier in self.FAKES:
            self.put(carrier, self.fake_report(carrier))

    def fold(self, base, *extra):
        path = self.root / "gate-report.json"
        path.write_text(json.dumps(base))
        md_out = io.StringIO()
        with redirect_stdout(md_out):
            code = merge.main(["rust", "--report", str(path), "--rust-dir", str(self.fakes), *extra])
        self.assertEqual(0, code)
        return json.loads(path.read_text())

    def skipped_base(self):
        out_json, out_md = self.root / "s.json", self.root / "s.md"
        with redirect_stdout(StringIO()):
            merge.main(["skipped", "--reason", "dry run", "--engine-commit", PIN_SHA, "--mode", "release",
                        "--out-json", str(out_json), "--out-md", str(out_md)])
        return json.loads(out_json.read_text())

    def decide(self, rep, *extra):
        path = self.root / "decide.json"
        path.write_text(json.dumps(rep))
        return subprocess.run(["python3", str(HERE / "gate-merge-reports.py"), "decide", "--report", str(path),
                               "--unit-result", "success", "--suite-result", "success", "--step", "merge=success",
                               *extra], capture_output=True, text=True, timeout=60)

    def go_report(self):
        cells = [cell("jitsi", "cli", "datachannel", "S0"), cell("jitsi", "mobile", "datachannel", "S0")]
        return report(cells)

    def test_a_report_with_no_rust_client_fails_the_verdict(self):
        r = self.decide(self.go_report(), "--fakes-result", "success")
        self.assertEqual(1, r.returncode)
        self.assertIn("::error title=Release gate::the gate report has no 'rust' client", r.stdout)

    def test_the_rust_client_must_have_run_its_fakes_job(self):
        self.all_green()
        rep = self.fold(self.go_report())
        r = self.decide(rep, "--fakes-result", "failure")
        self.assertEqual(1, r.returncode)
        self.assertIn("the rust client on the fakes: failure", r.stdout)
        self.assertIn("did not run", self.decide(rep).stdout)

    def test_the_fakes_fold_into_a_report_as_the_rust_client_one_leg_a_carrier(self):
        self.all_green()
        rep = self.fold(self.go_report())
        self.assertEqual((14, 14, 14, 0), (rep["planned"], rep["executed"], rep["passed"], rep["failed"]))
        legs = [leg for leg in rep["legs"] if leg["client"] == "rust"]
        self.assertEqual(sorted(self.FAKES), sorted(leg["provider"] for leg in legs))
        self.assertEqual({"ghostlane-engine"}, {leg["build"] for leg in legs})
        self.assertEqual(12, len([c for c in rep["cells"] if c["client"] == "rust"]))
        self.assertEqual(sorted(c["id"] for c in rep["cells"]), [c["id"] for c in rep["cells"]])
        r = self.decide(rep, "--fakes-result", "success")
        self.assertEqual(0, r.returncode, r.stdout)

    def test_folding_twice_changes_nothing(self):
        self.all_green()
        once = self.fold(self.go_report())
        twice = self.fold(once)
        self.assertEqual(once, twice)

    def test_a_carrier_with_no_report_fails_as_a_marker_cell(self):
        self.put("salutejazz", self.fake_report("salutejazz"))
        self.put("vkcalls", self.fake_report("vkcalls"))
        self.put("dion", self.fake_report("dion"))
        self.put("ktalk", self.fake_report("ktalk"))
        self.put("telemost", self.fake_report("telemost"))
        rep = self.fold(self.go_report())
        marker = {c["id"]: c for c in rep["cells"]}["mtsfake-linux/mtslink/*/rust/*"]
        self.assertEqual("fail", marker["status"])
        self.assertTrue(marker["failures"][0].startswith("did not run: the mtslink/rust run on the fakes"), marker)
        self.assertEqual(1, rep["failed"])
        r = self.decide(rep, "--fakes-result", "success")
        self.assertEqual(1, r.returncode)
        self.assertIn("1 of 13 cells failed", r.stdout)

    def test_a_report_for_another_target_or_client_or_a_broken_one_is_rejected(self):
        self.put("salutejazz", self.fake_report("salutejazz", target="interop"))
        self.put("vkcalls", self.fake_report("vkcalls", client="cli"))
        self.put("mtslink", "{not json")
        self.put("dion", self.fake_report("dion", target="mtsfake"))
        self.put("ktalk", self.fake_report("ktalk", client="cli"))
        self.put("telemost", self.fake_report("telemost", target="dionfake"))
        rep = self.fold(self.go_report())
        legs = {leg["provider"]: leg for leg in rep["legs"] if leg["client"] == "rust"}
        self.assertEqual("target 'interop', not fakeroom", legs["salutejazz"]["reason"])
        self.assertIn("the client 'cli'", legs["vkcalls"]["reason"])
        self.assertEqual("it is not JSON", legs["mtslink"]["reason"])
        self.assertEqual("target 'mtsfake', not dionfake", legs["dion"]["reason"])
        self.assertEqual("target 'dionfake', not telemostfake", legs["telemost"]["reason"])
        self.assertEqual({"rejected"}, {leg["report"] for leg in legs.values()})
        self.assertEqual(0, len([c for c in rep["cells"] if c["client"] == "rust" and c["status"] == "pass"]))

    def test_a_failed_rust_cell_fails_the_verdict_unless_it_is_known(self):
        self.all_green()
        self.put("vkcalls", self.fake_report("vkcalls", status="fail"))
        rep = self.fold(self.go_report())
        self.assertEqual(1, self.decide(rep, "--fakes-result", "success").returncode)

    def test_a_dry_run_takes_the_fakes_leg_and_fails_without_it(self):
        base = self.skipped_base()
        self.assertEqual(0, self.decide(base, "--skip", "true").returncode, "a skip by request needs no client")
        r = self.decide(base, "--skip", "true", "--dry", "true", "--fakes-result", "success")
        self.assertEqual(1, r.returncode)
        self.assertIn("the gate report has no 'rust' client", r.stdout)
        self.all_green()
        rep = self.fold(base)
        self.assertTrue(rep["skipped"])
        self.assertEqual(0, self.decide(rep, "--skip", "true", "--dry", "true", "--fakes-result", "success").returncode)
        self.assertEqual(1, self.decide(rep, "--skip", "true", "--dry", "true", "--fakes-result", "failure").returncode)
        self.put("mtslink", self.fake_report("mtslink", status="fail"))
        red = self.fold(base)
        r = self.decide(red, "--skip", "true", "--dry", "true", "--fakes-result", "success")
        self.assertEqual(1, r.returncode)
        self.assertIn("of the 'rust' client failed", r.stdout)

    def test_the_markdown_table_is_appended_when_asked(self):
        self.all_green()
        md_path = self.root / "gate.md"
        md_path.write_text("skipped\n")
        self.fold(self.skipped_base(), "--md", str(md_path))
        text = md_path.read_text()
        self.assertIn("**Rust client** (`ghostlane-engine` against the fakes, no live room)", text)
        self.assertIn("| `vkcalls` | present | 2 | 2 | 0 |", text)

    # The live legs: the same client, in the rooms of the Go legs.

    def live_report(self, provider, status="pass", scenarios=("S0", "S1", "S2", "S3"), transport="datachannel"):
        return report([cell(provider, "rust", transport, sc, status) for sc in scenarios])

    def put_live(self, provider, rep):
        d = self.live / provider
        d.mkdir(parents=True, exist_ok=True)
        (d / "gate-report.json").write_text(rep if isinstance(rep, str) else json.dumps(rep))

    @property
    def live(self):
        return self.root / "live"

    def fold_live(self, base, providers="jitsi,salutejazz,vkcalls,mtslink", *extra):
        path = self.root / "gate-report.json"
        path.write_text(json.dumps(base))
        with redirect_stdout(StringIO()):
            code = merge.main(["rust-live", "--report", str(path), "--live-dir", str(self.live),
                               "--providers", providers, *extra])
        self.assertEqual(0, code)
        return json.loads(path.read_text())

    def live_all_green(self):
        for p in ("jitsi", "salutejazz", "vkcalls", "mtslink"):
            self.put_live(p, self.live_report(p))

    def test_the_live_cells_fold_in_beside_the_go_cells_and_the_fakes(self):
        self.all_green()
        self.live_all_green()
        rep = self.fold_live(self.fold(self.go_report()))
        live = [c for c in rep["cells"] if c["client"] == "rust" and c["platform"] == "engine-linux"]
        self.assertEqual(16, len(live))
        self.assertEqual(12, len([c for c in rep["cells"] if c["client"] == "rust" and c["platform"] != "engine-linux"]))
        legs = [leg for leg in rep["legs"] if leg["client"] == "rust" and leg.get("live")]
        self.assertEqual(["jitsi", "mtslink", "salutejazz", "vkcalls"], sorted(leg["provider"] for leg in legs))
        self.assertEqual({"local"}, {leg["target"] for leg in legs})
        self.assertEqual(2 + 12 + 16, rep["planned"])
        self.assertEqual(rep["planned"], rep["executed"])
        r = self.decide(rep, "--fakes-result", "success", "--rust-live-result", "success")
        self.assertEqual(0, r.returncode, r.stdout)

    def test_folding_the_live_cells_twice_changes_nothing_and_the_fakes_fold_keeps_them(self):
        self.all_green()
        self.live_all_green()
        once = self.fold_live(self.fold(self.go_report()))
        self.assertEqual(once, self.fold_live(once))
        self.assertEqual(once, self.fold_live(self.fold(once)))

    def test_a_carrier_with_no_live_report_fails_as_a_marker_cell_and_fails_the_verdict(self):
        self.all_green()
        self.put_live("jitsi", self.live_report("jitsi"))
        rep = self.fold_live(self.fold(self.go_report()), "jitsi,vkcalls")
        marker = {c["id"]: c for c in rep["cells"]}["engine-linux/vkcalls/*/rust/*"]
        self.assertTrue(marker["failures"][0].startswith("did not run: the vkcalls/rust live run: it wrote no report"), marker)
        r = self.decide(rep, "--fakes-result", "success", "--rust-live-result", "success")
        self.assertEqual(1, r.returncode)

    def test_panels_that_did_not_pass_fail_the_verdict(self):
        self.all_green()
        self.put_live("jitsi", self.live_report("jitsi"))
        rep = self.fold_live(self.fold(self.go_report()), "jitsi")
        green = ("--fakes-result", "success", "--rust-live-result", "success")
        self.assertEqual(0, self.decide(rep, *green, "--panels-result", "success").returncode)
        for result in ("failure", "cancelled", "skipped"):
            r = self.decide(rep, *green, "--panels-result", result)
            self.assertEqual(1, r.returncode)
            self.assertIn(f"::error title=Release gate::the panels: {result}", r.stdout)

    def test_the_panels_stand_in_the_report_with_the_release_that_was_tried(self):
        rows = self.root / "panels"
        rows.mkdir()
        (rows / "lab.json").write_text(json.dumps([
            {"panel": "S-UI", "release": "1.7.2", "passed": True, "came": 8, "kinds": 8, "left out": "tuic"},
            {"panel": "RosPanel", "release": "5.21.0", "passed": False, "came": 7, "kinds": 8, "left out": "none"}]))
        (rows / "proofkit.json").write_text("not a report")
        buf = StringIO()
        with redirect_stdout(buf):
            self.assertEqual(0, merge.main(["panels", "--panels-dir", str(rows)]))
        self.assertIn("| S-UI | 1.7.2 | passed | 8 of 8 |\n| RosPanel | 5.21.0 | **failed** | 7 of 8 |\n", buf.getvalue())
        self.assertIn("proofkit.json: not a report of the panels", buf.getvalue())

    def test_a_live_report_of_another_provider_target_or_client_is_rejected(self):
        self.all_green()
        self.put_live("jitsi", self.live_report("mtslink"))
        self.put_live("vkcalls", report([cell("vkcalls", "rust", "vp8channel", "S0")], target="fakeroom"))
        self.put_live("mtslink", report([cell("mtslink", "cli", "vp8channel", "S0")]))
        rep = self.fold_live(self.fold(self.go_report()), "jitsi,vkcalls,mtslink")
        legs = {leg["provider"]: leg for leg in rep["legs"] if leg.get("live")}
        self.assertIn("the provider 'mtslink', not 'jitsi'", legs["jitsi"]["reason"])
        self.assertEqual("target 'fakeroom', not local", legs["vkcalls"]["reason"])
        self.assertIn("the client 'cli'", legs["mtslink"]["reason"])

    def test_a_failed_live_cell_fails_the_verdict_unless_it_is_known(self):
        self.all_green()
        self.live_all_green()
        self.put_live("mtslink", self.live_report("mtslink", status="fail"))
        rep = self.fold_live(self.fold(self.go_report()))
        r = self.decide(rep, "--fakes-result", "success", "--rust-live-result", "success")
        self.assertEqual(1, r.returncode)
        self.assertIn("4 of 30 cells failed", r.stdout)

    def test_a_live_job_that_failed_or_was_cancelled_fails_the_verdict(self):
        self.all_green()
        self.live_all_green()
        rep = self.fold_live(self.fold(self.go_report()))
        for result in ("failure", "cancelled"):
            r = self.decide(rep, "--fakes-result", "success", "--rust-live-result", result)
            self.assertEqual(1, r.returncode)
            self.assertIn(f"the rust client's live legs: {result}", r.stdout)
        self.assertEqual(0, self.decide(rep, "--fakes-result", "success", "--rust-live-result", "skipped").returncode)

    def test_a_provider_the_rust_client_has_not_is_left_out_of_the_live_fold(self):
        self.live_all_green()
        rep = self.fold_live(self.go_report(), "jitsi,max,wbstream")
        self.assertEqual(["jitsi"], [leg["provider"] for leg in rep["legs"] if leg.get("live")])

    def test_the_live_table_is_appended_when_asked(self):
        self.live_all_green()
        md_path = self.root / "gate.md"
        md_path.write_text("")
        self.fold_live(self.go_report(), "jitsi,mtslink", "--md", str(md_path))
        text = md_path.read_text()
        self.assertIn("**Rust client, live**", text)
        self.assertIn("| `mtslink` | present | 4 | 4 | 0 |", text)

    def test_the_live_run_drives_the_overlay_with_the_rust_client_alone_and_the_legs_secrets(self):
        box = Sandbox()
        try:
            core = box.root / "core"
            interop = core / "olc" / "interop"
            interop.mkdir(parents=True)
            (interop / "lib.sh").write_text(
                'OLC_PIN=%s\nOLC_WORK=%s/work\nOLC_GO_TAGS=olcrtc_interop\n'
                'olc_prepare() { mkdir -p "$1"; }\nolc_guard() { :; }\n'
                'olc_engine_client() { printf "#!/bin/sh\\n" > "$2"; chmod +x "$2"; }\n' % ("f" * 40, box.root))
            engine = box.root / "ghostlane-engine"
            engine.write_text("#!/bin/sh\n")
            engine.chmod(0o755)
            out = box.root / "gate-rust-live" / "mtslink"
            live = json.dumps(self.live_report("mtslink", transport="vp8channel"))
            r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out),
                        env=box.env(GATE_PROVIDER="mtslink", GATE_MTSLINK_ROOMS=f"{MTS_ROOM},{MTS_SPARE}",
                                    STUB_GO_LIVE_REPORT=live))
            self.assertEqual(0, r.returncode, r.stderr)
            (call,) = box.go_calls()
            argv = call["argv"]
            self.assertIn("-olcrtc.gate-rust-live", argv)
            self.assertIn("-olcrtc.gate-rust-only", argv)
            self.assertIn("-olcrtc.gate-providers=mtslink", argv)
            self.assertIn("-olcrtc.gate-rust-live-scenarios=S0,S1,S2,S3", argv)
            self.assertIn("-olcrtc.gate-target=local", argv)
            self.assertIn("^TestGateRustLive$", argv)
            self.assertFalse([a for a in argv if a.startswith("-olcrtc.gate-transports")])
            # The first entry of the pool, in the engine's name, never in argv.
            self.assertEqual(MTS_ROOM, call["env"]["OLCRTC_GATE_MTSLINK_ROOMS"])
            self.assertFalse([a for a in argv if MTS_ROOM in a])
            self.assertEqual(json.loads(live), json.loads((out / "gate-report.json").read_text()))
            self.assertFalse((out / "olc-engine-client").exists(), "the shim is not uploaded")
            for provider, held, want in (("jitsi", {"GATE_JITSI_HOSTS": "jitsi.example.invalid"}, "datachannel"),
                                         ("salutejazz", {}, "datachannel")):
                box.go_log.unlink()
                r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out),
                            env=box.env(GATE_PROVIDER=provider, STUB_GO_LIVE_REPORT=live, **held))
                self.assertEqual(0, r.returncode, r.stderr)
                self.assertIn(f"-olcrtc.gate-transports={want}", box.go_calls()[0]["argv"], provider)
            box.go_log.unlink()
            r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out),
                        env=box.env(GATE_PROVIDER="jitsi", GATE_JITSI_HOSTS="jitsi.example.invalid",
                                    GATE_TRANSPORTS="vp8channel", STUB_GO_LIVE_REPORT=live))
            self.assertEqual(0, r.returncode, r.stderr)
            self.assertIn("-olcrtc.gate-transports=vp8channel", box.go_calls()[0]["argv"])
            bad = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out),
                          env=box.env(GATE_PROVIDER="wbstream", GATE_WBSTREAM_ROOMS=MTS_ROOM))
            self.assertEqual(1, bad.returncode)
            self.assertIn("the Rust client has no other carrier", bad.stderr)
        finally:
            box.close()

    def test_run_rust_accepts_dion_on_vp8channel(self):
        box = Sandbox()
        try:
            core = box.root / "core"
            interop = core / "olc" / "interop"
            interop.mkdir(parents=True)
            (interop / "lib.sh").write_text(
                'OLC_PIN=%s\nOLC_WORK=%s/work\nOLC_GO_TAGS=olcrtc_interop\n'
                'olc_prepare() { mkdir -p "$1"; }\nolc_guard() { :; }\n'
                'olc_engine_client() { printf "#!/bin/sh\\n" > "$2"; chmod +x "$2"; }\n' % ("f" * 40, box.root))
            engine = box.root / "ghostlane-engine"
            engine.write_text("#!/bin/sh\n")
            engine.chmod(0o755)
            out = box.root / "gate-rust-live" / "dion"
            live = json.dumps(self.live_report("dion", transport="vp8channel"))
            r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out),
                        env=box.env(GATE_PROVIDER="dion", GATE_DION_ROOMS=f" {DION_ROOM} , {DION_SPARE}",
                                    STUB_GO_LIVE_REPORT=live))
            self.assertEqual(0, r.returncode, r.stderr)
            (call,) = box.go_calls()
            argv = call["argv"]
            self.assertIn("-olcrtc.gate-providers=dion", argv)
            self.assertIn("-olcrtc.gate-transports=vp8channel", argv)
            self.assertIn("-olcrtc.gate-rust-live-scenarios=S0,S1,S2,S3", argv)
            # The first entry of the pool, in the engine's name, never in argv.
            self.assertEqual(DION_ROOM, call["env"]["OLCRTC_GATE_DION_ROOMS"])
            self.assertNotIn("GATE_DION_ROOMS", call["env"])
            self.assertFalse([a for a in argv if DION_SLUG in a or "dion.vc" in a])
            self.assertEqual(json.loads(live), json.loads((out / "gate-report.json").read_text()))
            # No room, no leg.
            r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out),
                        env=box.env(GATE_PROVIDER="dion"))
            self.assertEqual(1, r.returncode)
            self.assertIn("the dion leg needs GATE_DION_ROOMS", r.stderr)
        finally:
            box.close()

    def test_run_rust_accepts_ktalk_on_datachannel_with_the_relay_cell(self):
        box = Sandbox()
        try:
            core = box.root / "core"
            interop = core / "olc" / "interop"
            interop.mkdir(parents=True)
            shims = box.root / "shims.log"
            (interop / "lib.sh").write_text(
                'OLC_PIN=%s\nOLC_WORK=%s/work\nOLC_GO_TAGS=olcrtc_interop\n'
                'olc_prepare() { mkdir -p "$1"; }\nolc_guard() { :; }\n'
                'olc_engine_client() { echo "$1 $2" >> %s; printf "#!/bin/sh\\n" > "$2"; chmod +x "$2"; }\n'
                % ("f" * 40, box.root, shims))
            engine = box.root / "ghostlane-engine"
            relay_bin = box.root / "ghostlane-engine-relay"
            for b in (engine, relay_bin):
                b.write_text("#!/bin/sh\n")
                b.chmod(0o755)
            out = box.root / "gate-rust-live" / "ktalk"
            live = json.dumps(self.live_report("ktalk", scenarios=("S0", "S1", "S2", "S3")))
            # The core's relay run reports its cell as S8 (zz_rust_relay_test.go: the engine's S8 rules judge it).
            relay = json.dumps(self.live_report("ktalk", scenarios=("S8",)))
            env = box.env(GATE_PROVIDER="ktalk", GATE_KTALK_ROOMS=f" {KTALK_ROOM} , {KTALK_SPARE}",
                          STUB_GO_LIVE_REPORT=live, STUB_GO_RELAY_REPORT=relay)
            r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out), str(relay_bin), env=env)
            self.assertEqual(0, r.returncode, r.stderr)
            first, second = box.go_calls()
            for call in (first, second):
                argv = call["argv"]
                self.assertIn("-olcrtc.gate-providers=ktalk", argv)
                self.assertIn("-olcrtc.gate-transports=datachannel", argv)
                self.assertIn("-olcrtc.gate-rust-only", argv)
                # The first entry of the pool, in the engine's name, never in argv.
                self.assertEqual(KTALK_ROOM, call["env"]["OLCRTC_GATE_KTALK_ROOMS"])
                self.assertNotIn("GATE_KTALK_ROOMS", call["env"])
                self.assertFalse([a for a in argv if KTALK_ID in a or "ktalk.ru" in a])
            # The cells S0 to S3 on the build that ships, S8R alone on the relay build.
            self.assertIn("-olcrtc.gate-rust-live-scenarios=S0,S1,S2,S3", first["argv"])
            self.assertIn("-olcrtc.gate-rust-live-scenarios=S8R", second["argv"])
            builds = [line.split()[0] for line in shims.read_text().splitlines()]
            self.assertEqual([str(engine), str(relay_bin)], builds)
            shim_args = [[a for a in c["argv"] if a.startswith("-olcrtc.gate-rust-bin=")][0] for c in (first, second)]
            self.assertNotEqual(shim_args[0], shim_args[1])
            # The core's S8R takes its client from -olcrtc.gate-rust-relay-bin alone (zz_rust_relay_test.go):
            # the relay run names the relay shim there; the first run names no relay client.
            relay_args = [[a for a in c["argv"] if a.startswith("-olcrtc.gate-rust-relay-bin=")] for c in (first, second)]
            self.assertEqual([], relay_args[0])
            self.assertEqual([shim_args[1].split("=", 1)[1]], [a.split("=", 1)[1] for a in relay_args[1]])
            joined = json.loads((out / "gate-report.json").read_text())
            self.assertEqual(["S0", "S1", "S2", "S3", "S8R"], [c["scenario"] for c in joined["cells"]])
            # The relay run's passing S8 is the leg's passing S8R, not a placeholder that "did not run".
            self.assertEqual(["pass"] * 5, [c["status"] for c in joined["cells"]], joined["cells"][-1].get("failures"))
            self.assertFalse((out / "olc-engine-client").exists(), "the shim is not uploaded")
            self.assertFalse((out / "relay" / "olc-engine-client").exists(), "nor is the relay's")
            # Another carrier's leg never builds nor runs a second time, and ignores a relay binary it is handed.
            box.go_log.unlink(missing_ok=True)
            r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out), str(relay_bin),
                        env=box.env(GATE_PROVIDER="dion", GATE_DION_ROOMS=DION_ROOM, STUB_GO_LIVE_REPORT=live))
            self.assertEqual(0, r.returncode, r.stderr)
            self.assertEqual(1, len(box.go_calls()))
            # No relay build, no ktalk leg; no room, no leg.
            box.go_log.unlink(missing_ok=True)
            r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out), env=env)
            self.assertEqual(1, r.returncode)
            self.assertIn("the ktalk leg needs the relay build of the engine", r.stderr)
            self.assertEqual([], box.go_calls())
            r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out), str(relay_bin),
                        env=box.env(GATE_PROVIDER="ktalk"))
            self.assertEqual(1, r.returncode)
            self.assertIn("the ktalk leg needs GATE_KTALK_ROOMS", r.stderr)
            # A relay run that writes no report leaves a failed S8R cell, and the leg fails.
            box.go_log.unlink(missing_ok=True)
            r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out), str(relay_bin),
                        env={**env, "STUB_GO_RELAY_REPORT": "none"})
            joined = json.loads((out / "gate-report.json").read_text())
            self.assertEqual("fail", joined["cells"][-1]["status"])
            self.assertEqual("S8R", joined["cells"][-1]["scenario"])
            # The first run's failure is the leg's, whatever the relay run says.
            r = box.run("gate-run.sh", "run-rust", str(core), str(engine), str(out), str(relay_bin),
                        env={**env, "STUB_GO_EXIT": "1"})
            self.assertEqual(1, r.returncode)
            self.assertEqual(4, len(box.go_calls()), "two runs of the 'none' case, two here: the relay ran after a failed first run")
        finally:
            box.close()

    def fake_core(self, box):
        """A core checkout whose interop library prepares nothing, and an engine file."""
        core = box.root / "core"
        interop = core / "olc" / "interop"
        interop.mkdir(parents=True)
        (interop / "lib.sh").write_text(
            'OLC_PIN=%s\nOLC_WORK=%s/work\nOLC_GO_TAGS=olcrtc_interop\n'
            'olc_prepare() { mkdir -p "$1"; }\nolc_guard() { :; }\n'
            'olc_engine_client() { printf "#!/bin/sh\\n" > "$2"; chmod +x "$2"; }\n' % ("f" * 40, box.root))
        engine = box.root / "ghostlane-engine"
        engine.write_text("#!/bin/sh\n")
        engine.chmod(0o755)
        return str(core), str(engine)

    # Every secret of every live leg, as a step that held them all would have it.
    ALL_LIVE = {"GATE_DION_ROOMS": DION_ROOM, "GATE_KTALK_ROOMS": KTALK_ROOM, "GATE_VKTEAMS_ROOMS": VKTEAMS_ROOM,
                "GATE_BITRIX24_ROOMS": f" {B24_ROOM} , {B24_SPARE}", "GATE_BITRIX24_SESSION": f" {B24_SESSION}\n",
                "GATE_BITRIX24_GUESTS": f" {B24_GUESTS}\n".replace(",", " , ")}

    def run_rust(self, provider, transport, **secrets):
        box = Sandbox()
        try:
            core, engine = self.fake_core(box)
            out = box.root / "gate-rust-live" / provider
            live = json.dumps(self.live_report(provider, transport=transport))
            r = box.run("gate-run.sh", "run-rust", core, engine, str(out),
                        env=box.env(GATE_PROVIDER=provider, STUB_GO_LIVE_REPORT=live, **secrets))
            calls = box.go_calls()
            if r.returncode == 0:
                self.assertEqual(json.loads(live), json.loads((out / "gate-report.json").read_text()))
            return r, calls
        finally:
            box.close()

    def test_run_rust_accepts_vkteams_on_vp8channel(self):
        r, (call,) = self.run_rust("vkteams", "vp8channel", **self.ALL_LIVE)
        self.assertEqual(0, r.returncode, r.stderr)
        argv = call["argv"]
        self.assertIn("-olcrtc.gate-providers=vkteams", argv)
        self.assertIn("-olcrtc.gate-transports=vp8channel", argv)
        self.assertIn("-olcrtc.gate-rust-live-scenarios=S0,S1,S2,S3", argv)
        self.assertFalse([a for a in argv if VKTEAMS_HASH in a or "myteam" in a])
        self.assertEqual(VKTEAMS_ROOM, call["env"]["OLCRTC_GATE_VKTEAMS_ROOMS"])
        # Its own secret and no other carrier's, under no name.
        self.assertEqual(["OLCRTC_GATE_VKTEAMS_ROOMS"],
                         sorted(k for k in call["env"] if "ROOMS" in k or "SESSION" in k))
        r, calls = self.run_rust("vkteams", "vp8channel", GATE_DION_ROOMS=DION_ROOM)
        self.assertEqual((1, []), (r.returncode, calls))
        self.assertIn("the vkteams leg needs GATE_VKTEAMS_ROOMS", r.stderr)

    def test_run_rust_accepts_telemost_on_vp8channel(self):
        r, (call,) = self.run_rust("telemost", "vp8channel", GATE_TELEMOST_ROOMS=f"{TELEMOST_URL},{TELEMOST_SPARE}",
                                   **self.ALL_LIVE)
        self.assertEqual(0, r.returncode, r.stderr)
        argv = call["argv"]
        self.assertIn("-olcrtc.gate-providers=telemost", argv)
        self.assertIn("-olcrtc.gate-transports=vp8channel", argv)
        self.assertIn("-olcrtc.gate-rust-live-scenarios=S0,S1,S2,S3", argv)
        self.assertFalse([a for a in argv if "telemost.example" in a])
        # The first room of its pool, and no other carrier's.
        self.assertEqual(TELEMOST_URL, call["env"]["OLCRTC_GATE_TELEMOST_ROOMS"])
        self.assertEqual(["OLCRTC_GATE_TELEMOST_ROOMS"],
                         sorted(k for k in call["env"] if "ROOMS" in k or "SESSION" in k))
        r, calls = self.run_rust("telemost", "vp8channel", GATE_DION_ROOMS=DION_ROOM)
        self.assertEqual((1, []), (r.returncode, calls))
        self.assertIn("the telemost leg needs GATE_TELEMOST_ROOMS", r.stderr)

    def test_run_rust_accepts_bitrix24_on_datachannel_with_its_session(self):
        r, (call,) = self.run_rust("bitrix24", "datachannel", **self.ALL_LIVE)
        self.assertEqual(0, r.returncode, r.stderr)
        argv = call["argv"]
        self.assertIn("-olcrtc.gate-providers=bitrix24", argv)
        self.assertIn("-olcrtc.gate-transports=datachannel", argv)
        self.assertIn("-olcrtc.gate-rust-live-scenarios=S0,S1,S2,S3", argv)
        self.assertFalse([a for a in argv if B24_LABEL in a or B24_ALIAS in a or B24_UIDH in a], argv)
        self.assertEqual(B24_ROOM, call["env"]["OLCRTC_GATE_BITRIX24_ROOMS"])
        self.assertEqual(B24_SESSION, call["env"]["OLCRTC_GATE_BITRIX24_SESSION"])
        self.assertEqual(B24_GUESTS, call["env"]["OLCRTC_GATE_BITRIX24_GUESTS"])
        self.assertEqual(["OLCRTC_GATE_BITRIX24_GUESTS", "OLCRTC_GATE_BITRIX24_ROOMS", "OLCRTC_GATE_BITRIX24_SESSION"],
                         sorted(k for k in call["env"] if k.startswith("OLCRTC_GATE_BITRIX24_")))
        self.assertFalse([k for k in call["env"] if k.startswith("GATE_BITRIX24_")])
        for value in (B24_UIDH, *B24_GUESTS.split(",")):
            self.assertNotIn(value, r.stdout + r.stderr)
        r, (call,) = self.run_rust("bitrix24", "datachannel",
                                   **{k: v for k, v in self.ALL_LIVE.items() if k != "GATE_BITRIX24_GUESTS"})
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertNotIn("OLCRTC_GATE_BITRIX24_GUESTS", call["env"])
        for held, missing in (({"GATE_BITRIX24_ROOMS": B24_ROOM}, "GATE_BITRIX24_SESSION"),
                              ({"GATE_BITRIX24_SESSION": B24_SESSION}, "GATE_BITRIX24_ROOMS")):
            r, calls = self.run_rust("bitrix24", "datachannel", **held)
            self.assertEqual((1, []), (r.returncode, calls))
            self.assertIn(f"the bitrix24 leg needs {missing}", r.stderr)
            for value in (B24_UIDH, B24_LABEL, B24_ALIAS):
                self.assertNotIn(value, r.stdout + r.stderr)

    def test_another_carriers_leg_gets_neither_of_the_new_secrets(self):
        r, (call,) = self.run_rust("dion", "vp8channel", **self.ALL_LIVE)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual(["OLCRTC_GATE_DION_ROOMS"], sorted(k for k in call["env"] if "ROOMS" in k or "SESSION" in k or "GUESTS" in k))

    def test_the_live_cells_of_vkteams_and_bitrix24_are_folded_in(self):
        self.put_live("vkteams", self.live_report("vkteams", transport="vp8channel"))
        self.put_live("bitrix24", self.live_report("bitrix24"))
        rep = self.fold_live(self.go_report(), "vkteams,bitrix24")
        legs = {leg["provider"]: (leg["report"], leg["passed"]) for leg in rep["legs"] if leg.get("live")}
        self.assertEqual({"vkteams": ("present", 4), "bitrix24": ("present", 4)}, legs)

    def test_only_the_live_gate_builds_the_relay_hook(self):
        # The gate judges what ships: the relay hook is a test feature, and only the one build step that
        # serves the S8R cell names it. No release, no core build, no other workflow has it.
        workflows = sorted((REPO / ".github" / "workflows").glob("*.yml"))
        naming = [w.name for w in workflows if "ice-test-relay" in w.read_text()]
        self.assertEqual(["gate-rust-live.yml"], naming)
        for name in ("release.yml", "core-build.yml"):
            self.assertNotIn("ice-test-relay", (REPO / ".github" / "workflows" / name).read_text(), name)
        live = (REPO / ".github" / "workflows" / "gate-rust-live.yml").read_text()
        self.assertEqual(1, live.count("ice-test-relay"))
        steps = re.split(r"\n      - (?=name: |uses: |id: )", live)
        builds = [st for st in steps if "ice-test-relay" in st]
        self.assertEqual(1, len(builds))
        self.assertIn("cargo build", builds[0])
        self.assertIn("--features boring,ice-test-relay", builds[0])
        # It is the ktalk leg's build alone, and the build that ships has no test feature.
        self.assertIn("ktalk", builds[0])
        shipped = [st for st in steps
                   if "cargo build" in st and "ice-test-relay" not in st and "tls-test-pin" not in st]
        self.assertEqual(1, len(shipped))
        self.assertIn("--features boring\n", shipped[0] + "\n")
        # Its binary has a path of its own, and gate-run.sh runs only S8R on it.
        self.assertIn("ghostlane-engine-relay", builds[0] + live)
        self.assertNotEqual(shipped[0], builds[0])
        run = (HERE / "gate-run.sh").read_text()
        self.assertIn("readonly RUST_LIVE_RELAY_SCENARIOS=S8R", run)
        self.assertIn("readonly RUST_LIVE_SCENARIOS=S0,S1,S2,S3", run)

    def test_the_live_workflow_holds_only_its_carriers_secrets_and_runs_the_one_entry(self):
        live = (REPO / ".github" / "workflows" / "gate-rust-live.yml").read_text()
        self.assertIn("gate-run.sh run-rust", live)
        self.assertNotRegex(live, Wiring.ENGINE_NAMES)
        for name in ("GATE_WBSTREAM_ROOMS", "GATE_WBSTREAM_TOKEN"):
            self.assertNotIn(name, live)
        for line in (l.strip() for l in live.splitlines() if "secrets." in l):
            m = re.fullmatch(r"(GATE_[A-Z0-9_]+): \$\{\{ matrix\.provider == '([a-z0-9]+)' && secrets\.(GATE_[A-Z0-9_]+) \|\| '' \}\}", line)
            self.assertIsNotNone(m, line)
            self.assertEqual(m.group(1), m.group(3), line)
            self.assertEqual({**Wiring.OWNER, **self.LIVE_OWNER}[m.group(1)], m.group(2), line)
        for name, carrier in self.LIVE_OWNER.items():
            self.assertIn(f"matrix.provider == '{carrier}' && secrets.{name}", live)
        self.assertEqual(2, live.count("        default: dion,ktalk,vkteams,bitrix24\n"),
                         "the call's and the hand run's default")

    # Whose leg holds each secret of the carriers that have a live Rust leg alone.
    LIVE_OWNER = {"GATE_DION_ROOMS": "dion", "GATE_KTALK_ROOMS": "ktalk", "GATE_VKTEAMS_ROOMS": "vkteams",
                  "GATE_BITRIX24_ROOMS": "bitrix24", "GATE_BITRIX24_SESSION": "bitrix24",
                  "GATE_BITRIX24_GUESTS": "bitrix24"}

    def test_every_step_of_a_live_leg_that_holds_its_secrets_holds_them_all(self):
        # A step short of one runs, masks or scrubs without it.
        live = (REPO / ".github" / "workflows" / "gate-rust-live.yml").read_text()
        call = live.split("\n    secrets:\n", 1)[1].split("\n  workflow_dispatch:\n", 1)[0]
        declared = sorted(re.findall(r"^      (GATE_[A-Z0-9_]+):\n        required: false$", call, re.M))
        for name in Wiring.LIVE_RELEASE:
            self.assertIn(name, declared)
        steps = re.split(r"\n      - (?=name: |uses: |id: )", live.split("\n  leg:\n", 1)[1])
        holders = [st for st in steps if "secrets." in st]
        self.assertEqual(["name: Mask the leg's secrets", "name: Check the leg's secrets",
                          "name: The suite in the live room, with the Rust client", "name: Scrub the leg's artifacts"],
                         [st.lstrip(" -").split("\n", 1)[0] for st in holders])
        # The same names in every one: the hand run's carriers and all a caller can hand over.
        held = [sorted(re.findall(r"^          (GATE_[A-Z0-9_]+): .*secrets\.", st, re.M)) for st in holders]
        self.assertEqual([held[0]] * len(holders), held)
        self.assertLessEqual(set(declared), set(held[0]))

    def test_every_carrier_of_the_live_leg_alone_is_named_wherever_it_must_be(self):
        resolve = (HERE / "gate-resolve.sh").read_text()
        alone = re.search(r"^readonly RUST_ONLY_PROVIDERS=\(([^)]*)\)$", resolve, re.M).group(1).split()
        self.assertEqual(["dion", "ktalk", "vkteams", "bitrix24"], alone)
        live = (REPO / ".github" / "workflows" / "gate-rust-live.yml").read_text()
        planned = re.search(r"^          for p in ([a-z0-9 ]+); do$", live, re.M).group(1).split()
        self.assertEqual(sorted(merge.RUST_LIVE_PROVIDERS), sorted(planned))
        run = (HERE / "gate-run.sh").read_text().split("cmd_run_rust() {", 1)[1]
        accepted = re.search(r"^ +([a-z0-9| ]+)\) ;;\n +\*\) die \"GATE_PROVIDER must be", run, re.M).group(1)
        self.assertEqual(sorted(planned), sorted(p.strip() for p in accepted.split("|")))
        doc = (REPO / "docs" / "dev" / "release-gate.md").read_text()
        for carrier in alone:
            self.assertIn(carrier, planned)
            self.assertIn(f"`{carrier}`", doc)
            self.assertIn(f"`GATE_{carrier.upper()}_ROOMS`", doc)
        self.assertIn("`GATE_BITRIX24_SESSION`", doc)
        self.assertIn("Carriers, comma-separated (dion, ktalk", live)
        self.assertIn("group: ghostlane-gate-${{ matrix.provider }}", live)
        self.assertIn("gate-scrub.py", live)

    def test_the_harness_runs_each_carrier_and_leaves_one_report_apiece(self):
        core = self.root / "core"
        interop = core / "olc" / "interop"
        interop.mkdir(parents=True)
        (interop / "lib.sh").write_text(
            'OLC_WORK=%s/work\nolc_engine_client() { printf "#!/bin/sh\\n" > "$2"; chmod +x "$2"; }\n' % self.root)
        for script, fake in (("fakeroom.sh", "fakeroom"), ("vkcalls.sh", "vkfake"), ("mtslink.sh", "mtsfake"),
                             ("dion.sh", "dionfake"), ("ktalk.sh", "ktalkfake"), ("telemost.sh", "telemostfake")):
            (interop / script).write_text(
                '#!/usr/bin/env bash\nset -e\nmkdir -p "%s/work/gate-artifacts"\n'
                'echo "$@" > "%s/work/gate-artifacts/args-%s"\n'
                'echo \'{"target":"%s"}\' > "%s/work/gate-artifacts/gate-report.json"\n%s'
                % (self.root, self.root, script, fake, self.root, "exit 3\n" if script == "vkcalls.sh" else ""))
        engine = self.root / "ghostlane-engine"
        engine.write_text("#!/bin/sh\n")
        engine.chmod(0o755)
        out = self.root / "fakes-out"
        r = subprocess.run(["bash", str(HERE / "gate-fakes.sh"), str(core), str(engine), str(out)],
                           capture_output=True, text=True, timeout=60)
        self.assertEqual(1, r.returncode, "a carrier that failed fails the script, after the others ran")
        self.assertIn("vkcalls: vkcalls.sh gate exited 3", r.stderr)
        for carrier, fake in self.FAKES.items():
            self.assertEqual({"target": fake}, json.loads((out / carrier / "gate-report.json").read_text()), carrier)
        self.assertFalse((out / "olc-engine-client").exists(), "the shim is not uploaded")

    def test_fakes_leg_lists_dion(self):
        fakes = (HERE / "gate-fakes.sh").read_text()
        self.assertIn('"dion|dion.sh|"', fakes)
        core = self.root / "core"
        interop = core / "olc" / "interop"
        interop.mkdir(parents=True)
        (interop / "lib.sh").write_text(
            'OLC_WORK=%s/work\nolc_engine_client() { printf "#!/bin/sh\\n" > "$2"; chmod +x "$2"; }\n' % self.root)
        for script, fake in (("fakeroom.sh", "fakeroom"), ("vkcalls.sh", "vkfake"), ("mtslink.sh", "mtsfake"),
                             ("dion.sh", "dionfake"), ("ktalk.sh", "ktalkfake"), ("telemost.sh", "telemostfake")):
            (interop / script).write_text(
                '#!/usr/bin/env bash\nset -e\nmkdir -p "%s/work/gate-artifacts"\n'
                'echo "$@" > "%s/work/gate-artifacts/args-%s"\n'
                'echo \'{"target":"%s"}\' > "%s/work/gate-artifacts/gate-report.json"\n'
                % (self.root, self.root, script, fake, self.root))
        engine = self.root / "ghostlane-engine"
        engine.write_text("#!/bin/sh\n")
        engine.chmod(0o755)
        out = self.root / "fakes-out"
        r = subprocess.run(["bash", str(HERE / "gate-fakes.sh"), str(core), str(engine), str(out)],
                           capture_output=True, text=True, timeout=60)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual({"target": "dionfake"}, json.loads((out / "dion" / "gate-report.json").read_text()))

    def test_merge_reports_names_dionfake(self):
        self.assertEqual("dionfake", merge.RUST_CARRIERS["dion"])
        self.assertIn("dion", merge.RUST_LIVE_PROVIDERS)
        self.all_green()
        rep = self.fold(self.go_report())
        dion = [c for c in rep["cells"] if c["platform"] == "dionfake-linux"]
        self.assertEqual(2, len(dion))
        self.assertIn("dion", [leg["provider"] for leg in rep["legs"] if leg["client"] == "rust"])
        # A fake report for another target is not DION's.
        self.put("dion", self.fake_report("dion", target="mtsfake"))
        rep = self.fold(self.go_report())
        legs = {leg["provider"]: leg for leg in rep["legs"] if leg["client"] == "rust" and not leg.get("live")}
        self.assertIn("target 'mtsfake', not dionfake", legs["dion"]["reason"])

    def test_fakes_leg_lists_ktalk(self):
        fakes = (HERE / "gate-fakes.sh").read_text()
        self.assertIn('"ktalk|ktalk.sh|"', fakes)
        core = self.root / "core"
        interop = core / "olc" / "interop"
        interop.mkdir(parents=True)
        (interop / "lib.sh").write_text(
            'OLC_WORK=%s/work\nolc_engine_client() { printf "#!/bin/sh\\n" > "$2"; chmod +x "$2"; }\n' % self.root)
        for script, fake in (("fakeroom.sh", "fakeroom"), ("vkcalls.sh", "vkfake"), ("mtslink.sh", "mtsfake"),
                             ("dion.sh", "dionfake"), ("ktalk.sh", "ktalkfake"), ("telemost.sh", "telemostfake")):
            (interop / script).write_text(
                '#!/usr/bin/env bash\nset -e\nmkdir -p "%s/work/gate-artifacts"\n'
                'echo "$@" > "%s/work/gate-artifacts/args-%s"\n'
                'echo \'{"target":"%s"}\' > "%s/work/gate-artifacts/gate-report.json"\n'
                % (self.root, self.root, script, fake, self.root))
        engine = self.root / "ghostlane-engine"
        engine.write_text("#!/bin/sh\n")
        engine.chmod(0o755)
        out = self.root / "fakes-out"
        r = subprocess.run(["bash", str(HERE / "gate-fakes.sh"), str(core), str(engine), str(out)],
                           capture_output=True, text=True, timeout=60)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual({"target": "ktalkfake"}, json.loads((out / "ktalk" / "gate-report.json").read_text()))
        # The last carrier's scratch space is still there: what its script was told.
        self.assertIn('"telemost|telemost.sh|"', fakes)
        self.assertEqual("gate", (self.root / "work" / "gate-artifacts" / "args-telemost.sh").read_text().split()[-1])

    def test_merge_reports_names_ktalkfake_and_s8r(self):
        self.assertEqual("ktalkfake", merge.RUST_CARRIERS["ktalk"])
        self.assertIn("ktalk", merge.RUST_LIVE_PROVIDERS)
        self.all_green()
        rep = self.fold(self.go_report())
        ktalk = [c for c in rep["cells"] if c["platform"] == "ktalkfake-linux"]
        self.assertEqual(2, len(ktalk))
        self.assertIn("ktalk", [leg["provider"] for leg in rep["legs"] if leg["client"] == "rust"])
        self.put("ktalk", self.fake_report("ktalk", target="dionfake"))
        rep = self.fold(self.go_report())
        legs = {leg["provider"]: leg for leg in rep["legs"] if leg["client"] == "rust" and not leg.get("live")}
        self.assertIn("target 'dionfake', not ktalkfake", legs["ktalk"]["reason"])
        # The live leg's relay cell is a cell like the others: S8R folds in beside S0 to S3,
        # and a failed one fails the verdict.
        for status, code in (("pass", 0), ("fail", 1)):
            live = report([cell("ktalk", "rust", "datachannel", sc) for sc in ("S0", "S1", "S2", "S3")]
                          + [cell("ktalk", "rust", "datachannel", "S8R", status)])
            self.put_live("ktalk", live)
            folded = self.fold_live(self.go_report(), "ktalk")
            ids = sorted(c["id"] for c in folded["cells"] if c["provider"] == "ktalk")
            self.assertEqual("engine-linux/ktalk/datachannel/rust/S8R", ids[-1])
            self.assertEqual(5, len(ids))
            self.assertEqual(code, self.decide(folded, "--fakes-result", "success").returncode, status)

    def test_join_relay_adds_the_relay_cell_to_the_main_report_and_marks_a_missing_one(self):
        main_rep = report([cell("ktalk", "rust", "datachannel", sc) for sc in ("S0", "S1", "S2", "S3")])
        # The core's relay run reports its cell as S8 (zz_rust_relay_test.go: the engine's S8 rules judge
        # it); the join names it S8R, keeping what was measured.
        relay = report([cell("ktalk", "rust", "datachannel", "S8")])
        relay["cells"][0]["metrics"] = {"relay_pair": 1}
        paths = {}
        for name, rep in (("main", main_rep), ("relay", relay)):
            paths[name] = self.root / f"{name}.json"
            paths[name].write_text(json.dumps(rep))
        out = self.root / "joined.json"
        argv = ["join-relay", "--main", str(paths["main"]), "--relay", str(paths["relay"]), "--out", str(out)]
        with redirect_stdout(StringIO()):
            self.assertEqual(0, merge.main(argv))
        joined = json.loads(out.read_text())
        self.assertEqual(["S0", "S1", "S2", "S3", "S8R"], [c["scenario"] for c in joined["cells"]])
        self.assertEqual("engine-linux/ktalk/datachannel/rust/S8R", joined["cells"][-1]["id"])
        self.assertEqual({"relay_pair": 1}, joined["cells"][-1]["metrics"])
        self.assertEqual((5, 5, 5, 0), (joined["planned"], joined["executed"], joined["passed"], joined["failed"]))
        self.assertEqual(PIN_SHA, joined["engine_commit"])
        # A relay run that wrote nothing, or something broken, is a failed S8R cell: never a pass by omission.
        for relay_file in (self.root / "absent.json", paths["main"]):
            if relay_file is paths["main"]:
                bad = self.root / "bad.json"
                bad.write_text("not json")
                relay_file = bad
            argv = ["join-relay", "--main", str(paths["main"]), "--relay", str(relay_file), "--out", str(out)]
            with redirect_stdout(StringIO()):
                self.assertEqual(0, merge.main(argv))
            joined = json.loads(out.read_text())
            last = joined["cells"][-1]
            self.assertEqual("engine-linux/ktalk/datachannel/rust/S8R", last["id"])
            self.assertEqual("fail", last["status"])
            self.assertTrue(last["failures"][0].startswith("did not run: the relay cell"), last)
            self.assertEqual((5, 1), (joined["planned"], joined["failed"]))
        # A relay report that holds any other cell than the relay cell is refused as a whole.
        for other in ("S1", "S8R"):
            wrong = self.root / "wrong.json"
            wrong.write_text(json.dumps(report([cell("ktalk", "rust", "datachannel", other)])))
            argv = ["join-relay", "--main", str(paths["main"]), "--relay", str(wrong), "--out", str(out)]
            with redirect_stdout(StringIO()):
                self.assertEqual(0, merge.main(argv))
            self.assertEqual("fail", json.loads(out.read_text())["cells"][-1]["status"], other)

    def test_the_core_jitsi_workflow_runs_ktalk_beside_jitsi(self):
        text = (REPO / ".github" / "workflows" / "rust-jitsi.yml").read_text()
        self.assertIn('bash jitsi.sh "$CLIENT" gate $FLAGS', text)
        step = text.split("- name: Kontur Talk joins its fake and carries traffic\n", 1)[1].split("\n      - ", 1)[0]
        self.assertIn('bash ktalk.sh "$CLIENT" gate', step)
        self.assertIn("matrix.pass == 'websocket'", step)
        self.assertNotIn("secrets", step)

    def test_the_workflow_runs_the_fakes_in_every_run_that_is_not_skipped_by_request(self):
        gate = (REPO / ".github" / "workflows" / "gate.yml").read_text()
        block = gate.split("\n  fakes:\n", 1)[1].split("\n  # The Rust client in the same live rooms", 1)[0]
        self.assertIn("needs.resolve.outputs.skip != 'true' || needs.resolve.outputs.dry == 'true'", block)
        self.assertIn("uses: ./.github/workflows/gate-fakes.yml", block)
        self.assertNotIn("secrets", block)
        verdict = gate.split("\n  verdict:\n", 1)[1]
        self.assertRegex(verdict.split("\n", 3)[1], r"needs: \[resolve, unit, suite, fakes, rust_live, panels\]")
        self.assertIn("gate-merge-reports.py rust", verdict)
        self.assertIn('--dry "$DRY"', verdict)
        self.assertIn("--fakes-result", verdict)

    def test_the_fakes_workflow_holds_no_secret_and_joins_no_room(self):
        fakes = (REPO / ".github" / "workflows" / "gate-fakes.yml").read_text()
        self.assertNotIn("secrets", fakes)
        self.assertNotIn("gate-run.sh", fakes)
        self.assertIn("scripts/gate-fakes.sh", fakes)
        self.assertIn("-checkout.sh", fakes)
        self.assertNotRegex(fakes, Wiring.ENGINE_NAMES)
        self.assertIn("workflow_call:", fakes)
        self.assertIn("workflow_dispatch:", fakes)


class Scope(unittest.TestCase):
    """pr-checks.yml's "What changed": what a push or a pull request is compared with.

    The step's own script, cut out of the workflow, runs in a scratch
    repository of three commits — README, then sharedUI/src/commonMain, then a
    pin — so what is tested is the shell the runner executes, not a copy of it.
    (2026-09-22: a nine-commit push whose last commit was a pin change skipped
    the Apple compilation, because a push was compared with HEAD~1; so had a
    new branch's first push of six commits, whose last only dropped a jar.)
    """

    ZERO = "0" * 40
    ABSENT = "0123456789abcdef0123456789abcdef01234567"

    @classmethod
    def setUpClass(cls):
        text = (REPO / ".github" / "workflows" / "pr-checks.yml").read_text()
        cls.job = text.split("\n  scope:\n", 1)[1].split("\n  checks:\n", 1)[0]
        rest = text[text.index("      - id: paths\n"):]
        end = re.search(r"\n(?:      [-#] |  [A-Za-z0-9_-]+:\n)", rest)
        cls.text = rest[:end.start()] if end else rest
        lines = cls.text.split("        run: |\n", 1)[1].splitlines()
        assert all(not line or line.startswith(" " * 10) for line in lines), cls.text
        cls.script = "".join(line[10:] + "\n" for line in lines)

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp)
        self.repo = self.tmp / "repo"
        self.repo.mkdir()
        self.env = {**os.environ, "GIT_CONFIG_GLOBAL": os.devnull, "GIT_CONFIG_NOSYSTEM": "1",
                    "GIT_AUTHOR_NAME": "gate", "GIT_AUTHOR_EMAIL": "gate@example.invalid",
                    "GIT_COMMITTER_NAME": "gate", "GIT_COMMITTER_EMAIL": "gate@example.invalid",
                    # No background gc or maintenance: a detached one still writing a
                    # pack (.tmp-*-pack-*.rev) when the cleanup's rmtree walks the repo
                    # failed a test that had passed (PR #55's first run).
                    "GIT_CONFIG_COUNT": "3",
                    "GIT_CONFIG_KEY_0": "gc.auto", "GIT_CONFIG_VALUE_0": "0",
                    "GIT_CONFIG_KEY_1": "gc.autoDetach", "GIT_CONFIG_VALUE_1": "false",
                    "GIT_CONFIG_KEY_2": "maintenance.auto", "GIT_CONFIG_VALUE_2": "false"}
        self.git("init", "-q")
        self.readme = self.commit("README.md")
        self.kotlin = self.commit("sharedUI/src/commonMain/kotlin/Shared.kt")
        self.pin = self.commit("scripts/cores-pins.sh")

    def git(self, *args, input=None):
        return subprocess.run(["git", *args], cwd=self.repo, env=self.env, check=True,
                              capture_output=True, text=True, input=input).stdout.strip()

    def commit(self, path):
        file = self.repo / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(f"{path}\n")
        self.git("add", path)
        self.git("commit", "-q", "-m", path)
        return self.git("rev-parse", "HEAD")

    def main_at(self, commit):
        """origin/main where actions/checkout's fetch-depth: 0 puts it."""
        self.git("update-ref", "refs/remotes/origin/main", commit)

    def shared_kotlin(self, head, pr_base="", before="", ref="refs/heads/feature"):
        """The step's shared_kotlin output with HEAD at `head`."""
        self.git("checkout", "-q", "--detach", head)
        output, summary = self.tmp / "output", self.tmp / "summary"
        output.write_text("")
        summary.write_text("")
        (self.tmp / "paths.sh").write_text(self.script)
        env = {**self.env, "PR_BASE": pr_base, "PUSH_BEFORE": before, "PUSH_REF": ref,
               "DEFAULT_BRANCH": "main",
               "GITHUB_OUTPUT": str(output), "GITHUB_STEP_SUMMARY": str(summary)}
        # What the runner runs for a run: block with no shell: key (bash -e {0}).
        r = subprocess.run(["bash", "-e", str(self.tmp / "paths.sh")],
                           cwd=self.repo, env=env, capture_output=True, text=True)
        self.assertEqual(0, r.returncode, r.stderr)
        outputs = dict(line.split("=", 1) for line in output.read_text().splitlines())
        return outputs["shared_kotlin"]

    def test_the_step_reads_the_pushs_before_and_the_prs_base(self):
        self.assertIn("          PR_BASE: ${{ github.event.pull_request.base.sha }}\n", self.text)
        self.assertIn("          PUSH_BEFORE: ${{ github.event_name == 'push' && github.event.before || '' }}\n", self.text)
        self.assertIn("          PUSH_REF: ${{ github.event_name == 'push' && github.ref || '' }}\n", self.text)
        self.assertIn("          DEFAULT_BRANCH: ${{ github.event.repository.default_branch }}\n", self.text)
        self.assertNotIn("${{", self.script)
        # The runner's bash -e {0}, which the test above runs, holds only
        # while the step names no shell of its own.
        self.assertNotIn("shell:", self.text)
        # before and origin/<default> can be compared with only when the clone
        # has the history and every branch.
        self.assertIn("fetch-depth: 0", self.job)

    def test_a_push_is_compared_with_the_tip_before_it_not_with_its_last_commit(self):
        # Nor with main, which this branch left before the shared Kotlin.
        self.main_at(self.readme)
        self.assertEqual("true", self.shared_kotlin(self.pin, before=self.readme))
        self.assertEqual("false", self.shared_kotlin(self.pin, before=self.kotlin))

    def test_a_new_branchs_first_push_is_compared_with_where_it_leaves_main(self):
        # feat/salutejazz-client's first push: shared Kotlin, then a last
        # commit that touches none of it.
        self.main_at(self.readme)
        self.assertEqual("true", self.shared_kotlin(self.pin, before=self.ZERO))
        self.main_at(self.kotlin)
        self.assertEqual("false", self.shared_kotlin(self.pin, before=self.ZERO))

    def test_a_force_pushs_lost_tip_is_compared_with_where_it_leaves_main(self):
        self.main_at(self.readme)
        self.assertEqual("true", self.shared_kotlin(self.pin, before=self.ABSENT))

    def test_a_tag_on_main_has_nothing_past_main_to_compile(self):
        # The nightly tag is deleted and made again, so its before is zero;
        # a release tag is new. HEAD~1 alone would compile this one again.
        self.main_at(self.pin)
        self.assertEqual("false", self.shared_kotlin(self.kotlin, before=self.ZERO, ref="refs/tags/nightly"))
        self.main_at(self.readme)
        self.assertEqual("true", self.shared_kotlin(self.pin, before=self.ZERO, ref="refs/tags/v1.0.0"))

    def test_main_itself_without_a_usable_before_falls_back_to_the_last_commit(self):
        # Compared with itself main would never compile anything.
        self.main_at(self.kotlin)
        self.assertEqual("true", self.shared_kotlin(self.kotlin, before=self.ABSENT, ref="refs/heads/main"))
        self.main_at(self.pin)
        self.assertEqual("false", self.shared_kotlin(self.pin, before=self.ABSENT, ref="refs/heads/main"))

    def test_a_main_with_no_common_history_falls_back_to_the_last_commit(self):
        tree = self.git("mktree", input="")
        self.main_at(self.git("commit-tree", tree, "-m", "unrelated"))
        self.assertEqual("true", self.shared_kotlin(self.kotlin, before=self.ZERO))
        self.assertEqual("false", self.shared_kotlin(self.pin, before=self.ZERO))

    def test_without_main_in_the_clone_a_zero_sha_falls_back_to_the_last_commit(self):
        self.assertEqual("true", self.shared_kotlin(self.kotlin, before=self.ZERO))
        self.assertEqual("false", self.shared_kotlin(self.pin, before=self.ZERO))

    def test_a_before_the_clone_does_not_have_falls_back_to_the_last_commit(self):
        # A force push's old tip is not fetched by fetch-depth: 0; here there
        # is no origin/main to compare with either.
        self.assertEqual("true", self.shared_kotlin(self.kotlin, before=self.ABSENT))
        self.assertEqual("false", self.shared_kotlin(self.pin, before=self.ABSENT))

    def test_a_first_commit_with_nothing_to_compare_with_runs_apple(self):
        self.assertEqual("true", self.shared_kotlin(self.readme, before=self.ZERO))

    def test_a_pull_request_is_compared_with_its_base_whatever_before_says(self):
        self.main_at(self.readme)
        self.assertEqual("false", self.shared_kotlin(self.pin, pr_base=self.kotlin, before=self.readme, ref=""))
        self.assertEqual("true", self.shared_kotlin(self.pin, pr_base=self.readme, before=self.kotlin, ref=""))


if __name__ == "__main__":
    unittest.main()
