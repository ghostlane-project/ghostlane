import Foundation
import HevSocks5Tunnel
import os

/// hev-socks5-tunnel, the tun2socks in front of the engines that take
/// connections on a SOCKS port alone: a room's client and sing-box. The Rust
/// core has served the tun itself since 1.0.566 (`CoreEngine.Tun`), without a
/// port and a second TCP in between; hev is in front of it only where a
/// core.json of an older app is started (`TunArrangement`).
///
/// Until 1.0.424 Xray and olcRTC ran behind sing-box: sing-box owned the
/// tun with its gVisor stack and handed every connection over a loopback SOCKS
/// port to the engine that actually speaks the transport. Two Go network
/// stacks in one process that is killed at about 50 MB: every connection
/// buffered twice, served by twice the goroutines, and a speed test's thirty
/// connections took the extension from 30 to 49.8 MB in five seconds
/// (olcbox 1.0.424 trace). Every Xray-based iOS client that passes the same
/// test in the same budget pairs Xray with this library instead — C, lwIP,
/// kilobytes per connection, no collector — and so does this one now.
///
/// sing-box followed for the same reason: even alone, its gVisor tun is the
/// larger half of what the Go runtime holds. In the lab (Linux, sing-box
/// Reality over SOCKS with hev in front) the runtime's sys minus released was
/// 17.6 MB against 38.2 MB with sing-box's own tun, and hev's resident set
/// was 6.5 MB (branch lab/core-footprint).
///
/// The library runs on its own thread and blocks there until told to quit.
/// The tun descriptor is the one the system created for this extension; hev
/// only puts it into non-blocking mode and reads and writes it, so the
/// settings applied through `NEPacketTunnelNetworkSettings` stand.
enum HevTunnel {

    /// The SOCKS server hev forwards everything to: Xray's inbound, olcRTC's
    /// or sing-box's, each on loopback and each with a login
    /// (`LoopbackSocks`, read from the files the app wrote by
    /// `TunArrangement`).
    typealias Socks = LoopbackSocks

    private static let log = Logger(subsystem: "org.proofkit.app", category: "hev")

    /// Everything below is touched only from the provider's own serialisation
    /// (start, then stop), never concurrently; the annotation says so rather
    /// than asks the compiler to prove it.
    nonisolated(unsafe) private static var thread: Thread?
    nonisolated(unsafe) private static var finished = DispatchSemaphore(value: 0)
    nonisolated(unsafe) private static var exitCode: Int32?

    /// How long a start is given to fail. A configuration hev rejects, or a
    /// descriptor it cannot use, comes back within milliseconds; a start that
    /// is still running after this is a tunnel.
    private static let startGrace: TimeInterval = 0.5

    /// How long a stop waits for the thread after asking hev to quit. hev
    /// closes its sessions and returns promptly; if it does not, the process
    /// is ending anyway and the thread goes with it.
    private static let stopGrace: TimeInterval = 3

    /// Starts the tunnel on its own thread. Throws when hev returns within the
    /// grace, which is the only way it reports a configuration or descriptor
    /// it will not run with; otherwise the tunnel is up and stays up until
    /// `stop()`. `namesAt` is the resolver whose questions hev answers itself
    /// (`HevConfiguration.yaml`), nil when they are the engine's.
    static func start(socks: Socks, mtu: Int, udp: String, namesAt resolver: String?, tunFd: Int32) throws {
        guard thread == nil else {
            throw failure("hev-socks5-tunnel is already running")
        }
        let config = Array(HevConfiguration.yaml(socks: socks, mtu: mtu, udp: udp, namesAt: resolver).utf8)
        let done = DispatchSemaphore(value: 0)
        finished = done
        exitCode = nil

        let worker = Thread {
            let code = config.withUnsafeBufferPointer { buffer in
                hev_socks5_tunnel_main_from_str(buffer.baseAddress, UInt32(buffer.count), tunFd)
            }
            exitCode = code
            done.signal()
        }
        worker.name = "org.proofkit.hev"
        // hev's tasks run on stacks it allocates itself; this is only the
        // thread its scheduler and lwIP run on. Generous, because a secondary
        // thread's default is half a megabyte.
        worker.stackSize = 2 << 20
        worker.start()

        if done.wait(timeout: .now() + startGrace) == .success {
            let code = exitCode.map(String.init) ?? "?"
            log.error("hev-socks5-tunnel exited at once, code \(code, privacy: .public)")
            throw failure("hev-socks5-tunnel would not start (exit \(code)); see engine.log")
        }
        thread = worker
        log.info("hev-socks5-tunnel up: socks 127.0.0.1:\(socks.port, privacy: .public) fd \(tunFd, privacy: .public)")
    }

    /// Asks hev to quit and waits, bounded. Safe to call when it never ran:
    /// every tunnel stop calls this, including stops of tunnels sing-box owned.
    static func stop() {
        guard thread != nil else { return }
        hev_socks5_tunnel_quit()
        if finished.wait(timeout: .now() + stopGrace) != .success {
            log.error("hev-socks5-tunnel did not stop within \(Int(stopGrace), privacy: .public) s")
        }
        thread = nil
    }

    static var isRunning: Bool { thread != nil }

    /// What crossed the tun since start, as hev counts it.
    static func stats() -> (txPackets: Int, txBytes: Int, rxPackets: Int, rxBytes: Int) {
        var txPackets = 0, txBytes = 0, rxPackets = 0, rxBytes = 0
        hev_socks5_tunnel_stats(&txPackets, &txBytes, &rxPackets, &rxBytes)
        return (txPackets, txBytes, rxPackets, rxBytes)
    }

    private static func failure(_ reason: String) -> NSError {
        NSError(domain: "org.proofkit.tunnel", code: 12,
                userInfo: [NSLocalizedDescriptionKey: reason])
    }
}
