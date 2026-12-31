// The hold: what keeps the machine's traffic from going beside the tunnel.
//
// Routes alone do not. A route longer than the tunnel's wins over it, and the
// network can push one (DHCP, router advertisements) or call a public range
// its own local network. And a tun that dies takes its interface and its
// routes with it: the machine's traffic goes straight out by the default route
// that was under them, at its own address, at once. Measured on macOS 26: a
// request made a second after the tunnel's process was killed was answered
// directly.
//
// What holds is the packet filter. Its rules are the kernel's, not a
// process's: loaded once, they stand until somebody takes them away or the
// machine restarts. So the hold is a set of pf rules that lets out only what
// belongs to the tunnel, loaded before the tunnel's routes and taken away
// after them, with every tunnel:
//
//   - whatever is routed into the tunnel's interface, which is named in the
//     tunnel's config so that the rule can name it before it exists;
//   - what runs in the tunnel's group (GroupExec): hev where it runs, and the
//     line's own program, which the daemon runs for the app (LineChild). That is every
//     line's way out, bound to the interface that carries the internet;
//   - the addresses a request names to let out. The app of this build names
//     none; an app from before it does, for a line it runs itself;
//   - the loopback, the lease (DHCP), and the local network by its private
//     ranges, names aside: ports 53 and 853 are refused beside the tunnel
//     wherever they go, so no name is asked of the router or a provider. A
//     public range the network calls local is not in the list.
//
// Whatever is let out is let out twice over (`lets`): as a connection that is
// opened under the block, and as one that was open before it. pf reads a rule
// that lets something out as a rule about the packet that opens a connection,
// keeps a state from there, and passes the rest of the connection by the
// state. A connection older than the block has no state and never sends that
// packet again, so the next thing it sent fell through to the refusal at the
// end, and was reset. A room's engine is run before its tunnel, with no block
// standing, and holds its room's signalling from then on: the start that
// followed put the block in place and took the room away within seconds
// (1.0.464 on a Mac in the field; the Mac checks hold
// a connection open across a start for this).
//
// The rules live in an anchor under `com.apple/`, which the system's own main
// ruleset hands over to (`anchor "com.apple/*"`), so nothing of the system's is
// rewritten to make them count. Its name sorts before Apple's own anchors: the
// rules are `quick`, and the first one that matches decides.
//
// Two kinds of hold. A kill switch's stays when the tunnel dies by itself and
// when the app goes. A passing one, of a session without the switch, goes with
// its tunnel: at a stop, when the app that asked for it is gone, and a moment
// after the tunnel died, or was stopped to be started again, if nobody has
// asked for another (Daemon). Either goes when this daemon is told to end
// (launchd's SIGTERM) and at a restart of the machine. Which kind stands is written beside the daemon's state, so that a
// daemon started over a hold knows; nothing written means a kill switch's,
// which is what a daemon before this one loaded.
import Foundation

struct HoldRequest {
    /// The utun the tunnel's config names for itself.
    let interface: String
    /// Addresses let out beside the tunnel. An app of this build names none.
    let passes: [String]
    /// A kill switch's hold: it stays when the tunnel dies or the app goes.
    /// What an app before this one asked for, it asked for under the switch.
    var keep = true

    /// Reads the `hold` of a start request. Everything in it ends up in a pf
    /// rule, so it is an interface's name and addresses, and nothing else is
    /// let through to be one.
    static func parse(_ value: Any?) throws -> HoldRequest? {
        guard let value else { return nil }
        guard let object = value as? [String: Any], let interface = object["interface"] as? String else {
            throw DaemonError.message("a hold names the tunnel's interface")
        }
        guard interface.hasPrefix("utun"), interface.count <= 8,
              let number = Int(interface.dropFirst(4)), number >= 0,
              interface == "utun\(number)" else {
            throw DaemonError.message("the tunnel's interface is not a utun")
        }
        let passes = object["pass"] as? [String] ?? []
        guard passes.count <= 64, passes.allSatisfy(isAddress) else {
            throw DaemonError.message("a hold lets out addresses, written as addresses")
        }
        return HoldRequest(interface: interface, passes: passes, keep: object["keep"] as? Bool ?? true)
    }

    /// An IPv4 or IPv6 address as the system itself reads one, and nothing after it.
    static func isAddress(_ text: String) -> Bool {
        var v4 = in_addr()
        var v6 = in6_addr()
        return inet_pton(AF_INET, text, &v4) == 1 || inet_pton(AF_INET6, text, &v6) == 1
    }
}

final class TrafficHold {
    /// The group the tunnel's sing-box runs in. No group has this number; the
    /// rule and the process both name the number.
    static let group: gid_t = 7_302_243
    static let anchor = "com.apple/100.org.olcbox.app.hold"
    /// The address the system asks for names while a tunnel runs, inside the tun.
    static let resolver = "172.19.0.2"

    /// What `pfctl -E` handed back for the block: pf is switched on by
    /// reference, and switched off again only by whoever holds the last one.
    private var token: String?

    /// Whether the block stands, as far as this process knows. Asked of pf
    /// when the daemon starts: the rules outlive it.
    private(set) var stands: Bool

    /// The hold that stands is a session's without the kill switch.
    private(set) var passing = false

    /// There while a passing hold stands.
    private let marker: URL

    init(marker: URL = TunnelChild.stateDir.appendingPathComponent("hold-passing")) {
        self.marker = marker
        stands = Self.rulesStand()
        passing = stands && FileManager.default.fileExists(atPath: marker.path)
        if !stands { try? FileManager.default.removeItem(at: marker) }
    }

