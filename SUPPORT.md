# Support

This page says where to ask. How to use the app is in [docs/support.md](docs/support.md).

| What you have | Where to take it |
| --- | --- |
| Your list, your plan, a server that is down | your provider |
| A fault or a question about the app, or an idea | [an issue in the app's repository](https://github.com/ghostlane-project/ghostlane/issues) |
| A fault in the core, the part that carries traffic in the app | the same place: the core's repository takes no issues |
| A fault in the olcRTC server you run (the Go engine) | [an issue in the engine's repository](https://github.com/ghostlane-project/olcrtc/issues) |
| A security problem | [SECURITY.md](SECURITY.md), never an issue |

If you are not sure, file it against the app. It will be moved.

## What makes a report useful

- the app version (at the bottom of **Settings**) and the system;
- what you did, what you expected, what happened;
- the protocol, and for olcRTC the meeting service;
- whether it worked before, and on which version;
- the log: **Settings**, **Log**, then **Save** or **Share**. Read it before you post it.

Never paste a server list, a list link or a room into a public issue. They let anyone who
reads them connect.

There is no forum or chat. Questions as issues keep the answers where the next person finds
them.
