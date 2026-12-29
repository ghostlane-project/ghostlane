// ProofKitTunnelDaemon — the only part of ProofKit that runs as root.
//
// It runs the bundled hev on a utun, on behalf of a caller whose
// code signature it has verified, and holds what only root can hold for that
// tunnel: the system's resolver while it runs (SystemNames) and the kill
// switch's block (TrafficHold). It parses no share links and speaks none of our
// protocols; what the tunnel is to do is in fields the app sends, each read as
// what it is, from which this daemon writes hev's config. Everything else stays in the app, where it
// runs as the user — the smaller this is, the smaller the thing running as root.
import Foundation

// Before anything else: started by itself to take a group, this is not the
// daemon and must not open its socket.
GroupExec.runIfAsked()

let socketPath = "/var/run/org.olcbox.app.tunneld.sock"
let daemon = Daemon()

// A client that hangs up before its reply is written must cost that reply, not
// the daemon.
signal(SIGPIPE, SIG_IGN)

// launchd stops a daemon with SIGTERM: at a shutdown, when the user switches it
// off in Login Items, when the app that owns it is deleted. The main thread
// sits in accept(), so the signal is taken as an event on a queue of its own.
signal(SIGTERM, SIG_IGN)
let termination = DispatchSource.makeSignalSource(signal: SIGTERM, queue: DispatchQueue.global())
termination.setEventHandler { daemon.shutDown() }
termination.resume()

// launchd does not remove a socket left behind by a killed daemon, and bind()
// on an existing path fails with EADDRINUSE — which reads as "already running"
// and is not.
unlink(socketPath)

let listener = socket(AF_UNIX, SOCK_STREAM, 0)
guard listener >= 0 else { exit(1) }

var address = sockaddr_un()
address.sun_family = sa_family_t(AF_UNIX)
withUnsafeMutablePointer(to: &address.sun_path) { pointer in
    pointer.withMemoryRebound(to: CChar.self, capacity: MemoryLayout.size(ofValue: address.sun_path)) { path in
        _ = socketPath.withCString { strncpy(path, $0, MemoryLayout.size(ofValue: address.sun_path) - 1) }
    }
}
let addressSize = socklen_t(MemoryLayout<sockaddr_un>.size)
let bound = withUnsafePointer(to: &address) { pointer in
    pointer.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(listener, $0, addressSize) }
}
guard bound == 0, listen(listener, 8) == 0 else { exit(1) }

// 0666, deliberately. The check that matters is the code-signature one below,
// and a mode excluding non-admin users would only make the app fail differently
// for them — with a permission error instead of an honest refusal.
chmod(socketPath, 0o666)

/// One client: whose program it is, what it asks, the reply.
func serve(_ client: Int32) {
    defer { close(client) }
    limitWaits(client, to: requestPatience.step)
    guard PeerAuthority.isTrusted(fd: client) else {
        sendReply(Data("{\"ok\":false,\"error\":\"unauthorized\",\"logTail\":\"\"}\n".utf8), to: client)
        return
    }
    let app = peerProcess(client)
    guard let line = readRequest(client) else { return }
    // The user behind the socket, by the kernel's word: who a line's program is run as.
    var user: uid_t = 0
    var group: gid_t = 0
    let named = getpeereid(client, &user, &group) == 0
    sendReply(
        daemon.handle(line.trimmingCharacters(in: .whitespacesAndNewlines), from: named ? user : nil, app: app),
        to: client
    )
}

/// Each client on a thread of its own, so that one that says nothing holds up
/// nobody; only so many at a time.
let clients = DispatchSemaphore(value: 32)

while true {
    let client = accept(listener, nil, nil)
    if client < 0 {
        // What does not pass by itself (no descriptor left) would be asked
        // again without a pause, on a core of its own.
        if errno != EINTR { usleep(100_000) }
        continue
    }
    if clients.wait(timeout: .now()) != .success {
        close(client)
        continue
    }
    Thread {
        // This thread's own pool (Daemon.handle).
        autoreleasepool { serve(client) }
        clients.signal()
        // KeepAlive: launchd starts the binary now on disk in this one's place.
        if daemon.quitAfterReply { exit(0) }
    }.start()
}
