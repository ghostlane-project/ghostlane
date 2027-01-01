# What is checked before a release

A release is built only after real traffic has moved through real services.

`release.yml` runs the release gate before any platform builds. A red or cancelled gate builds and publishes nothing, and every release carries the gate's report. A release made without the gate, for a fault outside the app, says so and why in its notes.

| Check | What it proves |
| --- | --- |
| K1 | No Go in what ships |
| K2 | A real tunnel in network namespaces, and nothing left after `kill -9` |
| K3 | Android emulators: the instrumented tests and a killed app |
| K4 | The engine's release suite with the app's core as client, on fake services and in live rooms |
| K5 | Every line the app builds works against official Xray releases, and wrong ones fail |
| K6 | The iPhone extension's engines on a Mac, the unsigned build, the symbols |
| K7 | One core pin, named in every workflow that reads it; the engine pins agree |
| K8 | The Mac helper, as root |
| K9 | The Windows tunnel and installers |
| K10 | The third-party notices match the locks, every crate has a licence |
| K11 | The 32-bit ARM program and its engine run |
| K12 | The shipped core parses and starts every reference config |

## Leak checks

Every release also asks, for each system it builds (iPhone and iPad aside), whether anything leaves the machine beside the tunnel while the app says it is connected. The check captures the physical network adapter and fails on a question that reaches it.

| Workflow | What it asks | What it does not cover |
| --- | --- | --- |
| `linux-leaks.yml` | The app and the installed console package, asked as a user, as root, from a container and by two browsers, while connected and while lines change | Other distributions than the runner's |
| `mac-leaks.yml` | The app's tunnel controller with its helper and the engine serving its utun, then shortly hev, real browsers, the engine or hev killed, proxy mode | A signed release package; Apple chips only when asked |
| `windows-leaks.yml` | The real controller, hold and engine serving the adapter, then shortly hev, on a network that pushes its own routes, with browsers | The installer |
| `android-leaks.yml` | Emulators of API 29 and 35, every app in the tunnel, the app killed and started again | A real phone |

An iPhone or iPad needs a real phone, so no workflow checks it. A change of what the iPhone is told of the tunnel (its profile, the tunnel's settings, hev's) therefore goes to TestFlight alone first: a signed release of every system is refused until a phone has connected with that build and `scripts/iphone-tried.record` says so (`scripts/release-guard.sh phone`). `gate: skip` leaves the leak checks out with the gate, and the release says so. A signed release also needs its page of news in English and Russian (`scripts/release-guard.sh notes`).

Where each check lives and how to read a red one: [the Rust core and the checks](../../../dev/rust-core.md), [the release gate](../../../dev/release-gate.md). Each release page also carries a [speed table](../../../speed.md) with how to repeat it.
