# Governance

Ghostlane is a small project with one maintainer and a handful of contributors.
This document describes how it is actually run, not how a larger project might
wish to be run.

## The projects

Three repositories, one project:

| Repository | What it is | Licence |
| --- | --- | --- |
| [ghostlane](https://github.com/ghostlane-project/ghostlane) | the app people install: Android, iOS, macOS, Windows and Linux from one Kotlin Multiplatform codebase, and the Linux command in Rust | MIT |
| [xray-rust](https://github.com/ghostlane-project/xray-rust) | the core that carries the traffic in every build: the ordinary protocols and the olcRTC client, in Rust | MPL-2.0; its olcRTC crates Apache-2.0 |
| [olcrtc](https://github.com/ghostlane-project/olcrtc) | the olcRTC engine in Go: a tunnel inside a WebRTC media session, which servers run | Apache-2.0 |

The app names one exact commit of the core, so a change there reaches users only when that
pin moves. All three are in scope for the same funding.

All three are forks and say so: the core of
[aimalygin/xray-rust](https://github.com/aimalygin/xray-rust), the engine of the archived
[openlibrecommunity/olcrtc](https://github.com/openlibrecommunity/olcrtc), the app of
[alananisimov/olcbox](https://github.com/alananisimov/olcbox). Upstream attribution and
licences are preserved.

## Roles

**Maintainer.** Reviews and merges changes, cuts releases, holds the signing
keys and the store accounts, and answers for what ships. Currently one person,
listed in [MAINTAINERS.md](MAINTAINERS.md).

**Contributor.** Anyone whose pull request has been merged. Contributors are
credited in the commit history and in release notes; no assignment of copyright
is required, and contributions are accepted under the repository's licence.

There is no separate committer tier today. If the project grows enough to need
one, it will be added here before it is used.

## How decisions are made

- **Ordinary changes** go through a pull request and are merged by a maintainer
  once they are reviewed and the checks pass.
- **Disagreements** are settled in the pull request or the issue, in public. If
  no agreement is reached, the maintainer decides and says why.
- **Changes that alter what users are exposed to**: the wire protocol, the
  default routing, what the app sends and where, are described in the pull
  request in plain language, so that a reader who is not a networking engineer
  can tell what changes for them.
- **Releases** are cut by a maintainer when the release gate is green. The gate moves real
  traffic through real services, and its report is attached to the release. A release made
  without it, for a fault outside the app, says so and why in its notes.

## Adding maintainers

A contributor who has been reviewing and fixing other people's work over months,
and whose judgement the current maintainer trusts on changes they did not write,
can be invited to maintain. The invitation is public, in an issue, and any
existing maintainer can object. This has not happened yet.

## Money

See [FUNDING.md](FUNDING.md). In short: Open Source Collective holds the funds,
on [opencollective.com/ghostlane](https://opencollective.com/ghostlane), and every
expense is public; maintainers and contributors may be paid for actual work; and
Globvent Inc., which publishes the mobile applications, is separate from the
project treasury and receives none of it.

## Code of conduct

[CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) applies to all three repositories, their
issues and their pull requests. Reports go to the maintainer.
