import Foundation
#if canImport(Darwin)
import Darwin
#else
import Glibc
#endif

/// Compiled with the production ExtModule.swift by scripts/test-ios-ext-module.sh,
/// and run against the test double module (iosApp/Tests/ExtModule/ext-double.c,
/// built by the script as a shared library): the loader finds the slot's
/// functions, asks the double about providers, starts a line through it on a
/// loopback port with a login made up here, and gets its log and events back.
/// No device, no framework and no network: a swift.org toolchain on Linux runs
/// it as well as Xcode does.
///
///   ext-module-tests <double library> <state directory>
///
/// ai-generated: the whole file.
@main
enum ExtModuleTests {
    static func check(_ condition: Bool, _ message: String, line: Int = #line) {
        if !condition {
            print("FAIL line \(line): \(message)")
            exit(1)
        }
        print("ok   \(message)")
    }

    /// What the callbacks delivered, from the module's thread.
    final class Seen: @unchecked Sendable {
        private let lock = NSLock()
        private var logLines: [String] = []
        private var eventList: [(Int32, String)] = []
        func log(_ level: Int32, _ line: String) {
            lock.lock(); logLines.append(line); lock.unlock()
        }
        func event(_ kind: Int32, _ detail: String) {
            lock.lock(); eventList.append((kind, detail)); lock.unlock()
        }
        var lines: [String] { lock.lock(); defer { lock.unlock() }; return logLines }
        var events: [(Int32, String)] { lock.lock(); defer { lock.unlock() }; return eventList }
        /// Waits up to a second for an event of `kind`.
        func waitFor(_ kind: Int32) -> String? {
            for _ in 0..<50 {
                if let hit = events.first(where: { $0.0 == kind }) { return hit.1 }
                usleep(20_000)
            }
            return nil
        }
    }

    static func main() {
        let args = CommandLine.arguments
        guard args.count >= 3 else {
            print("usage: ext-module-tests <double library> <state directory>")
            exit(2)
        }
        let library = args[1], stateDir = args[2]

        // A build without a module: nothing to load.
        check(ExtModule.load(path: stateDir + "/no-such-module") == nil, "no file: no module")
        check(ExtModule.symbols.count == 10 && !ExtModule.symbols.contains("glext_set_protect"),
              "ten functions looked up; the protect callback is Android's")

        guard let module = ExtModule.load(path: library) else {
            check(false, "the double loads")
            return
        }
        check(true, "the double loads and speaks version \(ExtModule.abiVersion)")
        check(module.accepts("example") && module.accepts("EXAMPLE"), "it accepts example")
        check(!module.accepts("zoom") && !module.accepts(""), "and nothing else")

        // The refusal for a line no module takes is the app's own sentence.
        check(ExtModule.notCarried(" Zoom ") == "This version of the app does not carry \"zoom\" rooms. Update the app.",
              "the app's sentence, the provider named as the app names it")

        // The login: made up per start, inside the slot's 1 to 255 bytes.
        let a = ExtModule.freshLogin(), b = ExtModule.freshLogin()
        let hex = CharacterSet(charactersIn: "0123456789abcdef")
        check(a.user.count == 32 && a.pass.count == 32, "a login of 32 characters each")
        check(a.user.unicodeScalars.allSatisfy(hex.contains) && a.pass.unicodeScalars.allSatisfy(hex.contains), "in hex")
        check(a.user != b.user && a.pass != b.pass && a.user != a.pass, "fresh every time")

        // The config: the four fields of the line, unread, and the rest.
        let port = freePort()
        guard let json = ExtModule.configJSON(provider: "example", transport: "datachannel", room: "r1", key: "k\"1",
                                              socksPort: port, socksUser: a.user, socksPass: a.pass, stateDir: stateDir),
              let parsed = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any],
              let line = parsed["line"] as? [String: Any]
        else {
            check(false, "the config is JSON")
            return
        }
        check(line["provider"] as? String == "example" && line["transport"] as? String == "datachannel"
              && line["room"] as? String == "r1" && line["key"] as? String == "k\"1", "the line's four fields, as given")
        check((parsed["socks_port"] as? NSNumber)?.intValue == port && parsed["socks_user"] as? String == a.user
              && parsed["socks_pass"] as? String == a.pass && parsed["state_dir"] as? String == stateDir,
              "the port, the login and the directory")
        check(parsed.count == 5 && line.count == 4, "and nothing else")

