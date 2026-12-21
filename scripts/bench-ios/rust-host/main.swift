import CryptoKit
import Darwin
import Foundation

/// The Rust core, hosted for the iOS benchmark (scripts/bench-ios/).
///
/// One process is one core, as one extension process is. It is compiled with
/// the packet tunnel extension's own Swift, as the engine host of
/// iosApp/Tests/EngineHost is (scripts/test-ios-engine-on-mac.sh), and starts
/// a core.json in the provider's order: the network's resolvers, the
/// arrangement, the direct resolver, the phone's byte budget, `CoreEngine.start`.
/// It then waits on its standard input and answers what the driver
/// (scripts/bench-ios/measure.py) asks, so that the driver, which is another
/// process, does the transfers and the sampling and none of that is in this
/// process's footprint.
///
///   rust-host serve <core.json>   prints `ready <socks-port> <start ms> <step=ms ...>`, then
///                                 answers `stats` with one line and `quit`
///                                 (or the end of its input) by stopping the
///                                 core and printing `final`.
///   rust-host x25519              a key pair for a Reality server.
///   rust-host pinned-address      the address of the interface the engines'
///                                 sockets are pinned to: where the servers listen.
@main
enum RustHost {

    /// The phone's B (EngineHost.phoneByteBudget).
    static let phoneByteBudget: UInt64 = 3_000_000

    static func main() {
        setvbuf(stdout, nil, _IOLBF, 0)
        let arguments = Array(CommandLine.arguments.dropFirst())
        do {
            switch arguments.first {
            case "serve":
                guard arguments.count == 2 else { throw Failure("want serve <core.json>") }
                try serve(arguments[1])
            case "x25519":
                let key = Curve25519.KeyAgreement.PrivateKey()
                print("\(base64url(key.rawRepresentation)) \(base64url(key.publicKey.rawRepresentation))")
            case "pinned-address":
                print(try pinnedAddress())
            default:
                FileHandle.standardError.write(Data("usage: rust-host serve <core.json> | x25519 | pinned-address\n".utf8))
                exit(2)
            }
        } catch {
            print("FAIL \(error)")
            exit(1)
        }
        exit(0)
    }

    static func serve(_ path: String) throws {
        let config = try String(contentsOfFile: path, encoding: .utf8)
        let began = Date()
        var steps: [(String, Double)] = []
        let socks = try startCore(config, began: began, steps: &steps)
        let ms = Date().timeIntervalSince(began) * 1000
        // The start's timeline: the host's own steps, each as ms since the first line of `serve`.
        let timeline = steps.map { "\($0.0)=\(String(format: "%.1f", $0.1))" }.joined(separator: " ")
        print("ready \(socks.port) \(String(format: "%.1f", ms)) \(timeline)")
        while let line = readLine() {
            if line == "stats" {
                print("stats \(statsJSON())")
            } else if line == "trim" {
                // What the extension's MemoryWatch asks of the core under pressure: the core's
                // `trim()` (olc-ffi's UniFFI export `trim`; xray-ffi has no call of its own). What the system
                // allocator and the core's counting allocator say is read first.
                var zone = malloc_statistics_t()
                malloc_zone_statistics(nil, &zone)
                let before = statsJSON()
                let returned = trim()
                print("trim {\"returned\":\(returned),\"malloc_in_use\":\(zone.size_in_use),\"malloc_allocated\":\(zone.size_allocated),\"malloc_blocks\":\(zone.blocks_in_use),\"before\":\(before)}")
            } else if line == "quit" {
                break
            }
        }
        CoreEngine.stop()
        print("final \(statsJSON())")
    }

    /// What the provider does, up to the engine listening (EngineHost.startCore).
    static func startCore(_ coreConfig: String, began: Date, steps: inout [(String, Double)]) throws -> LoopbackSocks {
        func stamp(_ name: String) { steps.append((name, Date().timeIntervalSince(began) * 1000)) }
        let resolvers = ResolverSnapshot.servers()
        stamp("resolvers")
        let arrangement = TunArrangement.decide(coreConfig: coreConfig, olcrtcSocks: nil)
        stamp("arrangement")
        guard case .engineBehindHev(.core, let socks) = arrangement else {
            throw Failure("the arrangement is \(arrangement.engineLabel), not the Rust core behind hev")
        }
        let ready = DirectResolver.substitute(in: coreConfig, resolvers: resolvers)
        stamp("substitute")
        setByteBudget(phoneByteBudget)
        stamp("budget")
        do {
            try CoreEngine.start(configJSON: ready)
        } catch {
            throw Failure("CoreEngine.start: \(error.localizedDescription)")
        }
        stamp("core_start")
        guard CoreEngine.isRunning else { throw Failure("CoreEngine.start returned and no core runs") }
        return socks
    }

    /// This process's own reading of what the driver reads from outside
    /// (TASK_VM_INFO, as MemoryWatch reads it), and the core's account of its
    /// payload bytes against B.
    static func statsJSON() -> String {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<natural_t>.size)
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        var parts: [String] = []
        if result == KERN_SUCCESS {
            parts.append("\"phys_footprint\":\(info.phys_footprint)")
            parts.append("\"phys_footprint_peak\":\(max(0, info.ledger_phys_footprint_peak))")
            parts.append("\"resident\":\(info.resident_size)")
            parts.append("\"resident_peak\":\(info.resident_size_peak)")
        }
        parts.append("\"core\":\(memoryStats())")
        return "{" + parts.joined(separator: ",") + "}"
    }

    /// As EngineHost.pinnedAddress: the IPv4 address of the interface the
    /// pin binds the engines' sockets to.
    static func pinnedAddress() throws -> String {
        let fd = socket(AF_INET, SOCK_STREAM, 0)
        guard fd >= 0 else { throw Failure("socket: \(String(cString: strerror(errno)))") }
        defer { close(fd) }
        guard TunPlatform.pinToPhysicalInterface(fd) else { throw Failure("the pin found no physical interface") }
        var index: UInt32 = 0
        var length = socklen_t(MemoryLayout<UInt32>.size)
        guard getsockopt(fd, IPPROTO_IP, 25, &index, &length) == 0, index != 0 else {
            throw Failure("the pinned socket names no interface")
        }
        var name = [CChar](repeating: 0, count: Int(IFNAMSIZ))
        guard if_indextoname(index, &name) != nil else { throw Failure("no name for interface \(index)") }
        let interface = String(cString: name)
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0, let first = list else { throw Failure("getifaddrs failed") }
        defer { freeifaddrs(list) }
        var entry: UnsafeMutablePointer<ifaddrs>? = first
        while let current = entry {
            let item = current.pointee
            if String(cString: item.ifa_name) == interface, let raw = item.ifa_addr, raw.pointee.sa_family == sa_family_t(AF_INET) {
                var text = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
                let address = raw.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee.sin_addr }
                var copy = address
                if inet_ntop(AF_INET, &copy, &text, socklen_t(text.count)) != nil {
                    return String(cString: text)
                }
            }
            entry = item.ifa_next
        }
        throw Failure("\(interface), the pin's interface, has no IPv4 address")
    }

    static func base64url(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}

struct Failure: Error, CustomStringConvertible {
    let description: String
    init(_ description: String) { self.description = description }
}
