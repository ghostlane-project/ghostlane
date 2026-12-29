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

Where each check lives and how to read a red one: [the Rust core and the checks](../../../dev/rust-core.md), [the release gate](../../../dev/release-gate.md). Each release page also carries a [speed table](../../../speed.md) with how to repeat it.
