# How the parts fit

What runs where when you press Connect, and which repository each part comes from.

```text
 your apps
     |
     v
 system tunnel (TUN) or a local proxy
     |
     v
 hev-socks5-tunnel  ------------------  turns packets into SOCKS connections
     |                                   (on a Mac only for a room with no core
     |                                   in front of it: the core serves the
     |                                   tunnel itself there)
     v
 the Rust core (ghostlane-core)  ------  routing rules, every protocol,
     |                                   and the olcRTC client
     v
 your provider's server, or a call on a meeting service
     |
     v
 the internet
```

| Part | What it is | Where it lives |
| --- | --- | --- |
| The app | Android, iOS and the computers from one Kotlin Multiplatform codebase | [ghostlane](https://github.com/ghostlane-project/ghostlane) |
| The command | The Linux command for servers and routers, in Rust | `cli/` in the same repository |
| The core | What carries the traffic in every build, the olcRTC client included, in Rust | [xray-rust](https://github.com/ghostlane-project/xray-rust) |
| The engine | olcRTC in Go, which servers run. No app ships it | [olcrtc](https://github.com/ghostlane-project/olcrtc) |

No package carries a Go program or library. On iPhone the packet tunnel gets about 50 MB of memory, so it links one engine library and `hev-socks5-tunnel`, nothing else. The platform table is on [Building from source](building.md).
