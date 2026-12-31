// The daemon's socket: who is let in, and where each request goes.
//
// Apart from main.swift so that the check of the helper (scripts/
// macos-helper-check) listens with the same code, saying for itself who a
// peer is on a Mac that has nothing signed by the team.
import Foundation

/// A socket at [path] that any local program may connect to; nil when it
/// cannot be had. What admits a peer is its signature, not the file's mode.
func listenForClients(at path: String) -> Int32? {
    // launchd does not remove a socket left behind by a killed daemon, and
    // bind() on an existing path fails with EADDRINUSE, which reads as
    // "already running" and is not.
    unlink(path)

    let listener = socket(AF_UNIX, SOCK_STREAM, 0)
    guard listener >= 0 else { return nil }
    _ = fcntl(listener, F_SETFD, FD_CLOEXEC)

    var address = sockaddr_un()
    address.sun_family = sa_family_t(AF_UNIX)
    withUnsafeMutablePointer(to: &address.sun_path) { pointer in
        pointer.withMemoryRebound(to: CChar.self, capacity: MemoryLayout.size(ofValue: address.sun_path)) { field in
            _ = path.withCString { strncpy(field, $0, MemoryLayout.size(ofValue: address.sun_path) - 1) }
        }
    }
    let size = socklen_t(MemoryLayout<sockaddr_un>.size)
    let bound = withUnsafePointer(to: &address) { pointer in
        pointer.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(listener, $0, size) }
    }
    guard bound == 0, listen(listener, 8) == 0 else {
        close(listener)
        return nil
    }
    // 0666, deliberately. The check that matters is the code-signature one, and
    // a mode excluding non-admin users would only make the app fail differently
    // for them, with a permission error instead of an honest refusal.
    chmod(path, 0o666)
    return listener
}

/// One client: whose program it is, what it asks, the reply. The connection of
/// an engine that was handed the tunnel is the daemon's to keep; every other
/// is closed here.
func serve(_ client: Int32, by daemon: Daemon, peer: (Int32) -> Peer?) {
    var kept = false
    defer { if !kept { close(client) } }
    limitWaits(client, to: requestPatience.step)
    guard let who = peer(client) else {
        sendReply(Data("{\"ok\":false,\"error\":\"unauthorized\",\"logTail\":\"\"}\n".utf8), to: client)
        return
    }
    let app = peerProcess(client)
    guard let line = readRequest(client) else { return }
    // The user behind the socket, by the kernel's word: who a line's program
    // is run as, and who may be handed the tunnel.
    var user: uid_t = 0
    var group: gid_t = 0
    let named = getpeereid(client, &user, &group) == 0
    let request = line.trimmingCharacters(in: .whitespacesAndNewlines)
    switch who {
    case .app:
        sendReply(daemon.handle(request, from: named ? user : nil, app: app), to: client)
    case .engine:
        kept = daemon.handOver(request, from: named ? user : nil, to: client)
    }
}

/// Each client on a thread of its own, so that one that says nothing holds up
/// nobody; only so many at a time. Never returns.
func acceptClients(
    on listener: Int32, for daemon: Daemon, peer: @escaping (Int32) -> Peer?, after: @escaping () -> Void = {}
) -> Never {
    let clients = DispatchSemaphore(value: 32)
    while true {
        let client = accept(listener, nil, nil)
        if client < 0 {
            // What does not pass by itself (no descriptor left) would be asked
            // again without a pause, on a core of its own.
            if errno != EINTR { usleep(100_000) }
            continue
        }
        _ = fcntl(client, F_SETFD, FD_CLOEXEC)
        if clients.wait(timeout: .now()) != .success {
            close(client)
            continue
        }
        Thread {
            // This thread's own pool (Daemon.handle).
            autoreleasepool { serve(client, by: daemon, peer: peer) }
            clients.signal()
            after()
        }.start()
    }
}
