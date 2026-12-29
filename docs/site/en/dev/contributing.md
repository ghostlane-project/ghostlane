# Contributing

Which branch a change goes to, and the short list of rules it has to keep.

- Open a pull request into `rust/all`. `main` follows it at releases.
- A change to the core is made in [xray-rust](https://github.com/ghostlane-project/xray-rust); a change to the olcRTC server in [olcrtc](https://github.com/ghostlane-project/olcrtc).
- Before a large change, open an issue and describe it.
- A bug fix comes with a test that fails without it.
- Never commit a server list, a subscription URL, a token, a keystore or a room id.

The rules in full, the commands to run for what you changed and how to send a pull request: [CONTRIBUTING.md](../../../../CONTRIBUTING.md). Who decides: [GOVERNANCE.md](../../../../GOVERNANCE.md).
