// ProofKitTunnelDaemon — the only part of ProofKit that runs as root.
//
// It makes a utun and hands it to the engine, or runs the bundled hev on one,
// on behalf of callers whose code signature it has verified, and holds what
// only root can hold for that tunnel: the system's resolver while it runs
// (SystemNames) and the kill switch's block (TrafficHold). It parses no share
// links and speaks none of our protocols; what the tunnel is to do is in fields
// the app sends, each read as what it is. Everything else stays in the app and
// its engine, which run as the user: the smaller this is, the smaller the
// thing running as root.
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

guard let listener = listenForClients(at: socketPath) else { exit(1) }

// KeepAlive: launchd starts the binary now on disk in this one's place.
acceptClients(on: listener, for: daemon, peer: PeerAuthority.peer(fd:), after: {
    if daemon.quitAfterReply { exit(0) }
})
