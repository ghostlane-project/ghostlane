# The macOS tunnel daemon

System-wide tunnel on a Mac: a small root daemon (`ProofKitTunnelDaemon`, sources in
`desktopApp/tunneldaemon/`) owns a `utun`, and the app asks it over a socket. Not
NetworkExtension: macOS 26 refuses to activate a new system extension of this kind
([forum](https://developer.apple.com/forums/thread/817101)).

```
Ghostlane.app (as you)                 ProofKitTunnelDaemon (as root)
  ghostlane-engine (the Rust core)       launchd, socket /var/run/org.olcbox.app.tunneld.sock
  serves the utun itself     <-- fd ---  makes the utun and keeps its descriptor
  SOCKS on 127.0.0.1, with a login       routes, the system's resolver, the kill switch
```

A session that has the Rust core in it (a line of the core, or a meeting room with the core in
front of it) has no other program between the system and the core: the daemon makes a `utun`
and the engine takes its descriptor. A room with no core in front of it (no routing rules)
and a line of the external module have no core to serve a tunnel with: there the daemon runs
`hev-socks5-tunnel` on the utun, which hands what it takes to the room's SOCKS port.

- macOS 13 or newer (`SMAppService`). Older Macs have proxy mode only.
- The protocol is numbered (`Daemon.protocolVersion`). Verbs of the app: `tun`, `stop`,
  `line`, `line-stop`, `release`, `status`; of the engine: `take`. After an app update the old
  helper is told to exit, so that the one on disk takes over.
- A request is fields, never a config. `tun` names the interface, its MTU and addresses, what
  it keeps out, the names and the block. With `socks` and `mapdns` it is hev, and the daemon
  writes hev's config itself, because a hev config can name programs that would run as root;
  with neither it is the daemon's own utun.

## The hand over

The engine's session names the interface and the socket before the interface exists. The engine
connects and writes `{"verb":"take","interface":"utun225"}`, and asks again every 100 ms until
the answer is `{"ok":true,"mtu":9000}` with the descriptor beside it (`SCM_RIGHTS`). It then
says `{"event":"tunnel",…,"taken":true}`, and the app calls the tunnel up only after that.

- One engine at a time: while its connection is open, another is told `another engine has it`.
- The connection stays open as long as the interface is the engine's. The daemon closes it on
  `stop`, on a new `tun` and when it ends: after the routes and the names, before its own
  descriptor. A utun goes with its last descriptor, so the next `tun` of the same number waits
  up to two seconds for the engine to close its own.
- A change of server leaves the daemon's utun as it is: the old engine goes, the next one takes
  it. In between, what enters the utun is lost, and nothing goes out beside it.
- Every descriptor of the daemon's is close-on-exec: no program it runs inherits the tunnel.

## Who may command it

Any local process can reach the socket, so each caller is checked: its audit token, then
its code signature against Apple's anchor, the team and an identifier
(`PeerAuthority.swift`, `CallerPolicy.swift`). Root does not help: `nc` under `sudo` gets
`unauthorized`. The app's identifier may ask everything but `take`; the engine's
(`org.olcbox.app.engine`) may ask `take` and nothing else, and is given the descriptor only
when it is run by the user who put the tunnel up. The signature says which program asks, not
who started it: a program of that same user can start the signed engine with a session of its
own, and get the descriptor while no engine of the app's holds it.

The daemon runs no path a caller sends. It copies hev out of the bundle into a root-owned
folder, checks the signature of the copy where it lies, and runs that. The same holds for
its own copy (the step into a group) and for a line's program. Each must be signed under
the identifier of what it is run as.

## Routes and names

- The daemon makes the utun (`OwnTunnel.swift`), or hev does. The daemon adds routes
  (`Routes.swift`) that cover both address families except their first /8, less the servers'
  addresses. The local network keeps its own, more specific routes.
- A route does not move the system's name lookups, because the resolver binds to the
  service's interface. So the daemon adds a resolver of its own to the dynamic store,
  `State:/Network/Service/org.olcbox.app.tunnel/DNS`, pointing at `172.19.0.2` for every
  domain. The core answers there, as it answers every question to port 53 that comes out of
  the tunnel, with made-up addresses out of `198.18.0.0/15`; under hev its `mapdns` answers.
  The key goes when the tunnel goes.
- Not moved: a lookup an app scopes to an interface, and encrypted DNS an app or a profile
  does itself.

## The tun claims IPv6

The tun gets an IPv6 address (`fdfe:dcba:9876::1`) and the IPv6 routes. Without them a
dual-stack site is reached from the machine's own address, outside the tunnel. A check with
a name that has only an A record does not see this. Use `curl -6`.

## The kill switch

Offered once the helper is installed. A block of packet filter rules in the anchor
`com.apple/100.org.olcbox.app.hold`, loaded before the tunnel starts (`TrafficHold.swift`).

It lets out: loopback; the tunnel's `utun`; processes of the tunnel's group (the line's
program, and hev where it runs); DHCP; the servers' addresses; the local network, but not port 53. Everything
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
it believes a "no" (`startMacTunWatcher`). A utun of the daemon's own lasts as long as the
daemon does; the engine that serves it is watched as every line is. Until then, and after, traffic goes out directly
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
| hev, its config, the group copy | `/Library/Application Support/org.olcbox.app/` (`hev.yml` holds the SOCKS login, root, 0600; hev only) |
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
both Mac architectures, over a pipe instead of the app's socket:

- `scripts/macos-helper-check/hev-tunnel.sh`: a whole session, and nothing left behind
  (processor use, open files);
- `scripts/mac-checks/own-tunnel.sh`: the daemon's own utun, its descriptor taken over a
  socket by `scripts/macos-helper-check/taker.py` in the engine's place, a ping through it;
- `scripts/mac-checks/`: the block and the group (`pf-group.sh`), a connection open before
  the block (`room-front.sh`), probes (`probe.sh`), a change of interface (`watch.sh`), the
  LAN listener (`lan.sh`).

The team's signatures cannot be checked there. The release checks them on the app in the
DMG (`scripts/macos-helper-check/signed/`). Not covered by CI: the app's side of the switch,
and the helper under launchd. Try those on a Mac.
