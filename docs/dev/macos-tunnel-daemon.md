# The macOS tunnel daemon

System-wide tunnel on a Mac: a small root daemon (`ProofKitTunnelDaemon`, sources in
`desktopApp/tunneldaemon/`) owns a `utun`, and the app asks it over a socket. Not
NetworkExtension: macOS 26 refuses to activate a new system extension of this kind
([forum](https://developer.apple.com/forums/thread/817101)).

```
Ghostlane.app (as you)                 ProofKitTunnelDaemon (as root)
  ghostlane-engine (the Rust core)       launchd, socket /var/run/org.olcbox.app.tunneld.sock
  SOCKS on 127.0.0.1, with a login  <--  hev-socks5-tunnel: utun to that SOCKS port
                                         routes, the system's resolver, the kill switch
```

- macOS 13 or newer (`SMAppService`). Older Macs have proxy mode only.
- The protocol is numbered (`Daemon.protocolVersion`). Verbs: `tun`, `stop`, `line`,
  `line-stop`, `release`, `status`. After an app update the old helper is told to exit,
  so that the one on disk takes over.
- A request is fields, never a config: interface name, addresses, loopback SOCKS port,
  login. The daemon writes hev's config itself, because a hev config can name programs
  that would run as root.

## Who may command it

Any local process can reach the socket, so each caller is checked: its audit token, then
its code signature against Apple's anchor, the team and the app's identifier
(`PeerAuthority.swift`, `CallerPolicy.swift`). Root does not help: `nc` under `sudo` gets
`unauthorized`.

The daemon runs no path a caller sends. It copies hev out of the bundle into a root-owned
folder, checks the signature of the copy where it lies, and runs that. The same holds for
its own copy (the step into a group) and for a line's program. Each must be signed under
the identifier of what it is run as.

## Routes and names

- hev creates the utun. The daemon adds routes (`Routes.swift`) that cover both address
  families except their first /8, less the servers' addresses. The local network keeps its
  own, more specific routes.
- A route does not move the system's name lookups, because the resolver binds to the
  service's interface. So the daemon adds a resolver of its own to the dynamic store,
  `State:/Network/Service/org.olcbox.app.tunnel/DNS`, pointing at `172.19.0.2` for every
  domain. hev's `mapdns` answers there and hands the name to the engine. The key goes when
  hev goes.
- Not moved: a lookup an app scopes to an interface, and encrypted DNS an app or a profile
  does itself.

## The tun claims IPv6

The tun gets an IPv6 address (`fdfe:dcba:9876::1`) and the IPv6 routes. Without them a
dual-stack site is reached from the machine's own address, outside the tunnel. A check with
a name that has only an A record does not see this. Use `curl -6`.

## The kill switch

Offered once the helper is installed. A block of packet filter rules in the anchor
`com.apple/100.org.olcbox.app.hold`, loaded before the tunnel starts (`TrafficHold.swift`).

It lets out: loopback; the tunnel's `utun`; processes of the tunnel's group (hev and the
line's program); DHCP; the servers' addresses; the local network, but not port 53. Everything
else is refused with `return`. Each `pass` rule has a twin with no state, so that a
connection opened before the block is not reset.

Because pf can tell processes apart only by user or group:

- the daemon starts hev through a copy of itself that enters the group (`GroupExec.swift`);
- the daemon also starts the line's program (`line`, `LineChild.swift`), from a copy in
  `/Library/Application Support/org.olcbox.app.lines/`, as the app's user.

What takes the block away: Disconnect; the switch turned off; a failed first connect; the
system stopping the helper; a restart of the Mac. A dead tunnel, a failed reconnect or a
quit keeps it. A restart of the session (another routing mode) keeps it; a change to proxy
mode removes it.

It does not hold the local network, and it protects only a tunnel that was started with it
on.

## How a dead tunnel is noticed

The tun belongs to the daemon, so the app asks it every few seconds and asks twice before
it believes a "no" (`startMacTunWatcher`). Until then, and after, traffic goes out directly
unless the kill switch is on. A tunnel left by a killed app is stopped at the next launch,
not adopted.

## Install and remove

**Settings**, **Connection mode**, **System-wide tunnel**, then approve it once in System
Settings, General, Login Items. Until then the app uses proxy mode. Deleting Ghostlane.app
removes the daemon, because the launchd plist points into the bundle.

## Where things are

| What | Where |
|---|---|
| daemon | `/Applications/Ghostlane.app/Contents/MacOS/ProofKitTunnelDaemon` |
| launchd plist | `Contents/Library/LaunchDaemons/org.olcbox.app.desktopApp.tunneld.plist` in the bundle |
| hev, its config, the group copy | `/Library/Application Support/org.olcbox.app/` (`hev.yml` holds the SOCKS login, root, 0600) |
| a line's program, kill switch on | `/Library/Application Support/org.olcbox.app.lines/` |

## Looking at it

```bash
sudo launchctl print system/org.olcbox.app.desktopApp.tunneld | head -20
log show --last 10m --info --predicate 'process == "ProofKitTunnelDaemon"'
scutil --dns | grep -c 172.19.0.2                            # not 0 while a tunnel runs
sudo pfctl -a 'com.apple/100.org.olcbox.app.hold' -s rules   # empty with the switch off
netstat -rn; netstat -rn -f inet6                            # routes through the utun
```

With `pkill`, use `-x Ghostlane`, not `-f`: the pattern form also matches the daemon.

A site can show an IPv6 address although your own IPv6 did not leave: the exit may send its
own traffic on through another network, over IPv6. Compare it with your own address.

## What CI checks

Job `mac-helper` of `pr-checks.yml` builds the helper's sources and drives them as root on
both Mac architectures, with hev and over a pipe instead of the socket:

- `scripts/macos-helper-check/hev-tunnel.sh`: a whole session, and nothing left behind
  (processor use, open files);
- `scripts/mac-checks/`: the block and the group (`pf-group.sh`), a connection open before
  the block (`room-front.sh`), probes (`probe.sh`), a change of interface (`watch.sh`), the
  LAN listener (`lan.sh`).

The team's signatures cannot be checked there. The release checks them on the app in the
DMG (`scripts/macos-helper-check/signed/`). Not covered by CI: the app's side of the switch,
and the helper under launchd. Try those on a Mac.