    /// Says which kind the hold is, on disk before in memory.
    func mark(passing: Bool) {
        if passing {
            try? FileManager.default.createDirectory(
                at: marker.deletingLastPathComponent(), withIntermediateDirectories: true,
                attributes: [.posixPermissions: 0o700, .ownerAccountID: 0]
            )
            FileManager.default.createFile(atPath: marker.path, contents: Data())
        } else {
            try? FileManager.default.removeItem(at: marker)
        }
        self.passing = passing
    }

    static func rules(for request: HoldRequest) -> String {
        var lines = [
            // Without state: with it, the answer to a connection made over the
            // loopback is weighed as a new packet going out, and refused.
            "pass out quick on lo0 all flags any no state",
            // Both ways and without state: what is inside the tunnel is the
            // tunnel's to track.
            "pass quick on \(request.interface) all flags any no state",
        ]
        lines += lets("any group \(group)", protocols: "{ tcp, udp }")
        lines += [
            "pass out quick inet proto udp from any port 68 to any port 67",
            "pass out quick inet6 proto udp from any port 546 to any port 547",
        ]
        let v4 = request.passes.filter { !$0.contains(":") }
        let v6 = request.passes.filter { $0.contains(":") }
        if !v4.isEmpty { lines += lets("{ \(v4.joined(separator: ", ")) }", family: "inet") }
        if !v6.isEmpty { lines += lets("{ \(v6.joined(separator: ", ")) }", family: "inet6") }
        // Before the local network is let out: the router is on it. 853 is
        // names too (DNS over TLS and over QUIC).
        lines.append("block return out quick proto { tcp, udp } from any to any port { 53, 853 }")
        // The tunnel's own resolver lies in a private range. Beside the tunnel
        // it is nobody's, whatever route the network pushes for it.
        lines.append("block return out quick inet from any to \(resolver)")
        lines += lets(
            "{ 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16, 169.254.0.0/16, 224.0.0.0/4, 255.255.255.255 }",
            family: "inet"
        )
        lines += lets("{ fe80::/10, fc00::/7, ff02::/16 }", family: "inet6")
        // `return`, not `drop`: a program that is refused says so at once
        // instead of waiting out its own timeout.
        lines.append("block return out quick all")
        return lines.joined(separator: "\n") + "\n"
    }

    /// What goes to [whom] is let out: by the first rule a connection opened
    /// under the block, which pf tracks from its first packet on, and by the
    /// second one that was open before the block, which has no state and
    /// sends no first packet again. Without state, as it came: its answers
    /// arrive the way they arrived before there was a block.
    private static func lets(_ whom: String, family: String? = nil, protocols: String? = nil) -> [String] {
        let of = family.map { " \($0)" } ?? ""
        return [
            "pass out quick\(of)\(protocols.map { " proto \($0)" } ?? "") from any to \(whom)",
            "pass out quick\(of) proto tcp from any to \(whom) flags any no state",
        ]
    }

    /// Loads the block, in place of whatever block stood before, in one step
    /// of pf's own: there is no moment between the two when neither stands.
    func arm(_ request: HoldRequest) throws {
        if token == nil {
            token = Self.pfctl(["-E"]).output
                .split(separator: "\n")
                .first { $0.contains("Token") }
                .flatMap { $0.split(separator: ":").last }
                .map { $0.trimmingCharacters(in: .whitespaces) }
        }
        // Before the rules: a daemon killed between the two still knows the kind.
        if !request.keep { mark(passing: true) }
        let loaded = Self.pfctl(["-a", Self.anchor, "-f", "-"], input: Self.rules(for: request))
        guard loaded.status == 0 else {
            release()
            throw DaemonError.message("the kill switch's rules were refused by pf: \(loaded.output.suffix(300))")
        }
        // Loaded is not in force. pf may be off, and a main ruleset somebody
        // replaced may hand nothing over to this anchor.
        guard Self.pfctl(["-s", "info"]).output.contains("Status: Enabled") else {
            release()
            throw DaemonError.message("the kill switch could not be put in place: pf is not enabled")
        }
        guard Self.pfctl(["-s", "rules"]).output.contains("anchor \"com.apple/*\"") else {
            release()
            throw DaemonError.message(
                "the kill switch could not be put in place: pf's main rules do not hand over to com.apple anchors"
            )
        }
        guard Self.rulesStand() else {
            release()
            throw DaemonError.message("the kill switch could not be put in place: its rules are not there after loading")
        }
        stands = true
        mark(passing: !request.keep)
    }

    func release() {
        _ = Self.pfctl(["-a", Self.anchor, "-F", "all"])
        if let token {
            _ = Self.pfctl(["-X", token])
            self.token = nil
        }
        stands = false
        mark(passing: false)
    }

    /// Asks pf itself, and remembers the answer.
    @discardableResult
    func look() -> Bool {
        stands = Self.rulesStand()
        return stands
    }

    private static func rulesStand() -> Bool {
        pfctl(["-a", anchor, "-s", "rules"]).output
            .split(separator: "\n")
            .contains { $0.hasPrefix("block") }
    }

    private static func pfctl(_ arguments: [String], input: String? = nil) -> (status: Int32, output: String) {
        let task = Process()
        task.executableURL = URL(fileURLWithPath: "/sbin/pfctl")
        task.arguments = arguments
        let output = Pipe()
        task.standardOutput = output
        task.standardError = output
        let stdin = Pipe()
        task.standardInput = stdin
        do {
            try task.run()
        } catch {
            return (-1, error.localizedDescription)
        }
        if let input {
            stdin.fileHandleForWriting.write(Data(input.utf8))
        }
        stdin.fileHandleForWriting.closeFile()
        let data = output.fileHandleForReading.readDataToEndOfFile()
        output.fileHandleForReading.closeFile()
        task.waitUntilExit()
        return (task.terminationStatus, String(data: data, encoding: .utf8) ?? "")
    }
}
