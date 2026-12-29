import Foundation
#if canImport(Darwin)
import Darwin
#elseif canImport(Glibc)
import Glibc
#endif

/// Whether a line carries traffic, asked through its core's own SOCKS5 port:
/// one HTTP request after another, each on a connection of its own, over plain
/// TCP to 127.0.0.1.
///
/// Not URLSession: its SOCKS proxy takes no login before iOS 17, and the port
/// has one, being any app's to reach (SocksLogin in the shared Kotlin). The
/// requests are plain HTTP on purpose: what is asked is whether bytes cross the
/// line, which has its own encryption, and they say nothing of the user.
///
/// Blocking, for a thread of its own. `cancel` ends it from any other thread
/// within `slice`. Foundation and the C library only, so a swift.org toolchain
/// compiles it with its test (scripts/p6-tests/ios-line-probe.sh).
final class LineProbeClient: @unchecked Sendable {

    /// One GET, and what its answer has to be.
    struct Question: Equatable {
        let host: String
        let path: String
        /// The status to be answered.
        let status: Int
        /// The bytes of body that have to arrive. Russian DPI lets a
        /// connection carry 16 to 20 KB and then freezes it without a word, so
        /// a line that passes a small answer is not yet one that works.
        let atLeast: Int
        /// Asked instead when the host answers with another status: it has
        /// turned the exit's address away, and the line carried that answer.
        var spare: [Question] = []
    }

    /// What smart connect asks everywhere (`TransportCheck` in the shared
    /// Kotlin): a 204, then 64 KB whole.
    static let smartConnect = [
        Question(host: "www.gstatic.com", path: "/generate_204", status: 204, atLeast: 0),
        Question(
            host: "speed.cloudflare.com", path: "/__down?bytes=65536", status: 200, atLeast: 65_536,
            spare: [Question(
                host: "ajax.googleapis.com", path: "/ajax/libs/jquery/3.7.1/jquery.min.js", status: 200, atLeast: 65_536
            )]
        ),
    ]

    private let port: UInt16
    private let user: String
    private let password: String
    private let deadline: TimeInterval
    private let lock = NSLock()
    private var cancelled = false

    /// The longest a wait goes on without looking at `cancelled` and the time.
    private static let slice: TimeInterval = 0.1
    /// The most of an answer's head that is read.
    private static let maxHead = 16 * 1024

    /// `timeout` is for all the questions together, from now.
    init(port: UInt16, user: String, password: String, timeout: TimeInterval) {
        self.port = port
        self.user = user
        self.password = password
        self.deadline = LineProbeClient.now() + timeout
    }

    func cancel() {
        lock.lock()
        cancelled = true
        lock.unlock()
    }

