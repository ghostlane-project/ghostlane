import Darwin
import Foundation

/// The server a probed line goes to, standing in for a real one: a SOCKS5
/// proxy on loopback that takes any host and answers the two questions of
/// `LineProbeClient.smartConnect` itself, in plain HTTP: a 204, and 64 KB,
/// whole or frozen after its first 16.
final class SocksUpstream: @unchecked Sendable {
    enum Line: Sendable {
        case whole
        /// As Russian DPI does it: 16 KB, then nothing, the connection left open.
        case frozen
    }

    let port: UInt16
    private let fd: Int32
    private let line: Line
    private let lock = NSLock()
    private var hosts: [String] = []
    private var stopped = false
    private let served = DispatchSemaphore(value: 0)
    private let members = DispatchGroup()

    init(_ line: Line) throws {
        let listener = Darwin.socket(AF_INET, SOCK_STREAM, 0)
        guard listener >= 0 else { throw PipeHubFailure("socket: \(String(cString: strerror(errno)))") }
        var address = sockaddr_in()
        address.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        address.sin_family = sa_family_t(AF_INET)
        address.sin_addr.s_addr = inet_addr("127.0.0.1")
        var length = socklen_t(MemoryLayout<sockaddr_in>.size)
        let bound = withUnsafeMutablePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                Darwin.bind(listener, $0, length) == 0 && Darwin.listen(listener, 16) == 0
                    && getsockname(listener, $0, &length) == 0
            }
        }
        guard bound else {
            let reason = String(cString: strerror(errno))
            Darwin.close(listener)
            throw PipeHubFailure("bind: \(reason)")
        }
        self.line = line
        fd = listener
        port = UInt16(bigEndian: address.sin_port)
        Thread { [self] in serve() }.start()
    }

    /// The hosts asked for so far, in order.
    var asked: [String] {
        lock.lock()
        defer { lock.unlock() }
        return hosts
    }

    /// Stops taking connections, lets go of the ones in, and closes. Once.
    func stop() {
        lock.lock()
        stopped = true
        lock.unlock()
        served.wait()
        members.wait()
        Darwin.close(fd)
    }

    private var isStopped: Bool {
        lock.lock()
        defer { lock.unlock() }
        return stopped
    }

    private func serve() {
        while !isStopped {
            var poller = pollfd(fd: fd, events: Int16(POLLIN), revents: 0)
            guard poll(&poller, 1, 100) > 0 else { continue }
            let member = Darwin.accept(fd, nil, nil)
            guard member >= 0 else { continue }
            members.enter()
            Thread { [self] in
                handle(member)
                Darwin.close(member)
                members.leave()
            }.start()
        }
        served.signal()
    }

    private func handle(_ member: Int32) {
        var on: Int32 = 1
        setsockopt(member, SOL_SOCKET, SO_NOSIGPIPE, &on, socklen_t(MemoryLayout<Int32>.size))
        guard let greeting = receive(member, 2), let methods = receive(member, Int(greeting[1])) else { return }
        // Any login is taken: whose line it is is not what is tested here.
        guard greeting[0] == 5, methods.contains(2) else { return send(member, [5, 0xff]) }
        send(member, [5, 2])
        guard let user = receive(member, 2), receive(member, Int(user[1])) != nil,
              let password = receive(member, 1), receive(member, Int(password[0])) != nil
        else { return }
        send(member, [1, 0])
        guard let request = receive(member, 4), request[1] == 1 else { return }
        let host: String
        switch request[3] {
        case 1:
            guard let address = receive(member, 4) else { return }
            host = address.map { String($0) }.joined(separator: ".")
        case 3:
            guard let length = receive(member, 1), let name = receive(member, Int(length[0])) else { return }
            host = String(decoding: name, as: UTF8.self)
        default: return
        }
        guard receive(member, 2) != nil else { return }
        lock.lock()
        hosts.append(host)
        lock.unlock()
        send(member, [5, 0, 0, 1, 0, 0, 0, 0, 0, 0])

        var head = ""
        while !head.hasSuffix("\r\n\r\n") {
            guard head.utf8.count < 8192, let byte = receive(member, 1) else { return }
            head.unicodeScalars.append(Unicode.Scalar(byte[0]))
        }
        if head.hasPrefix("GET /generate_204 ") {
            return send(member, Array("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".utf8))
        }
        send(member, Array("HTTP/1.1 200 OK\r\nContent-Length: 65536\r\nConnection: close\r\n\r\n".utf8))
        switch line {
        case .whole:
            send(member, [UInt8](repeating: 7, count: 65_536))
        case .frozen:
            send(member, [UInt8](repeating: 7, count: 16_384))
            _ = receive(member, 1)
        }
    }

    /// `count` bytes, or nil when the other side went or this one is stopped.
    private func receive(_ member: Int32, _ count: Int) -> [UInt8]? {
        var bytes: [UInt8] = []
        while bytes.count < count {
            if isStopped { return nil }
            var poller = pollfd(fd: member, events: Int16(POLLIN), revents: 0)
            guard poll(&poller, 1, 100) > 0 else { continue }
            var buffer = [UInt8](repeating: 0, count: count - bytes.count)
            let got = buffer.withUnsafeMutableBytes { Darwin.read(member, $0.baseAddress!, $0.count) }
            guard got > 0 else { return nil }
            bytes += buffer.prefix(got)
        }
        return bytes
    }

    private func send(_ member: Int32, _ bytes: [UInt8]) {
        var sent = 0
        while sent < bytes.count {
            let count = bytes.withUnsafeBytes { Darwin.write(member, $0.baseAddress! + sent, bytes.count - sent) }
            guard count > 0 else { return }
            sent += count
        }
    }
}
