# The Rust core, its pin and the checks

Every platform runs one Rust core. No shipped file holds a Go program or library.

## Where the core lives

The core is [ghostlane-project/xray-rust](https://github.com/ghostlane-project/xray-rust), a
fork of xray-rust that also holds the olcRTC client. The app names exactly one commit of it,
the pin, in `scripts/ghostlane-core-pin.sh`. In that repository `ghostlane` is the branch the
released builds come from.

## A change in the app

- A change goes into `rust/all` by a pull request from a branch of its own.
- It comes with a test that fails without it.
- It is merged with a merge commit once PR Checks are green and it has been reviewed. A pushed
  branch is not rebased or force-pushed.

## A change in the core

1. Make it in xray-rust, by a pull request there, with its tests green.
2. Get it onto the branch the pin is taken from, and have `core-build.yml` build it for every
   target (dispatch it with `pin=<sha>`).
3. Move the pin here:

       scripts/pin-move.sh <40-hex commit of the core>

4. Open a pull request with the pin file and what the script wrote, nothing else.

The script rewrites the pin line, then runs every executable file of `scripts/pin-move.d/` in
name order. A step that fails stops the move.

| Step | What it does |
|---|---|
| `events-hash` | Copies the core's `events.jsonl` fixture into the app's tests and writes its sha256. On `events: changed`, the diff shows what the app's parser has to learn. `events-hash --check <commit>` writes nothing; `rust-desktop.yml` runs it. |
| `notices` | Rewrites the generated block of `THIRD_PARTY_NOTICES.md`. A crate with no licence in `scripts/notices-licences.json` stops the move: run `scripts/notices.py fill --pin <commit>`, read what it added, move again. |
| `ios-size` | Says whether the iPhone's crates changed (`changed`: K6 must be green), and holds the growth of the iPhone library under `IOS_SIZE_MAX_GROWTH` (131072 bytes). Give it the size from the Core build (`IOS_LIB_BYTES=` or `IOS_CORE_REPORT=`). It appends to `ios-size.record`; raising the limit is for one move, with the reason in the pull request. |

A run that signs builds only a core commit that the fork's `ghostlane` branch holds
(`scripts/release-guard.sh pin`). A dry run prints the same finding and goes on.

## Release runs: dry or signed

`scripts/release-guard.sh decide` says whether a `release.yml` run may sign, upload and publish.

| Run | Result |
|---|---|
| `dry_run` ticked | dry, on any branch |
| on `main` | signs |
| another branch, `signed_head` = the full commit being built | signs |
| another branch, `signed_head` empty | dry |
| `signed_head` names another commit | fails before anything is built |

A dry run builds every chosen platform unsigned (or with a throw-away key), reads no signing
secret, uploads to no store, publishes nothing, and its gate joins no room. It is how a
release's files are checked before the release.

## The checks

Read a red one from the job's summary first.

| Check | What it proves | Where |
|---|---|---|
| K1 | No Go in what ships | `scripts/check-no-go.sh`; `no-go.yml`, and inside `release.yml` on every finished file |
| K2 | A real tunnel in network namespaces, and nothing left after `kill -9` | `scripts/desktop-checks/` (`rust-desktop.yml`), `scripts/cli-checks/` (`rust-cli-netns.yml`) |
| K3 | Android emulators (API 24, 29, 34, 35, and 35 with 16 KiB pages): the instrumented tests and a killed app | `rust-core-android.yml`, job `k3` |
| K4 | The engine's release suite with `ghostlane-engine` as client, on fake services | `gate-fakes.yml`, `rust-jitsi.yml`, live: `gate-rust-live.yml` ([release-gate.md](release-gate.md)) |
| K5 | Every line the app builds works against official Xray releases, and wrong ones fail | `rust-core.yml` job `lines`; `rust-ios.yml`, `rust-cli-engine.yml` |
| K6 | The iPhone extension's engines on a Mac, the unsigned build, the symbols | `rust-ios.yml` |
| K7 | One core pin, named in every workflow that reads it; the engine pins agree | `scripts/p6-tests/pin.sh`, `pins-agree.sh`, job `gate-scripts` of `pr-checks.yml` |
| K8 | The Mac helper, as root | job `mac-helper` of `pr-checks.yml`, `scripts/mac-checks/` |
| K9 | The Windows tunnel and installers | `rust-windows-tun.yml`, `rust-windows-sys.yml`, `windows-installer.yml`, `scripts/windows-installer/check.ps1` |
| K10 | `THIRD_PARTY_NOTICES.md` matches the locks, every crate has a licence | `notices.yml` |
| K11 | The 32-bit ARM program and its engine run | `release.yml`, under qemu |
| K12 | The shipped core parses and starts every reference config | job `rust-core-configs` of `pr-checks.yml`, `scripts/check-rust-core-configs.sh` |

### A red K1

`scripts/check-no-go.sh FILE...` prints a status per file and a `GO` line for each Go file,
with the nesting chain and the signals.

| Status | Meaning |
|---|---|
| `FAIL: Go` | Go in the file and no allow entry. Fix the build; do not add an entry. |
| `FAIL: STALE allow list entry` | The file is clean: delete its entry in `scripts/no-go-allow.d/`. |
| `NOT OPENED` (exit 3) | Something could not be opened (a DMG on Linux). Not a pass: check it where it opens. |
| `ALLOWED` | Go, and on the list. |

A red self-test (`scripts/test-check-no-go.sh`) means no scan result can be trusted.

### Apple and Windows notes

- `scripts/xcode-pin.sh` names the Xcode and the runner image once. Every job that builds for
  Apple selects it through `.github/actions/select-xcode`, caches carry its hash, and
  `scripts/check-ios-sdk.sh` fails a release built with an older iOS SDK than required. The
  Intel Mac leg stays on `macos-15-intel`.
- The release signs Windows files with Microsoft Artifact Signing through the environment
  `windows-signing`; a dry run enters none.
- `scripts/windows-msi.ps1` edits jpackage's MSI so that it installs, updates and removes
  without questions; it needs WiX 3.14.1 or later. Removing the program takes its files,
  link registrations, driver and network rules; the person's lists and settings in
  `%APPDATA%\Olcbox` stay. Other accounts of the computer are not reached.

## When CI runs

A topic branch (`rust/t/*`) gets the light checks, on its pull request into `rust/all`. The
heavy suites run on a push to `rust/all`, each on its own paths, and by hand. Dispatch a heavy
suite on a topic branch only when the task needs it and the rest is green. Never dispatch
`release.yml`, `gate.yml` or a publishing workflow from a task.

## The workflows

`parity.yml` fails when a file under `.github/workflows/` or `scripts/pin-move.d/` is not named
in this document.

| File | Runs | For |
|---|---|---|
| `pr-checks.yml` | every pull request and push to `rust/all`, `main`, `ghostlane` | the Gradle tests, the CLI, scripts, the Mac helper, K7, K8, K12 |
| `rust-cli.yml` | pull requests, pushes | the Rust CLI: format, build, tests, clippy |
| `parity.yml` | pull requests, `rust/all` | `docs/rust-parity/` against the tree |
| `notices.yml` | pull requests, pushes | K10 |
| `release-dry.yml` | pull requests, pushes | a dry run cannot sign or publish |
| `no-go.yml` | pull requests; by hand on a release's files | K1 |
| `ios-no-go.yml` | `rust/all`, by hand | the iPhone build names no Go |
| `screen-renders.yml` | changes to render tests, by hand | pictures of the screens |
| `core-build.yml` | `rust/all`, by hand | the core for every target (`pin=<sha>` for another commit) |
| `rust-core.yml` | `rust/all`, by hand | K5, the core's own CI and guards at the pin |
| `rust-core-android.yml` | `rust/all`, by hand | the Android library, the app with it, K3 |
| `rust-ios.yml` | `rust/all`, by hand | K6 |
| `rust-desktop.yml` | `rust/all`, by hand | desktop legs, K2 |
| `rust-cli-netns.yml` | pushes, by hand | K2 for the CLI |
| `rust-cli-engine.yml` | pushes, by hand | the CLI with the real engine against Xray |
| `rust-jitsi.yml` | `rust/all`, by hand | K4, the Jitsi leg |
| `rust-windows-sys.yml` | `rust/all`, by hand | K9, adapter counters, proxy, firewall rule |
| `rust-windows-tun.yml` | `rust/all`, by hand | K9, the tunnel |
| `rust-windows-lab.yml` | pushes to its own file, by hand | hev with Wintun, evidence only |
| `linux-leaks.yml`, `mac-leaks.yml`, `windows-leaks.yml`, `android-leaks.yml` | from the release, `rust/all`, by hand | what leaves the machine beside the tunnel: a capture of the way out while every kind of question is asked at each moment of a session (`scripts/leak-checks/`). With the guard left out (`without_guard`, `without_hold`) the run must be red |
| `windows-installer.yml` | pull requests to its scripts (first job), by hand | K9, the installers |
| `gate.yml` | releases, daily, pin changes, by hand | the release gate |
| `gate-fakes.yml` | from the gate, `rust/all`, by hand | K4 on fakes |
| `gate-rust-live.yml` | from the gate, by hand (joins live rooms at once) | K4 in live rooms |
| `release.yml` | by hand | the release |
| `speed.yml` | from the release, by hand | [the speed table](../speed.md); a broken line, or a number worse than the release before or another engine has it, holds the release |
| `speed-series.yml` | from the release once it is out, by hand | [the long measurement](../speed.md#the-long-measurement), which the site's page of benchmarks draws |
| `speed-hours.yml` | by hand | the same minute of downloads, uploads and pages for hours: whether an engine's pace and memory hold |
| `panels.yml` | from the gate, changes to what reads a list, by hand | the newest S-UI, 3x-ui, Remnawave, RosPanel and Marzban and a subscription on ProofKit: the list is read as the panel was told, and a page comes through every server in it ([release-gate.md](release-gate.md)) |
| `link-click.yml` | by hand with a release's tag, changes to it | `ghostlane://add/` on a real Windows and Linux |
| `winget.yml` | when a release becomes full, by hand | the Windows Package Manager catalogue |
| `hev-tunnel.yml` | by hand, once per pin | hev for iOS |
| `cli-repo.yml` | by hand | the apt and dnf repositories |
| `cli-repo-resign.yml` | weekly, by hand | signs the apt index again before its date ends; no package changes |
| `play-listing.yml` | by hand | the Play listing |
| `app-store-listing.yml` | by hand | the App Store's next version: texts, pictures, build; never submitted |
| `dependabot-auto-merge.yml` | after PR Checks | merges a dependency update |
| `dependency-graph.yml` | `main`, `rust/all`, when the build files change | tells GitHub which Kotlin and Java packages the app uses, so that a known hole in one raises an alert |
| `docs-site.yml` | pull requests, `main`, when the documents or the site change | the documentation site builds, no broken link ([site/README.md](../../site/README.md)) |