    /// The time is up, or the probe was cancelled.
    var over: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cancelled || Self.now() >= deadline
    }

    /// Whether every question was answered as it should be, in time.
    func passes(_ questions: [Question]) -> Bool {
        !questions.isEmpty && questions.allSatisfy { question in
            switch answer(to: question) {
            case .right: return true
            case .refused: return question.spare.contains { answer(to: $0) == .right }
            case .none: return false
            }
        }
    }

    /// The system's answers for `host`, IPv4 ones first; none when it does not
    /// resolve. Asked with no tunnel up, when they are the network's own.
    static func addresses(of host: String) -> [String] {
        var hints = addrinfo()
        hints.ai_family = AF_UNSPEC
        #if canImport(Glibc)
        hints.ai_socktype = Int32(SOCK_STREAM.rawValue)
        #else
        hints.ai_socktype = SOCK_STREAM
        #endif
        var list: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(host, nil, &hints, &list) == 0 else { return [] }
        defer { freeaddrinfo(list) }
        var v4: [String] = [], v6: [String] = []
        var next = list
        while let entry = next {
            var text = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if let address = entry.pointee.ai_addr,
               getnameinfo(address, entry.pointee.ai_addrlen, &text, socklen_t(text.count), nil, 0, NI_NUMERICHOST) == 0 {
                let numeric = text.withUnsafeBufferPointer { String(cString: $0.baseAddress!) }
                if entry.pointee.ai_family == AF_INET { v4.append(numeric) } else { v6.append(numeric) }
            }
            next = entry.pointee.ai_next
        }
        return v4 + v6
    }

    /// A loopback port nothing listens on, or nil. Free when asked: the core
    /// that is then started on it says so if another program was quicker.
    static func freePort() -> UInt16? {
        let fd = openSocket()
        guard fd >= 0 else { return nil }
        defer { close(fd) }
        var address = loopback(0)
        let bound = withUnsafePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                bind(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        guard bound == 0 else { return nil }
        var length = socklen_t(MemoryLayout<sockaddr_in>.size)
        let named = withUnsafeMutablePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { getsockname(fd, $0, &length) }
        }
        return named == 0 ? UInt16(bigEndian: address.sin_port) : nil
    }

    // MARK: One question

    private enum Answer { case right, refused, none }

    /// A socket whose far end is `port` of `host`, reached through the line,
    /// which resolves the name; nil when the line did not take it in time.
    /// Non-blocking, and the caller's to close.
    func tunnelled(to host: String, port: UInt16) -> Int32? {
        guard let fd = connected() else { return nil }
        guard greeted(fd), asked(fd, for: host, port: port) else {
            close(fd)
            return nil
        }
        return fd
    }

    private func answer(to question: Question) -> Answer {
        guard let fd = tunnelled(to: question.host, port: 80) else { return .none }
        defer { close(fd) }
        let request = "GET \(question.path) HTTP/1.1\r\nHost: \(question.host)\r\n"
            + "Cache-Control: no-cache, no-store\r\nConnection: close\r\n\r\n"
        guard send(fd, Array(request.utf8)) else { return .none }

        var head: [UInt8] = []
        let end = Array("\r\n\r\n".utf8)
        var bodyStart: Int?
        while bodyStart == nil {
            guard head.count < Self.maxHead, let more = receive(fd, atMost: 4096), !more.isEmpty else { return .none }
            let from = max(0, head.count - end.count + 1)
            head += more
            bodyStart = Self.index(of: end, in: head, from: from).map { $0 + end.count }
        }
        // "HTTP/1.1 204 No Content"
        let line = String(decoding: head.prefix { $0 != 13 }, as: UTF8.self).split(separator: " ")
        guard line.count >= 2, line[0].hasPrefix("HTTP/1."), let status = Int(line[1]) else { return .none }
        guard status == question.status else { return .refused }

        var body = head.count - (bodyStart ?? head.count)
        while body < question.atLeast {
            guard let more = receive(fd, atMost: 16 * 1024), !more.isEmpty else { return .none }
            body += more.count
        }
        return .right
    }

    /// A connection to the core's port, tried again while the core is not
    /// listening yet.
    private func connected() -> Int32? {
        while !over {
            let fd = Self.openSocket()
            guard fd >= 0 else { return nil }
            var address = Self.loopback(port)
            let result = withUnsafePointer(to: &address) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                    connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
                }
            }
            // Loopback answers at once, so the connect may block; what follows
            // may not.
            if result == 0, fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) | O_NONBLOCK) == 0 { return fd }
            close(fd)
            usleep(50_000)
        }
        return nil
    }

    /// The login of RFC 1929: the port offers no other way in.
    private func greeted(_ fd: Int32) -> Bool {
        let name = Array(user.utf8), secret = Array(password.utf8)
        guard (1...255).contains(name.count), (1...255).contains(secret.count) else { return false }
        guard send(fd, [5, 1, 2]), receive(fd, exactly: 2) == [5, 2] else { return false }
        guard send(fd, [1, UInt8(name.count)] + name + [UInt8(secret.count)] + secret) else { return false }
        return receive(fd, exactly: 2)?.last == 0
    }

    /// CONNECT to `host` by name: the line's far end resolves it.
    private func asked(_ fd: Int32, for host: String, port: UInt16) -> Bool {
        let name = Array(host.utf8)
        guard (1...255).contains(name.count) else { return false }
        let number = [UInt8(port >> 8), UInt8(port & 0xff)]
        guard send(fd, [5, 1, 0, 3, UInt8(name.count)] + name + number) else { return false }
        guard let reply = receive(fd, exactly: 4), reply[0] == 5, reply[1] == 0 else { return false }
        let rest: Int
        switch reply[3] {
        case 1: rest = 4 + 2
        case 4: rest = 16 + 2
        case 3:
            guard let length = receive(fd, exactly: 1) else { return false }
            rest = Int(length[0]) + 2
        default: return false
        }
        return receive(fd, exactly: rest) != nil
    }

    // MARK: The socket

    /// Waits for `events` on `fd`; false once the time is up or the probe cancelled.
    private func ready(_ fd: Int32, _ events: Int32) -> Bool {
        while !over {
            var one = pollfd(fd: fd, events: Int16(events), revents: 0)
            let count = poll(&one, 1, Int32(Self.slice * 1000))
            if count > 0 { return true }
            if count < 0, errno != EINTR { return false }
        }
        return false
    }

    private func send(_ fd: Int32, _ bytes: [UInt8]) -> Bool {
        var sent = 0
        while sent < bytes.count {
            guard ready(fd, POLLOUT) else { return false }
            let count = bytes.withUnsafeBytes { Self.write(fd, $0.baseAddress! + sent, bytes.count - sent) }
            if count > 0 {
                sent += count
            } else if errno != EAGAIN, errno != EINTR {
                return false
            }
        }
        return true
    }

    /// What has arrived, up to `atMost`; empty at the end of the stream, nil on a failure.
    private func receive(_ fd: Int32, atMost: Int) -> [UInt8]? {
        var buffer = [UInt8](repeating: 0, count: atMost)
        while ready(fd, POLLIN) {
            let count = buffer.withUnsafeMutableBytes { read(fd, $0.baseAddress!, atMost) }
            if count >= 0 { return Array(buffer.prefix(count)) }
            if errno != EAGAIN, errno != EINTR { return nil }
        }
        return nil
    }

    private func receive(_ fd: Int32, exactly count: Int) -> [UInt8]? {
        var bytes: [UInt8] = []
        while bytes.count < count {
            guard let more = receive(fd, atMost: count - bytes.count), !more.isEmpty else { return nil }
            bytes += more
        }
        return bytes
    }

    /// A write to a core that has gone is an error and not a signal: SIGPIPE
    /// would end the app.
    private static func openSocket() -> Int32 {
        #if canImport(Glibc)
        return socket(AF_INET, Int32(SOCK_STREAM.rawValue), 0)
        #else
        let fd = socket(AF_INET, SOCK_STREAM, 0)
        var on: Int32 = 1
        if fd >= 0 { setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &on, socklen_t(MemoryLayout<Int32>.size)) }
        return fd
        #endif
    }

    private static func write(_ fd: Int32, _ from: UnsafeRawPointer, _ count: Int) -> Int {
        #if canImport(Glibc)
        return Glibc.send(fd, from, count, Int32(MSG_NOSIGNAL))
        #else
        return Darwin.send(fd, from, count, 0)
        #endif
    }

    private static func loopback(_ port: UInt16) -> sockaddr_in {
        var address = sockaddr_in()
        #if !canImport(Glibc)
        address.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        #endif
        address.sin_family = sa_family_t(AF_INET)
        address.sin_port = port.bigEndian
        address.sin_addr = in_addr(s_addr: inet_addr("127.0.0.1"))
        return address
    }

    private static func index(of needle: [UInt8], in bytes: [UInt8], from: Int) -> Int? {
        guard bytes.count >= needle.count else { return nil }
        return (from...(bytes.count - needle.count)).first { at in
            needle.indices.allSatisfy { bytes[at + $0] == needle[$0] }
        }
    }

    /// Seconds on a clock nobody sets.
    private static func now() -> TimeInterval { ProcessInfo.processInfo.systemUptime }
}
