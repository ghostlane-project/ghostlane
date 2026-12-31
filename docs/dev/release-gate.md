# The release gate

`release.yml` runs the gate before any platform builds. A red or cancelled gate builds and
publishes nothing. Every release carries the gate's report.

The workflow is `.github/workflows/gate.yml`. Every name of the engine's flags and
environment is in `scripts/gate-run.sh` and nowhere else.

## What it checks

Real traffic through real services, with a server the suite starts on the runner (the
scenarios S0 to S7, their limits and the report format are the engine's: `docs/gate.md` in
[ghostlane-project/olcrtc](https://github.com/ghostlane-project/olcrtc)).

| Job | What | Rooms |
|---|---|---|
| `resolve` | the engine commit, the mode and the legs | none |
| `unit` | `go test -race ./...` of the engine, default and lean builds | none |
| `suite` | the engine's own clients (`cli` and `mobile` flavours), one leg per provider: `jitsi`, `mtslink` | live |
| `fakes` | the shipped `ghostlane-engine` (client `rust`) against fake SaluteJazz, VK Calls, MTS Link, DION, Kontur Talk and Telemost | none |
| `rust_live` | the shipped `ghostlane-engine` in live rooms, S0 to S3: `dion`, `ktalk`, `vkteams`, `bitrix24`; `ktalk` also runs S8R, the relay cell, on a second build with a test relay | live |
| `panels` | the newest S-UI, 3x-ui, Remnawave, RosPanel and Marzban, each with a customer, and a test subscription on ProofKit: the app reads the list as the panel was told, and a page comes through its servers ([The panels](#the-panels)) | none |
| `verdict` | merges the reports, compares with the previous release, leak-checks, uploads `Ghostlane-gate-report`, decides | none |

The Go engine pinned in `scripts/cores-pins.sh` is what the server side runs; no app ships
it. What ships is checked by `fakes` and `rust_live`.

Four providers are walked only when a manual run names them. Three of them cannot pass for a
reason no release fixes: `wbstream` (answers every join 401), `salutejazz` (no anonymous
rooms) and `vkcalls` (no guests). `telemost` carries again since the engine says of few frames
that they are keyframes ([olcrtc#113](https://github.com/ghostlane-project/olcrtc/pull/113)),
and joins the release's legs once lists hand out its rooms again.

## When it runs

| Mode | Trigger |
|---|---|
| `release` | `release.yml`, before every build |
| `scheduled` | daily, 04:17 UTC; blocks nothing |
| `pin` | a push that changes the engine pin or the gate, on any branch outside `rust/` |
| `manual` | Actions, **Release gate**, **Run workflow** |

A **dry** run joins no room: a release that signs nothing, and any run on a branch under
`rust/` that no caller started. It walks the `fakes` job only and writes the skipped report
with a fixed reason.

A run that leaves out a default leg, or narrows the transports, is labelled limited and is
never a release gate.

## Reading a red one

The `Verdict` job's summary has the header (mode, app version, engine commit), one row per
leg, and the engine's table. Its last step lists every reason:

- a unit test failed, or a leg failed or was cancelled;
- a cell failed that is not a known failure. A known one (`internal/gate/known.go` in the
  engine) shows as `fail (known: #N)` and does not count;
- a planned cell did not run: a missing secret, a timeout or a crash;
- a report was rejected (another schema, commit or target);
- no cell of the client `rust`, or the `fakes` job failed;
- the `panels` job failed: its own summary names the panel and what was wrong;
- the merge, the leak check or the upload failed;
- a regression at severity `fail`. Releases run at `warn`: a throughput drop or memory rise
  of more than 25 %, or a pass that became a fail, is printed and does not fail.

A cell is `platform/provider/transport/client/scenario`, for example
`engine-linux/mtslink/vp8channel/mobile/S2`. Logs and reports of a leg are in the artifact
`gate-leg-<provider>` (14 days), the Rust live leg's in `gate-rust-live-<carrier>`.

If all cells of a leg fail at the join, the room is gone or the service refuses it: put a
working room first in the secret. If the daily run turns red and the pin did not change,
something outside changed. A changed service API or limit probably breaks the released app
too.

## Running a leg by hand

- **Engine legs.** Actions, **Release gate**, **Run workflow**. `providers` picks the legs
  (`jitsi`, `telemost`, `wbstream`, `salutejazz`, `vkcalls`, `mtslink`), `transports` narrows
  them, `engine_ref` gates another engine commit than the pin. Pick transports every chosen
  provider carries, or the engine refuses the plan. `videochannel` runs only when named.
- **Rust live legs.** The workflow `gate-rust-live.yml`, **Run workflow**, with `providers`
  (`dion`, `ktalk`, `vkteams`, `bitrix24`, `jitsi`, `telemost`, `salutejazz`, `vkcalls`, `mtslink`) and,
  if wanted, `pin`. It joins live rooms at once, on GitHub's runners.
- **Fakes.** The workflow `gate-fakes.yml`, with `pin=<sha>` for another core commit.
- **The panels.** The workflow `panels.yml`, **Run workflow**, on the branch to check.

## The panels

Sellers hand out their lists from a panel, so a panel's update must not surprise the app.
`panels.yml` starts each panel from its **newest** image on a throwaway machine
(`scripts/panels/lab.py`), makes a customer with a traffic limit, an end date and a device
limit, and opens every kind of server the panel has. Then:

1. `LivePanelsTest` adds each list as a person does and writes down what the app read, with
   the config the core would be started from for every server.
2. `scripts/panels/judge.py` holds that against what the panel was told, and fetches a page
   through every server. The same config with its server's address changed to one where nobody
   is must bring nothing.

The kinds the app opens include TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE:

| Panel | Of these, what the run opens | How the app is given it |
| --- | --- | --- |
| S-UI | TUIC, AnyTLS | lines of the list, with the pin of its own certificate |
| 3x-ui | TUIC, WireGuard, AmneziaWG, MASQUE (it has no AnyTLS) | lines of the list; AmneziaWG as a `vpn://` line |
| RosPanel | plain WireGuard | a `.conf` from the customer's page, added as a list of its own |
| Remnawave, Marzban | none | their lists have no line for any of these |

- **A 3x-ui TUIC server with a certificate it signed itself** needs a host with "allow insecure": the
  panel's `tuic://` line carries no pin.
- **AmneziaWG** is opened twice on 3x-ui: as its page fills a new server in, which is version 3.1,
  and by its 2.0 preset. RosPanel gives this app no AmneziaWG and no AnyTLS line.
- **A kind of server the app does not open** is in `NOT_CARRIED` (`lab.py`), and the app has to
  count its lines as left out. When the app learns one, take it off that list: from then on its
  server is dialled like the others.
- **A panel whose newest image does not come up**, or whose own set-up changed, is started from
  the image in `scripts/panels/known-good.json`. A release then goes on with a warning; the daily
  run is red, so that somebody mends the set-up.
- **Marzban** runs with the newest Xray, put where its own `marzban core-update` puts it. Its image
  holds 24.12.31, which refuses XHTTP to every client since 25.1.30. With a core from 25.8.29 on the
  panel wants `publicKey` in every inbound's `realitySettings`.
- **ProofKit** is a service with no image to start. Its job reads a test subscription on a machine
  of its own and prints kinds and counts, never a name, an address or a word of the list.
- The panels are other people's images, with the first passwords every copy has. They run only on
  GitHub's machines, which are thrown away; the machine takes no connection from outside, and the
  job holds no secret. Never start `lab.py` on a machine that is kept.

## Skipping the gate

Dispatch `release.yml` with `gate: skip` and a `gate_reason`. Without a reason the gate
fails. The builds then run, and the release notes say that the engine was not gated and why.
A skipped report is never used as a baseline. Use it for an outage outside the app, not for
a red cell you dislike: that cell is what a person would have met.

The baseline for the comparison is the newest earlier release with a `gate-report.json` of
schema 1 that is not a skipped one and planned at least one cell
(`scripts/gate-previous-report.sh`).

## Secrets

| Secret | Leg | What it holds (the gate joins the first entry) |
|---|---|---|
| `GATE_MTSLINK_ROOMS` | `mtslink` | join links of a permanent meeting, `https://<host>/j/<owner>/<event>` |
| `GATE_DION_ROOMS` | `dion` | event links, `https://dion.vc/event/<slug>`, `dion://<slug>` or the slug |
| `GATE_KTALK_ROOMS` | `ktalk` | `https://<space>.ktalk.ru/<room>`, host in lower case |
| `GATE_VKTEAMS_ROOMS` | `vkteams` | `https://calls.myteam.mail.ru/join/<hash>`, calls that let guests in |
| `GATE_BITRIX24_ROOMS` | `bitrix24` | `https://<portal>/video/<alias>`, a conference nothing else uses |
| `GATE_BITRIX24_SESSION` | `bitrix24` | a signed-in session of the portal, the value of a `Cookie` header |
| `GATE_BITRIX24_GUESTS` | `bitrix24` | optional: values of `BITRIX_CALL_HASH`, so that the client comes back as the same guest (a conference takes about 200 guests for good) |
| `GATE_TELEMOST_ROOMS` | `telemost`, by hand | room ids or links |
| `GATE_WBSTREAM_ROOMS`, `GATE_WBSTREAM_TOKEN` | `wbstream`, by hand | room ids; an account's access token for the server's side |
| `GATE_VKCALLS_ROOMS` | `vkcalls`, by hand | call join links of a call that already runs through the service's media server |
| `PANELS_PROOFKIT_LIST` | `panels` | the address of a test subscription on ProofKit's network, with a traffic limit, an end date and room for one device |

`jitsi` and `salutejazz` need none.

- Commas or newlines separate entries. An id or host is at least 6 characters, a token at
  least 16, a space's or portal's label at least 3: a shorter mask would shred the logs.
- Set a secret from standard input, never on a command line:
  `gh secret set GATE_MTSLINK_ROOMS --repo ghostlane-project/ghostlane`.
- A secret reaches only the steps of its own leg. Every value is masked first
  (`scripts/gate-mask.sh`), and everything uploaded is scrubbed and then verified
  (`scripts/gate-scrub.py`). The repository is public, and so is every artifact.
- The engine's repository runs the same suite with its own secrets. The two must not share a
  room: two servers in one room knock each other out, and a concurrency group does not reach
  across repositories.

## One run per room

Every live leg is in the group `ghostlane-gate-<provider>` and is never cancelled for a newer
run. GitHub keeps one job waiting per group, so a third run cancels the waiting one, and a
release whose leg was cancelled fails: run it again. Avoid starting a release at 04:17 UTC.

A leg takes up to 80 minutes; a typical gate takes 15 to 20.

## The jitsi leg's own server

The `jitsi` legs start a Jitsi Meet inside their own job (`scripts/gate-jitsi.sh up`), with a
certificate made for the job, so no server is kept and there is no secret. The Rust client
has its own roots, so its `jitsi` leg builds one more engine with `olc-net/tls-test-pin`; every
other leg runs the engine as it ships. The job needs `sudo` and Docker, so it always runs on
GitHub's runner.

## Where the legs run

On GitHub's runners, except the providers named in the repository variable
`GATE_OWN_RUNNER_PROVIDERS` (comma-separated). Those run on the project's own runner
(labels `self-hosted`, `gl-gate`) in Europe: the path from GitHub's runners to some of the
services is slow and loses packets, and some services cut connections from foreign hosting
ranges. The runner takes a job only from the workflows and refs in
`scripts/gate-runner/allowed-workflows`; from any other ref every leg stays on GitHub's. It
runs one job at a time. Empty the variable to move every leg back.

The runner serves a public repository, so the server is protected from the job: the
repository asks for approval before an outside contributor's workflow runs, a hook on the
runner ends a job it does not expect, and a job runs as an unprivileged user in a namespace
with no access to the server's own network, starting from an empty volume.
`scripts/gate-runner/install.sh` installs it, `register.sh` registers it, `check.sh` proves
the sandbox (run it after any change there), `runner-update.sh` updates it daily. A newer
ref that releases is added to `OWN_RUNNER_REFS` in `scripts/gate-resolve.sh` and to
`allowed-workflows`, then `install.sh` again.

## Re-pinning the engine

`OLCRTC_VERSION` in `scripts/cores-pins.sh` is the engine commit the gate tests.

1. Run the gate by hand with `engine_ref=<candidate>`.
2. When it is green, set `OLCRTC_VERSION` to `v0.0.0-<commit time in UTC,
   yyyymmddhhmmss>-<first 12 hex>`.
3. Push. The gate runs in `pin` mode (not from a branch under `rust/`).

Pin a commit that is on the engine's `proofkit` branch: GitHub keeps a commit that no branch
reaches only for a while.

## Files

| File | Role |
|---|---|
| `scripts/olcrtc-pin.sh` | the pin, or a ref, to a full commit |
| `scripts/gate-resolve.sh` | mode, commit, legs, the check of a leg's secrets |
| `scripts/gate-run.sh` | every engine name: unit, plan, run, render, compare |
| `scripts/gate-fakes.sh` | the `fakes` job |
| `scripts/gate-mask.sh`, `gate-scrub.py` | secrets out of logs and artifacts |
| `scripts/gate-merge-reports.py` | merging the reports, and the decision |
| `scripts/gate-previous-report.sh`, `gate-api.sh` | the baseline; reading GitHub's API |
| `scripts/panels/` | the panels: starting them, judging, the tests of the judge |
| `scripts/gate-runner/` | the project's own runner |
| `scripts/test_gate_scripts.py` | offline tests of all of the above |
