# Contributing

Patches, bug reports and reviews are all welcome, and none of them requires
permission first.

## Which branch

Open a pull request into `rust/all`. `main` follows it at releases. A change to the core (the
part that carries the traffic) is made in
[xray-rust](https://github.com/ghostlane-project/xray-rust) and reaches the app when the pin
moves ([the steps](docs/dev/rust-core.md#a-change-in-the-core)). A change to the olcRTC
server is made in [olcrtc](https://github.com/ghostlane-project/olcrtc).

## Before a large change

Open an issue and describe what you want to do. A short exchange there saves
rewriting a week of work because the project was heading elsewhere. Small fixes
need no ceremony: send the pull request.

## The rules of the house

- **English in code and comments.** Issues and pull requests may be in English
  or Russian.
- **Explain the why, not the what.** A comment that repeats the line below it is
  noise; a comment that says why the obvious approach did not work is the
  reason the file is readable a year later.
- **Tests where behaviour changes.** A bug fix comes with a test that fails
  without it. This is the one thing reviews are strict about.
- **No user-visible state that does not work.** A screen, a toggle or a label
  that says "not available yet" does not ship. Either it works or it is not
  shown.
- **The Linux CLI parses the same lines.** A change to the Kotlin link or list
  parsers (`LocationsDatasource`, `LinkParser`, `ImportLink`) lands with the
  same case in `cli/crates/gl-links` (and `gl-coreconfig` for what a link
  becomes), so the app and the CLI never read one subscription differently.
- **No Go in what ships.** The engine is the Rust core at the commit named in
  `scripts/ghostlane-core-pin.sh`; `scripts/check-no-go.sh` fails a shipped file that holds
  Go.
- **Never commit credentials.** Not a server list, not a subscription URL, not a
  token, not a keystore, not a room id. The history is public and permanent.

## Build and check

[docs/building.md](docs/building.md) says what each system needs, and how to get a build that
can connect.

| What you changed | Run |
| --- | --- |
| shared Kotlin, Android, desktop | `./gradlew :sharedUI:jvmTest :desktopApp:compileKotlin :androidApp:assembleDebug` |
| the Linux command (`cli/`) | `make -C cli build test lint` |
| scripts and workflows | `python3 scripts/test_gate_scripts.py` |
| documents | `python3 scripts/check-docs.py` |

PR checks run these on your pull request, and more where your change touches it.

The shared tests also lay every screen out on small phones, with text up to twice the default
and in four languages (`BoardFitsTest`, `ScreensFitTest`). A change that cuts a text or puts
a button out of reach fails them. To see the pictures they measured:

```bash
OLCBOX_RENDER_DIR=/tmp/renders ./gradlew :sharedUI:jvmTest --tests '*RenderTest*'
```

## Sending a pull request

- One subject per pull request. Six features in one branch cannot be reviewed,
  and will be asked to be split.
- Fill in the template: what changes, why, how you tested it, and what you could
  not test.
- Say what you could not verify. "I have no Windows machine" is useful
  information, and nobody is expected to own every platform.
- Expect review comments. They are about the code.

## Commits

Conventional commit subjects (`fix(scope): ...`, `feat(scope): ...`), written in
English, in the imperative. The body explains the why.

## Licence

Contributions are accepted under the repository's licence (MIT; see `LICENSE`).
No copyright assignment is asked for and no contributor licence agreement has to
be signed.

## Being paid

Contributors may be compensated from project funds for substantial work; see
[FUNDING.md](FUNDING.md). Nothing about contributing depends on it, and no
contribution is treated differently for being unpaid.
