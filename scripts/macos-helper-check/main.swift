// The tunnel helper's own handling of requests (desktopApp/tunneldaemon/Daemon.swift),
// driven without its socket: one request a line on standard input, one reply a
// line on standard output.
//
// For a Mac that has no signed app to do the asking and no certificate of the
// team's (a CI runner): hev is the file named on the command line, and whoever
// runs this is taken at their word. Everything else is the helper's code as
// the app's build compiles it (every file of desktopApp/tunneldaemon but its
// main). Built by the callers of scripts/macos-helper-check/hev-tunnel.sh and
// scripts/mac-checks/, and never into the app.
//
// Of the signatures it is the team's part that is left out, not the names. The
// helper runs copies, of hev and of itself, each only under the identifier the
// app's build signs it with, and asks that of the copy where it lies. So this
// program and hev have to be signed here too, by nobody, under those names:
//
//   codesign --force --sign - --identifier org.olcbox.app.desktopApp.tunneld <helper-check>
//   codesign --force --sign - --identifier org.olcbox.app.hev <hev-socks5-tunnel>
//
// From 1.0.537 to 1.0.555 the helper asked its own copy to be hev. A signed
// helper refused itself, no Mac connected with the kill switch on, and these
// checks, which took every file as signed, saw nothing. A line's program is a
// script here more often than not, and a copy of a script keeps no signature:
// there only the names asked for are held to what the release signs.
//
// With HELPER_SOCKET set it listens there too, with the daemon's own code
// (Serve.swift), and takes whoever connects as the engine: what an engine asks
// for over the socket, the utun, comes with a descriptor, which no pipe carries.
//
//   helper-check <unused> [<uid that asks> [<hev-socks5-tunnel>]]
//
// The first argument is where the sing-box of the helper's old tunnel was
// named; the scripts still pass a path there and nothing reads it.
import Foundation

GroupExec.runIfAsked()
signal(SIGPIPE, SIG_IGN)

// Who a line's program is run as: the socket names its peer, a pipe names nobody.
let asker: uid_t? = CommandLine.arguments.count > 2 ? uid_t(CommandLine.arguments[2]) : nil
let hev: URL? = CommandLine.arguments.count > 3 ? URL(fileURLWithPath: CommandLine.arguments[3]) : nil
let daemon = Daemon(
    child: TunnelChild(hevSource: hev, isTrusted: { copy, names in
        PeerAuthority.isTrustedBinary(at: copy, requirement: PeerAuthority.nameClause(names))
    }),
    line: LineChild(isTrusted: { _, names in names == ["org.olcbox.app.engine", "org.olcbox.app.ext"] }),
    // The one who asks is taken as the user at the console, as at their word.
    consoleUser: { asker },
    // How long a session's hold outlives its tunnel, shortened by a check that waits for it.
    grace: ProcessInfo.processInfo.environment["HELPER_GRACE"].flatMap(TimeInterval.init) ?? 20
)

signal(SIGTERM, SIG_IGN)
let termination = DispatchSource.makeSignalSource(signal: SIGTERM, queue: DispatchQueue.global())
termination.setEventHandler { daemon.shutDown() }
termination.resume()

if let path = ProcessInfo.processInfo.environment["HELPER_SOCKET"] {
    guard let listener = listenForClients(at: path) else { exit(1) }
    Thread { acceptClients(on: listener, for: daemon, peer: { _ in .engine }) }.start()
}

// A line that begins "@<pid> " is asked by that process, as the socket would name it.
while var line = readLine(strippingNewline: true) {
    var app: pid_t?
    if line.hasPrefix("@"), let space = line.firstIndex(of: " ") {
        app = pid_t(line[line.index(after: line.startIndex)..<space])
        line = String(line[line.index(after: space)...])
    }
    FileHandle.standardOutput.write(daemon.handle(line, from: asker, app: app))
}
