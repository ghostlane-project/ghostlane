# Core and engine

Which code carries the traffic, how the app names one exact version of it, and how a change reaches a release.

Every platform runs one Rust core, [xray-rust](https://github.com/ghostlane-project/xray-rust), a fork that also holds the olcRTC client. The app names exactly one commit of it, the pin, in `scripts/ghostlane-core-pin.sh`. In that repository `ghostlane` is the branch the released builds come from.

To change the core:

1. Make the change in xray-rust, by a pull request there, with its tests green.
2. Get it onto the branch the pin is taken from, and have `core-build.yml` build it for every target.
3. Move the pin here with `scripts/pin-move.sh <40-hex commit of the core>`.
4. Open a pull request with the pin file and what the script wrote, nothing else.

The steps in detail, and what each script of the move does: [the Rust core, its pin and the checks](../../../dev/rust-core.md).

The olcRTC engine in Go is what the server side runs. Its commit is pinned in `scripts/cores-pins.sh`, and changes to it are made in [olcrtc](https://github.com/ghostlane-project/olcrtc).