        // A line: started, ready, its port asking for the login, stopped, freed.
        weak var released: Seen?
        do {
            let seen = Seen()
            released = seen
            guard let handle = module.makeHandle(log: { seen.log($0, $1) }, event: { seen.event($0, $1) }) else {
                check(false, "a handle")
                return
            }
            let started = handle.start(configJSON: json)
            check(started.answer == ExtModule.Answer.ok && started.sentence == nil, "the line starts")
            check(handle.waitReady(timeoutMillis: 2_000).answer == ExtModule.Answer.ok, "and is ready")
            check(seen.waitFor(ExtModule.Event.ready) != nil, "event 1 reaches the sink")
            check(!seen.lines.isEmpty, "log lines reach the sink")
            check(socksAsksForLogin(port: port), "the loopback port is SOCKS5 and demands a login")
            check(handle.start(configJSON: json).answer == ExtModule.Answer.badCall, "a second start is a bad call")
            check(handle.stop(timeoutMillis: 1_000) == ExtModule.Answer.ok, "a stop")
            check(handle.waitReady(timeoutMillis: 10).answer == ExtModule.Answer.badCall, "waiting after a stop is a bad call")
            handle.free()
            check(handle.start(configJSON: json).answer == ExtModule.Answer.badCall, "nothing reaches the module after a free")
            handle.free()
            check(true, "a second free is nothing")
        }
        check(released == nil, "the sink is released once the handle is freed")

        // A refusal: the module's sentence, as the answer and as event 2.
        do {
            let seen = Seen()
            let other = ExtModule.configJSON(provider: "zoom", transport: "datachannel", room: "r", key: "k",
                                             socksPort: freePort(), socksUser: "u", socksPass: "p", stateDir: stateDir)!
            let handle = module.makeHandle(log: { seen.log($0, $1) }, event: { seen.event($0, $1) })!
            let started = handle.start(configJSON: other)
            check(started.answer == ExtModule.Answer.refused && started.sentence == "not a link for this module",
                  "a provider the module does not carry: refused with its sentence")
            check(seen.waitFor(ExtModule.Event.refused) == "not a link for this module", "and event 2")
            handle.free()
        }

        // An end after ready: event 3 with the module's sentence.
        do {
            let seen = Seen()
            let ends = ExtModule.configJSON(provider: "example", transport: "datachannel", room: "ends", key: "k",
                                            socksPort: freePort(), socksUser: "u", socksPass: "p", stateDir: stateDir)!
            let handle = module.makeHandle(log: { seen.log($0, $1) }, event: { seen.event($0, $1) })!
            check(handle.start(configJSON: ends).answer == ExtModule.Answer.ok, "a line that will end starts")
            check(seen.waitFor(ExtModule.Event.ended) == "the session has ended; ask for a new link", "event 3, with its sentence")
            handle.stop(timeoutMillis: 1_000)
            handle.free()
        }
        print("all passed")
    }

    // MARK: - loopback sockets

    static func loopback(port: Int) -> sockaddr_in {
        var address = sockaddr_in()
        #if canImport(Darwin)
        address.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        #endif
        address.sin_family = sa_family_t(AF_INET)
        address.sin_port = in_port_t(UInt16(port).bigEndian)
        address.sin_addr.s_addr = in_addr_t(0x7f00_0001).bigEndian
        return address
    }

    static func tcpSocket() -> Int32 {
        #if canImport(Darwin)
        return socket(AF_INET, SOCK_STREAM, 0)
        #else
        return socket(AF_INET, Int32(SOCK_STREAM.rawValue), 0)
        #endif
    }

    /// A port nobody listens on now: bound to 0, read back, closed.
    static func freePort() -> Int {
        let fd = tcpSocket()
        defer { close(fd) }
        var address = loopback(port: 0)
        var length = socklen_t(MemoryLayout<sockaddr_in>.size)
        let bound = withUnsafeMutablePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { pointer -> Bool in
                bind(fd, pointer, length) == 0 && getsockname(fd, pointer, &length) == 0
            }
        }
        guard bound else { return 0 }
        return Int(UInt16(bigEndian: address.sin_port))
    }

    /// Greets the port as a SOCKS5 client offering only a login, and reads
    /// whether the server picks it (05 02).
    static func socksAsksForLogin(port: Int) -> Bool {
        let fd = tcpSocket()
        defer { close(fd) }
        var address = loopback(port: port)
        let connected = withUnsafePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) == 0
            }
        }
        guard connected else { return false }
        let hello: [UInt8] = [5, 1, 2]
        guard hello.withUnsafeBytes({ write(fd, $0.baseAddress, 3) }) == 3 else { return false }
        var answer = [UInt8](repeating: 0, count: 2)
        var got = 0
        while got < 2 {
            let n = answer.withUnsafeMutableBytes { read(fd, $0.baseAddress! + got, 2 - got) }
            if n <= 0 { return false }
            got += n
        }
        return answer == [5, 2]
    }
}
