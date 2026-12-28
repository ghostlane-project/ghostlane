# The release gate

Before any platform builds, `release.yml` runs the engine the app pins the way
users break it: the engine's unit tests, then the engine's release suite
(`internal/gate`) against the real relays, with a server the suite starts on the
runner. A red or cancelled gate builds nothing and publishes nothing. Every
release carries the gate's report, and the next release is compared with it.

The workflow is `.github/workflows/gate.yml`. `release.yml` calls it; it also
runs on its own every day, on a push that changes the pin or the gate, and by
hand.

> **Current state (2026-09-18).** The pin, `aaffe1e0`, predates the release
> gate: the engine revision has no `internal/gate`, and the gate's first job
> fails with a message that says so. Until the pin moves to an engine commit
> that carries the gate (see [Re-pinning](#re-pinning)), a release passes only
> with `gate: skip` and a reason.

## What runs

| Job | What | Secrets |
| --- | --- | --- |
| `resolve` | Resolves the engine revision to a full commit, checks that it carries `internal/gate` and `cmd/gate-report`, and decides the mode and the legs | none |
| `unit` (x2) | `go test -race ./...` of the engine, default build and lean build | none |
| `suite` (x2) | One leg per provider: `jitsi`, `mtslink`; `telemost`, `wbstream`, `salutejazz` and `vkcalls` only when a manual run names them (Telemost: [olcrtc#58](https://github.com/ghostlane-project/olcrtc/issues/58); SaluteJazz and VK Calls: see below) | that provider's own (`jitsi`, and `salutejazz` when named, have none) |
| `fakes` | The Rust client: the shipped `ghostlane-engine`, built from the core at the pin, runs the engine's suite as the client `rust` against the five fake carriers (SaluteJazz, VK Calls, MTS Link, DION, Kontur Talk). No room, no secret. It runs in every run that is not skipped by request, a dry run included | none |
| `rust_live` (x1) | The Rust client in the live rooms (`gate-rust-live.yml`): the shipped `ghostlane-engine` runs the engine's suite as the client `rust`, scenarios S0 to S3 and the Go legs' thresholds, in the first room of the pool. The release gate runs `dion`, `ktalk`, `vkteams` and `bitrix24` (`gate.yml` passes `providers: dion,ktalk,vkteams,bitrix24`); `ktalk` has one cell more, S8R, the relay cell, which runs on a second build of the engine with the test relay (below). The legs for `jitsi`, `salutejazz`, `vkcalls` and `mtslink` are held and a hand run of `gate-rust-live.yml` can name them. Same three guards as `suite`, and the same per-carrier concurrency group | `GATE_DION_ROOMS`, `GATE_KTALK_ROOMS`, `GATE_VKTEAMS_ROOMS`, `GATE_BITRIX24_ROOMS` and `GATE_BITRIX24_SESSION`, handed by `gate.yml`'s call, each to its own carrier's leg |
| `verdict` | Merges the legs, folds in the Rust client, compares with the previous release, renders the markdown, leak-checks it, uploads `Ghostlane-gate-report`, decides | none |

SaluteJazz is not among the legs of a run that names no provider (a release,
the daily run, a pin push, a manual run with no providers). On 2026-11-29
SaluteJazz stopped making rooms for guests without an account: the service
answers `403 {"code":"FORBIDDEN","message":"anonymous rooms are disabled"}`, and
its site says only authorised users create rooms. The leg makes its own
anonymous rooms at run time, so since then it can only fail, for a reason no
release fixes. A manual run can still name `salutejazz`; leaving it out does not
make a run limited. The `fakes` job still runs the Rust client against
SaluteJazz's fake carrier, which needs no real room.

VK Calls is not among those legs either. On 2026-12-02 VK stopped admitting
guests to calls: it ended the guests' sessions call by call, and it answers a
guest's preview of a call (`messages.getCallPreview`) with error 960, "Call
requires auth: anonymous calls are disabled", for every link tried, from every
address tried. The leg joins a call as a guest, server and clients alike, so
since then it can only fail, for a reason no release fixes. A manual run can
still name `vkcalls`; leaving it out does not make a run limited. The `fakes`
job still runs the Rust client against VK Calls' fake carrier.

Each suite leg runs the same steps:

1. A dry run of each flavour writes its plan, the cells it owes. No secret goes
   into the dry run.
2. The leg's secrets are checked. A missing or malformed one fails the leg. The
   message names the secret and the entry's position, never a value.
3. The **cli** flavour runs in a `go test` process built with no tags, which is
   what the desktop ships (`./cmd/olcrtc`, no tags).
4. The **mobile** flavour runs in a separate process built with `-tags
   olcrtc_lean`, which is what Android and iOS ship (`mobile.Runtime` with the
   phone's memory limits). It runs even when the cli flavour was red. The
   phone's memory settings apply to this process only (engine plan A8).
5. Everything under `gate-artifacts/`, which holds the leg's directory and is
   the upload's root, is scrubbed and then verified clean. Only then is it
   uploaded.

The two flavours of a leg run one after the other in the same room. That is why
one room per provider is enough. The `salutejazz` leg, when a manual run names it, has no pool: the suite
makes a fresh room per pair through Sber's anonymous create call, the one the
engine's `salutejazz` auth provider makes, so it needs no secret and leaves its
rooms behind (Sber has no delete). The `vkcalls` leg, when a manual run names it, joins a VK Calls link as a
guest, server and clients alike, so its one secret is the room. The `mtslink`
leg does the same with the join link of an MTS Link permanent meeting.

The `wbstream` leg is not among the default ones. WB Stream closed to the
public on 2026-10-10 and answers every join `401`, so the leg can only fail,
and a red leg is a red gate. A release, the daily run, a pin push and a manual
run that names no providers leave it out. A manual run that names `wbstream`
still walks it, with its secrets, as before.

The target is **local**: the suite builds `cmd/olcrtc` and starts it as the
server for each provider and transport pair, then points the client at it
through the real relay. The load scenarios (S0 to S7), their thresholds and the
report format belong to the engine. See `docs/gate.md` in
`ghostlane-project/olcrtc`, and `internal/gate/thresholds.go` for the numbers.

## When it runs

| Mode | Trigger | Notes |
| --- | --- | --- |
| `release` | `release.yml`, job `gate`, before every build | Every build job and `publish-nightly` need it |
| `scheduled` | Daily, 04:17 UTC | A canary. It blocks nothing. Named so to avoid `nightly`, which is `release.yml`'s rolling release tag |
| `pin` | A push to any branch that changes `scripts/cores-pins.sh`, `scripts/olcrtc-pin.sh`, `scripts/gate-*` or `gate.yml` | Runs once per push. Tag pushes never trigger it. `pr-checks.yml` does not run the gate |
| `manual` | Actions → Release gate → Run workflow | `engine_ref` gates a candidate commit, branch or tag instead of the pin. `providers` and `transports` narrow the run, which is then labelled limited and is never a release gate. `providers` is also the one way to walk `wbstream`, `telemost`, `salutejazz` or `vkcalls` |

`providers` left empty is the two default legs. A run that leaves one of them
out is limited, whatever else it names; `wbstream`, `telemost`, `salutejazz` or
`vkcalls` named beside both is one more leg and limits nothing. A manual run
that names only one of those four is limited, because it leaves the default
legs out.

`transports` is passed to every chosen provider. Pick transports each of them
carries: Telemost has `vp8channel` and `videochannel`; WB Stream has
`vp8channel`, `videochannel` and `seichannel`; SaluteJazz has `datachannel`
alone (Sber admits a guest to data channels only); VK Calls has `vp8channel`
alone; MTS Link has `vp8channel` alone; Jitsi has all four. Otherwise the
engine refuses the plan. `videochannel` runs only when named here: the default
plan leaves it out because it moves about 7.5 KiB/s, too little for the 5 MB
transfers of S0, and the phone build does not link it.

## Reading a result

- **The run's summary.** The `Verdict` job writes a header with the mode, the
  app version, the engine commit (and whether it is the pin and on `proofkit`),
  and one row per leg and flavour. Below the header come the engine's table
  (`gate-report render`) and the comparison. Each leg adds one line per flavour.
- **A release.** Its notes have a `### Gate` section with the same markdown.
  Its assets include `gate-report.json` and `gate-report.md`.
- **Artifacts.**
  - `Ghostlane-gate-report` holds the merged report and markdown, with default
    retention. Its name matches `Ghostlane-*`, which is how `publish-nightly`
    picks it up.
  - `gate-leg-<provider>` holds `<provider>/cli/` and `<provider>/mobile/`:
    each flavour's plan, report and scrubbed logs, and the memory samples. It
    is kept for 14 days and is never a release asset. `Verdict` downloads
    every leg's artifact merged into one directory, so a run with one leg
    lays out like a run with five.

A cell is `platform/provider/transport/client/scenario`, for example
`engine-linux/telemost/vp8channel/mobile/S2`. Nothing in a cell name, a report
or a log names a room.

### The Rust client

The gate's client is moving from Go to the Rust core (decision D12). The Go
flavours, `cli` and `mobile`, stay until the last Go client leaves; the `rust`
flavour is already part of every verdict.

- The `fakes` job is `.github/workflows/gate-fakes.yml`, called by `gate.yml` (it reads the
  core's pin, so it has the pin in its paths and a `pin` input; the gate's own file keeps
  the gate's). It checks the core out at the pin of `scripts/ghostlane-core-pin.sh`
  (`scripts/rust-core-checkout.sh`), builds `ghostlane-engine` with `boring` as it
  ships, and runs `scripts/gate-fakes.sh`. That script calls the core's own
  `olc/interop` harness for each carrier: the Go server at the harness's engine
  pin, a fake room, and the engine behind a shim that turns the gate's client
  config into the engine's session file. One `gate-report.json` per carrier is
  uploaded as `gate-fakes`.
- `gate-merge-reports.py rust` folds those reports into the gate report: the
  cells keep the engine's ids (`<fake>-linux/<carrier>/<transport>/rust/<scenario>`),
  and each carrier is a leg with client `rust` and build `ghostlane-engine`. A
  carrier with no report, or one whose target, client or cells are wrong, becomes
  one marker cell, `<fake>-linux/<carrier>/*/rust/*`, failed as `did not run`.
- The `rust_live` job is `.github/workflows/gate-rust-live.yml`, called by `gate.yml`
  behind the three guards of a suite leg (a dry run, a skip by request and a run
  nobody called on a branch under `rust/` join no room). One job builds the engine
  as it ships; one leg per carrier the Rust client has runs `scripts/gate-run.sh
  run-rust`, which takes the core's own `olc/interop` overlay on the engine at the
  harness's pin and runs its live step (`TestGateRustLive`) with the Rust client
  alone (the shim of the fakes in front of the engine), S0 to S3, in the first
  entry of the carrier's pool (`GATE_DION_ROOMS`, `GATE_KTALK_ROOMS`, `GATE_VKTEAMS_ROOMS` and
  `GATE_BITRIX24_ROOMS` for the release gate's four legs; `GATE_VKCALLS_ROOMS`, `GATE_MTSLINK_ROOMS` for a hand run of
  the held legs; SaluteJazz makes its room, and Jitsi's leg starts its own server). A `GATE_DION_ROOMS` entry is DION's
  event link (`https://dion.vc/event/<slug>`), or `dion://<slug>`, or the bare slug;
  the gate joins the first. Its mask and scrub cover the link, the slug,
  `dion://<slug>` and the link built from the slug (`gate-resolve.sh check dion`
  refuses any other shape without printing it). A `GATE_KTALK_ROOMS` entry is a
  Kontur Talk room's link, `https://<space>.ktalk.ru/<room>`, with `https://`, the
  host in lower case and nothing behind the room; the gate joins the first. Its
  mask and scrub cover the link, `<host>/<room>`, the host, the space's label (the
  host's first label), the room and the room in lower case, and the scrub also
  takes a conference id, a `sessionToken=` value and an `Authorization: Session`
  credential whatever the entries are (`gate-resolve.sh check ktalk` refuses any
  other shape without printing it, and a room shorter than 6 characters or a
  label shorter than 3, which are too short to mask). A `GATE_VKTEAMS_ROOMS`
  entry is a VK Teams join link, `https://calls.myteam.mail.ru/join/<hash>`,
  with nothing but a slash behind the hash; its mask covers the link and the hash,
  each also lower-cased and percent-encoded, and the scrub takes both in any
  case and encoding (`gate-resolve.sh check vkteams` refuses any other shape, and
  a hash shorter than 6 characters). A `GATE_BITRIX24_ROOMS` entry is a
  conference's link, `https://<portal>/video/<alias>`, the portal a bitrix24
  host and nothing but a slash behind the alias. The entry names a company's
  portal, so the mask and the scrub cover the link, `<host>/video/<alias>`,
  `<host>/<alias>`, the host, its first label and the alias, each as written,
  lower-cased and percent-encoded. `GATE_BITRIX24_SESSION` is a signed-in
  session of that portal, a `Cookie` header's value (`NAME=value; NAME=value`):
  the server is the conference's host and asks the portal for its pair with it,
  the client is a guest. It is masked and scrubbed whole and, each on its own,
  every cookie value of 8 characters or more, as written, percent-decoded and
  percent-encoded (`gate-resolve.sh check bitrix24` refuses a value that is no
  such header, or has no value that long, without printing it). The thresholds
  are the suite's own: the same code reads them for both clients. The leg shares the
  concurrency group `ghostlane-gate-<carrier>` with the Go leg, so the two clients
  never join one room at once, and a dispatch of it by hand waits for a release's
  leg. Its report is scrubbed like a Go leg's and uploaded as
  `gate-rust-live-<carrier>`.
- The Rust client carries SaluteJazz and Jitsi over datachannel alone (it has no
  seichannel and no Jitsi vp8channel), so those two legs name that transport; VK Calls
  and MTS Link have the one transport the Go legs run; DION and VK Teams have
  `vp8channel` alone, and Kontur Talk and Bitrix24 have `datachannel` alone, each
  named by its leg. The Go legs' Jitsi seichannel and vp8channel cells have no Rust
  counterpart.
- The live step is the core's overlay (`olc/interop`, `TestGateRustLive`), so the
  core's pin must hold the commits that let it run a carrier (VK Teams, for one,
  since xray-rust `3a537746`). A leg whose core refuses the carrier fails as
  `did not run`.
- **The relay cell.** The gate judges what ships, so S0 to S3 of every carrier run on
  the engine built as the app ships it, with no test feature (Jitsi's leg apart:
  "The jitsi leg's own server"). Kontur Talk's relay
  cell, S8R, needs the engine's test relay, so `gate-rust-live.yml` makes a second build with it, as an incremental
  build on the first, only when the run names `ktalk`, and keeps it as a second
  file (`ghostlane-engine-relay`). `gate-run.sh run-rust` takes it as a fourth
  argument and runs S8R alone on it, in the same room, after the first run (also
  after a failed one); the relay run's report is joined into the leg's by
  `gate-merge-reports.py join-relay`, and a relay run that left none, or one that
  holds any other cell, becomes a failed S8R cell: the leg never passes by leaving
  it out. A test holds the feature to that one build step: of the workflows, only
  `gate-rust-live.yml` names it, and `release.yml` and `core-build.yml` never do.
- `gate-merge-reports.py rust-live` folds those reports in beside the fakes' and the
  Go cells: ids `engine-linux/<carrier>/<transport>/rust/<scenario>` (the Go legs'
  own, with the client `rust`), one leg per carrier with `live: true`; a carrier
  with no usable report becomes the marker cell `engine-linux/<carrier>/*/rust/*`,
  failed as `did not run`. `decide` fails a live job that failed or was cancelled.
- `decide` fails a report that has no cell of the client `rust`, and a `fakes` job
  that did not succeed. It is not asked of a gate skipped by request, which is no
  gate. A dry run is not skipped by request: its skipped report takes the fakes
  leg's cells as well, and it fails on the same two reasons and on a failed
  `rust` cell. A dry run joins no live room, and this leg joins none.
- The harness serves with the engine at the core's `OLC_PIN` (`olc/interop/lib.sh`),
  which may not be the commit the live legs gate; check K7 holds that the two
  agree.
- Live rooms with the Rust client are not run here: they need the owner's word and
  run from the visapics box, never from this workflow.

### What makes it red

The last step of `Verdict` lists every reason that applies:

- An engine unit test failed, or a suite leg failed or was cancelled.
- A cell failed that is not a known failure. The engine lists the cells an
  open engine issue fails on every run (`internal/gate/known.go`): such a cell
  still runs and shows in the report with its issue, as `fail (known: #9)`,
  and counts in `failed_known`, not against the gate. A cell that did not run
  is never known. See "Known failures" in `docs/gate.md` in
  `ghostlane-project/olcrtc`.
- A planned cell did not run. The engine writes its report when the test
  binary exits, so a `go test -timeout` or a crash loses it. The leg's plan
  still names the lost cells, and the merge fails each of them as `did not run:
  the <provider>/<client> run wrote no report`. A flavour that left neither a
  plan nor a report fails as one marker cell, `engine-linux/<provider>/*/<client>/*`.
- A flavour's report was rejected: another schema, another engine commit,
  another target, or a cell listed twice or belonging to another leg.
- The report has no `rust` client, or the `fakes` job did not succeed, or one of
  the Rust client's cells failed (see "The Rust client").
- The merge, the Rust fold, the markdown, the leak check or the upload did not succeed.
- A regression against the previous release, at severity `fail`. Today the
  severity is `warn` (see below), so this never applies.

Nothing is skipped. A leg with a missing secret fails, and its planned cells
fail as `did not run`.

## Compared with the previous release

The baseline is the newest earlier release `vX.Y.Z` with a `gate-report.json`
asset that is:

- schema 1;
- for the local target;
- not a break-glass stub;
- planned at least one cell.

The release being made is never its own baseline. This covers a re-run after a
partial publish. At most five candidates are tried
(`scripts/gate-previous-report.sh`).

- **Local to local only.** Cell ids carry no target, so a local cell and a
  link cell with the same name would be compared as if they were one cell.
- **Severity `warn`** while the gate runs the local target only. A regression
  (throughput down or memory up by more than 25 %, or a pass turned into a
  fail) is printed in the table and does not fail the gate. The value is the
  literal `compare_severity: warn` in `release.yml`'s `gate` job. A
  reusable-workflow call cannot read `env`. Consider `fail` once LINK compares
  a fleet node release to release.
- **First gated release.** It reads "Compared with: nothing", which is not a
  failure. That release is the calibration run.

## Skipping (break-glass)

Dispatch `release.yml` with `gate: skip` and a `gate_reason`. The reason is
required, and the gate fails without one.

- `resolve` still resolves the engine revision. It does not require the gate at
  that revision, so a skip works while the pin predates the gate.
- `unit` and `suite` do not run.
- `Verdict` writes a skipped report and markdown and adds a warning to the run.
  The skipped report says "Gate skipped by request: `<reason>`. Engine
  `<commit>` was not gated".
- The gate job passes, so the builds run. The release's `### Gate` section
  shows that text, and `publish-nightly` repeats the warning.
- A skipped report is never a baseline.
- A partial platform run (`android`, `ios`) with `gate: skip` uploads to Play
  internal testing and TestFlight ungated.

Use it for emergencies, not for a red cell you dislike: that cell is what a user
would have hit.

## Secrets

| Secret | Leg | Required | What |
| --- | --- | --- | --- |
| `GATE_TELEMOST_ROOMS` | telemost | yes | Telemost room ids or links. The gate joins the **first** |
| `GATE_WBSTREAM_ROOMS` | wbstream | yes | WB Stream room ids. A room link works too: the engine keeps its last path segment. The gate joins the **first** |
| `GATE_WBSTREAM_TOKEN` | wbstream | yes | A WB Stream account access token. WB refuses a guest as the first participant of an idle room (`403 guests cannot create rooms`), so the suite's server signs in with it. The client stays a guest, as the app is |
| `GATE_VKCALLS_ROOMS` | vkcalls | yes | VK Calls join links, `https://vk.ru/call/join/<id>`. The gate joins the **first**. VK hands a call's first lone guest a peer-to-peer (DIRECT) call, where the engine cannot run; a call that has had three guests at once is served through VK's SFU for good, so warm a new link that way before it goes in here, and only ever leave it as its organizer, never end it for everyone (that kills the link for guests) |
| `GATE_DION_ROOMS` | dion (the Rust client's live leg only; no Go suite leg) | yes | DION event links, `https://dion.vc/event/<slug>`, `dion://<slug>` or the bare slug, nothing behind the slug. The gate joins the **first**; the release gate's one live Rust leg runs on it, so no second run may join it at once |
| `GATE_KTALK_ROOMS` | ktalk (the Rust client's live leg only; no Go suite leg) | yes | Kontur Talk room links, `https://<space>.ktalk.ru/<room>`: `https`, the host in lower case, nothing behind the room. The gate joins the **first**; the leg's two runs (S0 to S3, then S8R) use it one after the other, so no second run may join it at once. The space and the room are the secret, and so is the host |
| `GATE_VKTEAMS_ROOMS` | vkteams (the Rust client's live leg only; no Go suite leg) | yes | VK Teams join links, `https://calls.myteam.mail.ru/join/<hash>`, of calls that let guests in. The gate joins the **first**; no second run may join it at once |
| `GATE_BITRIX24_ROOMS` | bitrix24 (the Rust client's live leg only; no Go suite leg) | yes | Bitrix24 conference links, `https://<portal>/video/<alias>`. The gate hosts and joins the **first**. Each time a server joins, the portal gives it a new pair and the one before it for the same conference stops working, so the conference must be one that no other run and no server uses, in this repository or any other |
| `GATE_BITRIX24_SESSION` | bitrix24, as above | yes | A signed-in session of that portal, a `Cookie` header's value on one line, without the word `Cookie`. The stored login (`BITRIX_SM_UIDH` and `BITRIX_SM_UIDL`) is enough and lasts about a year; `PHPSESSID` runs out within a day. A portal that refuses it fails the leg |
| `GATE_BITRIX24_GUESTS` | bitrix24, as above | no | Guests of that portal the client comes back as: values of the cookie `BITRIX_CALL_HASH`, comma-separated; four are enough. A conference counts every guest that ever joined it and refuses new ones at about 200, for good; without the secret each client of each run is one more. The portal knows a guest for 360 days |
| `GATE_MTSLINK_ROOMS` | mtslink | yes | MTS Link join links, `https://my.mts-link.ru/j/<owner>/<event>`, and nothing behind the event. The gate joins the **first**. The meeting must be a permanent one («постоянная встреча»), which a guest enters with no organizer inside |

The two `wbstream` secrets are required by their leg, and that leg runs only
when a manual run names it: a release needs neither.

The `jitsi` leg has no secret: it starts its own server ("The jitsi leg's own
server", below).

The `salutejazz` leg, when a manual run names it, has no secret. Its rooms are made at run time, so no mask
can know them in advance: the engine's own scrubber withholds each room, its
code and its password in every log and report the suite writes, as it does the
per-pair keys, before `gate-scrub.py` runs.

Rules:

- **Format.** Commas or newlines separate entries, and whitespace is trimmed.
  Every room id and host must be at least 6 characters, and the token at least
  16. A mask shorter than that shreds every log line it matches, so a shorter
  value fails the check instead of running unmasked. An MTS Link entry is the join link as it is,
  `https://<host>/j/<owner>/<event>`, with each of its two ids at least 6
  characters: the mask and the scrubber take them from the last two path
  segments, so a link with `/session/<id>` behind the event, which the engine
  would also read, fails the check.
- **Two runs at once.** A live Rust leg is in the concurrency group
  `ghostlane-gate-<carrier>`: a second run's leg waits for the first. GitHub keeps
  one job waiting in a group, so a third replaces the waiting one, which ends
  cancelled and turns its run red. So a pool of one Bitrix24 conference is enough
  for this repository; the group does not reach another repository.
- **Which entry is used.** A leg always uses the first entry of its pool. Later
  entries are spares. To replace a room that stopped working, move a spare to
  the front. The engine picks from its pool by run number, which would differ
  between runs, so `scripts/gate-run.sh` hands it the first entry only.
- **Where they reach.** Only the steps that need them, through step `env`.
  Never job env, never a script's text, never argv: `gate-run.sh` exports them
  to `go test` under the engine's names. Each leg gets only its own provider's
  secrets, and the token reaches the wbstream leg only. `resolve`, `unit` and
  `verdict` hold none.
- **Masking.** In each leg, the first step that holds the secrets registers
  every entry, its query-less form, its last path segment, each Jitsi host with
  its port and without and the addresses it has, and the token with
  `::add-mask::` (`scripts/gate-mask.sh`), and of an MTS Link entry the segment
  before the last as well: the id of the account the room belongs to. GitHub
  masks only a secret's whole value, and a pool is a whole list.
- **What is uploaded.** Everything a leg uploads is scrubbed first
  (`scripts/gate-scrub.py`):
  - the secrets become `<room>`, `<jitsi-host>` and `<token>`, and a Bitrix24
    portal and its session `<bitrix24-host>`, `<session>` and `<cookie>`, in
    raw, JSON-escaped and percent-encoded forms;
  - every public address in a `jitsi` leg's files becomes `<jitsi-address>`: an
    ICE trace names the host by it. Other legs' files keep theirs, which say what
    relay a leg stood on;
  - the public address of the machine a leg ran on, which a trace calls `srflx`,
    becomes `<runner-address>`;
  - 64-hex keys become `<key>`;
  - the suite's own `gate-<12 hex>` room and channel names become `gate-<room>`;
  - JSON Web Tokens (a relay's session credentials) become `<jwt>`;
  - files other than `.json`, `.md`, `.log`, `.csv` and `.txt` are deleted.

  The directory is then re-read, and any residue fails the upload. The merged
  report is checked again before it becomes an artifact, a summary or a
  release asset. The repository is public, and so is every artifact.

Set them from standard input, never on a command line:

    gh secret set GATE_TELEMOST_ROOMS --repo ghostlane-project/ghostlane
    gh secret set GATE_WBSTREAM_ROOMS --repo ghostlane-project/ghostlane
    gh secret set GATE_WBSTREAM_TOKEN --repo ghostlane-project/ghostlane
    gh secret set GATE_VKCALLS_ROOMS  --repo ghostlane-project/ghostlane
    gh secret set GATE_MTSLINK_ROOMS  --repo ghostlane-project/ghostlane
    gh secret set GATE_VKTEAMS_ROOMS      --repo ghostlane-project/ghostlane
    gh secret set GATE_BITRIX24_ROOMS     --repo ghostlane-project/ghostlane
    gh secret set GATE_BITRIX24_SESSION   --repo ghostlane-project/ghostlane
    gh secret set GATE_BITRIX24_GUESTS    --repo ghostlane-project/ghostlane

### Disjoint from the engine repository

The engine's own CI (`ghostlane-project/olcrtc`) runs the same suite with its own
`GATE_*` secrets. A concurrency group cannot span two repositories, so the two
sets of pools must not share a room.

- **Telemost.** Separate rooms exist. Keep them separate.
- **VK Teams.** Two servers in one call break each other: keep the pools apart.
- **Bitrix24.** The engine's CI hosts a conference too, and a new pair voids the
  one before it for the same conference: keep the pools apart.
- **WB Stream.** Only one room exists today, and both repositories use it until
  a second one is made. When an engine CI run and an app gate run overlap, two
  servers signed in with the same WB account sit in one room, and they can knock
  each other out. The engine gives every pair its own channel id (engine plan
  A4), which keeps their frames apart but not the account's sessions. Until
  this repository has its own WB room, check whether the engine's CI was
  running at the same time before believing a red wbstream leg, and re-run it.

### Rooms rot

Pre-made Telemost and WB Stream rooms disappear, and a WB room also has to
exist when the first participant joins. The symptom is a leg whose cells all
fail at the server's join (a 403 or 404 from the provider in the reason). The
fix is a new first entry. The daily scheduled run is the canary for this.

## Concurrency

Every suite leg is in the job-level group `ghostlane-gate-<provider>`, with
`cancel-in-progress: false`. At most one run of this repository is in a
provider's room at a time: releases, scheduled, pin and manual runs alike. A
running leg is never cancelled for a newer one.

**Caveat.** GitHub keeps one pending job per group. A third run arriving while
one leg runs and another waits cancels the waiting one. If the waiting one
belonged to a release, that release's gate fails as cancelled and nothing is
published. Re-run it. The scheduled run starts at 04:17 UTC, so avoid starting
releases right then.

There is no workflow-level group in `gate.yml`, because a called workflow's
group would contend with its caller's. `release.yml` keeps its own
(`release-<ref>`, cancel in progress): a newer release dispatch cancels the
older one, gate included, which frees the provider groups.

The legs start as soon as `resolve` is done, alongside `unit`. A typical run
takes about 15 to 20 minutes, and every build waits for it. The ceilings are:

| Scope | Minutes |
| --- | --- |
| A leg's plan step (both dry runs) | 10 |
| A leg's cli step | 25 |
| A leg's mobile step | 35 |
| A leg | 80 |
| `go test -timeout`, cli / mobile | 20 / 30 (`scripts/gate-run.sh`) |

These are calibration values. Revisit them after the first runs.

## The jitsi leg's own server

The `jitsi` legs (the suite's, and the Rust client's when a hand run names it)
join a Jitsi Meet that lives inside their own job: `scripts/gate-jitsi.sh up`
starts docker-jitsi-meet at a fixed release on the runner, right after the
checkout, and it goes with the job. No server is kept, no secret is set and no
address is withheld from anybody else. A leg that fails prints the last lines of
the containers (`gate-jitsi.sh logs`).

- The host is an `sslip.io` name of the runner's own private address. The script
  hands it to the later steps as `GATE_JITSI_HOSTS` through `$GITHUB_ENV`, so no
  step may set that name in its own `env`. The masker and the scrubber treat it
  as any Jitsi host.
- Its certificate is signed by a root made for the job, which the machine's
  store is told to trust: that is enough for the Go clients and the Go server.
- The Rust client carries its own roots. For its `jitsi` leg
  `gate-rust-live.yml` builds one more engine, with `olc-net/tls-test-pin`, which
  trusts the one certificate `OLC_TLS_TEST_PIN` names (the job's root, which the
  server sends after its own certificate). It changes the signalling's TLS
  alone. Every other leg runs the engine as it ships.
- It needs `sudo` and Docker, so the `jitsi` leg runs on GitHub's machines even
  when `GATE_OWN_RUNNER_PROVIDERS` names it.

## Where the legs run

A leg runs on GitHub's runner unless the repository variable
`GATE_OWN_RUNNER_PROVIDERS` names its provider (a comma-separated list, for
example `salutejazz,mtslink`; a name that is no default leg is accepted and gives a leg only when a manual run names it; `jitsi` is accepted and ignored, see above). A named leg runs on the project's own runner,
`gl-gate-1` (labels `self-hosted`, `gl-gate`), on a server of the project's in
Germany. `scripts/gate-resolve.sh` decides for each leg and the suite job takes
its `runs-on` from the leg.

**Why.** GitHub's runners are in the United States, and the path from there to
the Russian meeting services is slow and loses packets. Measured on 2026-11-29,
SaluteJazz, two pairs of runs started at the same second:

| | GitHub's runner | The own runner's server |
| --- | --- | --- |
| The suite, both flavours | 26 to 28 minutes | 6.5 to 7.5 minutes |
| First handshake (cli S0; the limit is 5 minutes) | 231 s, and once not at all | 20 to 34 s |
| Download (mobile S2) | 0.4 to 0.6 Mbit/s, 0 of 6 pulls | 3.2 to 4.1 Mbit/s, 6 of 6 |
| Upload (mobile S3) | 0.5 to 0.7 Mbit/s | 3.8 to 3.9 Mbit/s |
| Latency under load, p95 (the limit is 5 s) | 9.2 to 13.4 s | 2.0 to 2.5 s |
| Round trip to the carriers' media servers | about 175 ms, 3 of 40 lost | about 45 ms, none lost |

The cells that ghostlane-project/olcrtc#49 marks as known failures on a "slow
Sber leg" were that path, not the service.

**From which refs.** The own runner takes a job only from the workflows in its
list (`scripts/gate-runner/allowed-workflows`): the gate on `main`, and a
release on `main` or `rust/all`. A run from any other ref keeps every leg on
GitHub's runner whatever the variable says. A test holds the script's refs and
the runner's list together.

**The Rust client's live leg follows the same variable.** `gate.yml` hands
`resolve`'s output `rust_own` (the Rust-only carriers the variable names, by the
same ref rule as the legs above; today `dion`, `ktalk`, `vkteams` or `bitrix24`) to
`gate-rust-live.yml` as `own_runner_providers`, and that file's `plan` job
writes each leg's `runner` the way `resolve` does. DION is the carrier it
matters for. DION's network cuts a TCP flow to many foreign hosting ranges after
a few kilobytes, so from a GitHub runner that stands on such a range every
signalling socket goes deaf seconds after it connects and the leg fails at the
join, for a reason no release fixes; the own runner's path is whole. The reusable
workflow runs under `gate.yml`'s reference, which the runner's list already
holds, so `allowed-workflows` has no entry for it. A hand run of
`gate-rust-live.yml` is not in that list and has no such input: its legs stay on
GitHub's runners and may fail for the reason above. Add `dion` (and `ktalk`,
`vkteams` or `bitrix24`, for those carriers' legs) to the variable to route the
leg; remove it to put the leg back.

**One job at a time.** The runner takes one job, exits, and starts again
empty, so two legs on it run one after the other. A leg that waits for the
runner spends none of its 80 minutes.

**Going back.** Empty or delete the variable and run again: every leg is on
GitHub's runner, as before 2026-11-29. Do that when a leg stays "waiting for a
runner": the server is down, or the runner is too old for GitHub (see Upkeep).

### The runner is for a public repository

Anyone can open a pull request here, so the server is protected from the job,
not the other way round. `scripts/gate-runner/` holds all of it, and
`install.sh` there says the same at more length.

- **Which jobs.** The repository asks for approval before any workflow of an
  outside contributor runs (Settings, Actions, "Require approval for all
  external contributors"). That is one lock. The second is on the runner: a
  hook that runs before a job's first step ends every job whose event is not
  `workflow_dispatch`, `schedule` or `push`, or whose workflow is not in the
  list. It ends it by killing the job's worker, because a failed hook alone
  still lets a step marked `if: always()` run. Such a job shows as failed at
  "Set up runner" with no log; the reason is in the runner's own
  `refused.log`.
- **What a job is.** An unprivileged user of its own (`glgate`), uid 0 only
  inside user namespaces that map to that user alone. No sudo, no Docker.
- **What a job sees.** A root of its own: the system's programs read-only, the
  certificate stores, the runner read-only, and a work volume of 8 GB that is
  made anew before every job. Nothing else of the server: no home directory,
  no `/opt`, no `/var`, no socket of another service, four processes.
- **What a job reaches.** It has a network namespace of its own. The one way
  out is `slirp4netns`, and an nftables table that matches this user's sockets
  only lets those packets go to public IPv4 addresses through the uplink and
  nowhere else: no address of the server itself, no container, no tunnel, no
  private range.
- **What a job leaves.** Nothing. The runner exits after one job, every
  process of the job goes with it, and the next start is on an empty volume.
  The runner cannot change its own files, so it cannot update itself either.

`check.sh` proves the sandbox on the server: it runs `probe.sh` where a job
runs and one layer out, and proves the runner does not start without the
guard. Run it after any change there.

### Upkeep

| What | How |
| --- | --- |
| Install on a server | `scripts/gate-runner/install.sh` as root, then the four steps it prints |
| Register | `register.sh`, a registration token on standard input |
| A newer runner release | `runner-update.sh`, daily by `glgate-update.timer`: the release is checked against its published checksum and switched to between jobs. GitHub stops handing jobs to a runner about 30 days after a newer release |
| A new ref that releases | Add it to `OWN_RUNNER_REFS` in `scripts/gate-resolve.sh` and its `release.yml` line to `allowed-workflows`, then run `install.sh` again |
| The runner's logs | `journalctl -u glgate-runner`; the listener's and worker's logs of the last 15 jobs are under `/var/lib/glgate/diag` |
| Is it there | Settings, Actions, Runners: `gl-gate-1` is Idle, or Active under a leg |

## Re-pinning

`OLCRTC_VERSION` in `scripts/cores-pins.sh` is the engine revision the **gate**
tests. No platform builds a Go engine from it any more; every package runs the
Rust core, built at the pin in `scripts/ghostlane-core-pin.sh`. The pin is what
the exits run and what the gate's Go legs check out.

`release_version` resolves it once with `scripts/olcrtc-pin.sh`. The 12-hex tail
becomes the full commit, and the pseudo-version's timestamp must equal the
commit's time. The jobs that need the engine's checkout take that commit.

1. Dispatch **Release gate** with `engine_ref=<candidate>`. This gates the
   candidate before anything is built from it.
2. When it is green, set `OLCRTC_VERSION` to the candidate's pseudo-version,
   `v0.0.0-<commit time, UTC, yyyymmddhhmmss>-<first 12 hex>`.
3. Push. The push runs the gate in `pin` mode against the new pin.
4. Release.

Pin a commit on `proofkit`. GitHub keeps serving a commit no branch reaches only
until it is garbage-collected, and then every checkout of it fails.
`olcrtc-pin.sh` warns when the pin is not on `proofkit`, and the release notes say so.

The first re-pin after this change has to reach an engine commit that carries
the gate: `internal/gate` and `cmd/gate-report`, with the flags of the engine
plan's Task 13 and amendments A1 to A9. `resolve` refuses anything older.

## A red scheduled run

Nothing is blocked: a release runs its own gate. The run is red, and GitHub
notifies whoever last edited the cron line. The pin did not change, so
something outside the app did:

- **A room rotted.** Replace the entry the failing leg names (see above).
- **The job's Jitsi did not get ready.** The step's log says why: a release
  archive or an image that could not be fetched, or a container that stopped
  (`scripts/gate-jitsi.sh` pins the release and its checksum).
- **A relay changed.** If a provider changed its API or its limits, the
  **shipped** app is probably broken for users right now. Treat it as an
  incident, not as a flaky test.

The next release will be red for the same reason. `gate: skip` is the way
through while it is fixed.

## The engine contract

`scripts/gate-run.sh` is the only place that spells the engine's names. The app
depends on:

- **Revision.** `internal/gate` and `cmd/gate-report` exist at the gated
  revision.
- **Suite.** `go test ./internal/gate -run '^TestGate$' -v`.
- **Flags.** `-olcrtc.gate`, `-olcrtc.gate-target=local`,
  `-olcrtc.gate-dir=<absolute>`, `-olcrtc.gate-providers=<one provider>`,
  `-olcrtc.gate-clients=<cli|mobile>`, `-olcrtc.gate-dry`, and
  `-olcrtc.gate-transports=<list>` (manual runs only).
- **Builds.** cli has no tags. mobile has `-tags olcrtc_lean`, and asking for
  it in any other build is a plan error.
- **Environment.** `OLCRTC_GATE_TELEMOST_ROOMS`, `OLCRTC_GATE_WBSTREAM_ROOMS`,
  `OLCRTC_GATE_WBSTREAM_TOKEN`, `OLCRTC_GATE_JITSI_HOSTS`,
  `OLCRTC_GATE_VKCALLS_ROOMS` and `OLCRTC_GATE_MTSLINK_ROOMS`, never argv. The
  engine's `-olcrtc.gate-telemost-rooms`, `-olcrtc.gate-wbstream-rooms` and
  `-olcrtc.gate-jitsi-hosts` flags are deliberately unused. Report metadata goes
  in `OLCRTC_GATE_ENGINE_COMMIT`, `OLCRTC_GATE_ENGINE_REF` and
  `OLCRTC_GATE_APP_VERSION`.
- **Report.** `<gate-dir>/gate-report.json`, schema 1, written when the test
  binary exits.
- **Plan.** The dry run prints one cell id per line on stdout.
- **Render and compare.** `go run ./cmd/gate-report render <report>` and
  `go run ./cmd/gate-report compare -severity <warn|fail> <prev> <cur>`. The
  flags go before the files, and exit 2 means a regression at `fail`.

When the engine's gate lands, compare its `internal/gate/gate_test.go` and
`cmd/gate-report` with this list and change `gate-run.sh` only.

## Where LINK slots in

The spec's second target runs the mobile flavour against a fleet node through an
`olcrtc://` link from the partner API. It is left out until the platform side
(the `ci-gate` partner and the load files on both APPs) is in production.
Nothing in the workflows refers to it yet. When it comes:

- `resolve` adds a fourth leg, `{provider: link-de}`, in its own group
  `ghostlane-gate-link`, when the partner secrets exist.
- `gate.yml`'s `workflow_call` secrets and `release.yml`'s mapping gain the
  partner key and the DE origin id. Settle the name first: the spec says
  `GATE_PARTNER_TOKEN`, Plan B says `GATE_PARTNER_KEY`.
- The leg runs:
  1. `scripts/gate-link.sh`, which masks the link, room, slug and key;
  2. `gate-run.sh`, extended with a `link` mode that passes
     `-olcrtc.gate-target=link -olcrtc.gate-clients=mobile` and the link in
     `OLCRTC_GATE_LINK`;
  3. an always-run cleanup of the subscriber.

  It uploads the report only. Link logs are never written.
- `verdict` writes a separate `gate-report-link.json` and `.md`. Cell ids carry
  no target, so link cells would collide with local telemost cells.
  `gate-previous-report.sh` learns to fetch that asset for a link-to-link
  comparison. The release attaches both reports, and its notes get two tables.
- Only then is `compare_severity: fail` worth considering.

## Files

| File | Role |
| --- | --- |
| `.github/workflows/gate.yml` | The gate: resolve, unit, suite, fakes, verdict |
| `.github/workflows/gate-rust-live.yml` | The Rust client's live legs: the core's engine in the rooms of the Go legs; called by `gate.yml` (guarded), and by hand (it joins the rooms at once) |
| `.github/workflows/gate-fakes.yml` | The Rust client's leg: the core's engine against the fake carriers; called by `gate.yml`, and on its own on `rust/all` |
| `.github/workflows/release.yml` | Calls it (`gate` job); builds and publish need it; the pin as a commit; the report in the notes and assets |
| `.github/workflows/pr-checks.yml` | Builds against the pinned commit and Go; runs the scripts' tests |
| `scripts/olcrtc-pin.sh` | The pin (or `--ref`) to a full commit, with checks |
| `scripts/gate-resolve.sh` | Mode, revision, legs; `check <provider>` for a leg's secrets |
| `scripts/gate-run.sh` | Every engine name; unit, plan, run, run-rust, render, compare |
| `scripts/gate-fakes.sh` | The Rust client's leg: the core's interop harness for each fake carrier, one report apiece |
| `scripts/gate-mask.sh` | `::add-mask::` for every secret value |
| `scripts/gate-scrub.py` | Scrub and verify what is uploaded |
| `scripts/gate-merge-reports.py` | Merge, rust and rust-live folds, header, skipped stub, decide |
| `scripts/gate-previous-report.sh` | The baseline release's report |
| `scripts/gate-api.sh` | Read-only GitHub API calls (curl) |
| `scripts/gate-runner/` | The project's own runner for the legs `GATE_OWN_RUNNER_PROVIDERS` names: its sandbox, guard, units, install, check and update |
| `scripts/test_gate_scripts.py` | Offline tests for all of the above |
