// The tunnel that the engine serves itself: a utun of this daemon's own, its
// descriptor handed to the engine that asks for it.
//
// Only root makes a utun, and it goes with its last descriptor. The daemon
// makes it, gives it its addresses and keeps the descriptor, which it never
// reads; an engine of this team's, run by the user who put the tunnel up, is
// given the same descriptor over the socket it asks on (SCM_RIGHTS). The
// connection it asked over stays open for as long as the interface is its own:
// closing it tells the engine to give the interface up.
//
// Every descriptor here is close-on-exec, so that no program this daemon runs
// inherits the tunnel.
import Foundation

final class OwnTunnel {
    let name: String
    let mtu: Int
    private let descriptor: Int32
    /// The connection of the engine that was handed the descriptor; -1 for none.
    private var taker: Int32 = -1
    private var down = false

    private init(name: String, mtu: Int, descriptor: Int32) {
        self.name = name
        self.mtu = mtu
        self.descriptor = descriptor
    }

    /// The utun [request] names, up with its addresses and MTU. The name has
    /// been read as a utun's (TunRequest), and everything given to ifconfig as
    /// an address or a number.
    static func make(_ request: TunRequest) throws -> OwnTunnel {
        guard let number = Int(request.name.dropFirst(4)) else {
            throw DaemonError.message("the tunnel's interface is not a utun")
        }
        let tunnel = OwnTunnel(name: request.name, mtu: request.mtu, descriptor: try utun(number))
        do {
            try ifconfig([
                request.name, "inet", request.ipv4, request.ipv4,
                "netmask", "255.255.255.255", "mtu", String(request.mtu), "up",
            ])
            if let ipv6 = request.ipv6 {
                try ifconfig([request.name, "inet6", ipv6, "prefixlen", "126"])
            }
            guard TunnelChild.isUp(request.name, holding: request.ipv4) else {
                throw DaemonError.message("\(request.name) did not come up")
            }
        } catch {
            tunnel.takeDown()
            throw error
        }
        return tunnel
    }

    // As <sys/kern_control.h> and <sys/sys_domain.h> have them, written out so
    // that the build does not depend on what of them Swift imports.
    private static let controlName = "com.apple.net.utun_control"
    private static let systemDomain: Int32 = 32 // PF_SYSTEM and AF_SYSTEM
    private static let controlProtocol: Int32 = 2 // SYSPROTO_CONTROL
    private static let systemControl: UInt16 = 2 // AF_SYS_CONTROL
    private static let controlInfo: UInt = 0xC064_4E03 // CTLIOCGINFO

    /// utun[number]. One that is taken may be the last tunnel's, which its
    /// engine is still closing: it is asked for again for two seconds.
    private static func utun(_ number: Int) throws -> Int32 {
        let deadline = Date().addingTimeInterval(2)
        while true {
            let descriptor = socket(systemDomain, SOCK_DGRAM, controlProtocol)
            guard descriptor >= 0 else { throw DaemonError.message("no utun socket: \(words(errno))") }
            _ = fcntl(descriptor, F_SETFD, FD_CLOEXEC)
            // struct ctl_info: the control's id, then its name in 96 bytes.
            var info = [UInt8](repeating: 0, count: 100)
            info.replaceSubrange(4..<(4 + controlName.utf8.count), with: controlName.utf8)
            let found = info.withUnsafeMutableBytes { ioctl(descriptor, controlInfo, $0.baseAddress!) }
            guard found == 0 else {
                let why = words(errno)
                close(descriptor)
                throw DaemonError.message("the system names no utun control: \(why)")
            }
            // struct sockaddr_ctl: length, family, AF_SYS_CONTROL, the id, the
            // unit (the utun's number and one), and zeros.
            var address = [UInt8](repeating: 0, count: 32)
            address[0] = 32
            address[1] = UInt8(systemDomain)
            withUnsafeBytes(of: systemControl) { address.replaceSubrange(2..<4, with: $0) }
            address.replaceSubrange(4..<8, with: info[0..<4])
            withUnsafeBytes(of: UInt32(number + 1)) { address.replaceSubrange(8..<12, with: $0) }
            let connected = address.withUnsafeBytes {
                connect(descriptor, $0.baseAddress!.assumingMemoryBound(to: sockaddr.self), socklen_t(32))
            }
            if connected == 0 { return descriptor }
            let code = errno
            close(descriptor)
            if code != EBUSY { throw DaemonError.message("utun\(number) was refused: \(words(code))") }
            if Date() >= deadline { throw DaemonError.message("utun\(number) is taken") }
            usleep(50_000)
        }
    }

    private static func ifconfig(_ arguments: [String]) throws {
        let task = Process()
        task.executableURL = URL(fileURLWithPath: "/sbin/ifconfig")
        task.arguments = arguments
        let output = Pipe()
        task.standardOutput = output
        task.standardError = output
        try task.run()
        let data = output.fileHandleForReading.readDataToEndOfFile()
        output.fileHandleForReading.closeFile()
        task.waitUntilExit()
        guard task.terminationStatus == 0 else {
            let said = String(data: data, encoding: .utf8) ?? ""
            throw DaemonError.message("ifconfig refused \(arguments.joined(separator: " ")): \(said.suffix(200))")
        }
    }

    /// Whether an engine has it: the connection it was handed over on is still
    /// open. Nothing is expected over it, so what comes is read and dropped.
    var taken: Bool {
        guard taker >= 0 else { return false }
        var bytes = [UInt8](repeating: 0, count: 256)
        for _ in 0..<64 {
            let count = recv(taker, &bytes, bytes.count, MSG_DONTWAIT)
            if count > 0 { continue }
            if count < 0 && (errno == EAGAIN || errno == EINTR) { return true }
            close(taker)
            taker = -1
            return false
        }
        return true
    }

    /// Sends [line] with the utun's descriptor beside it, and keeps
    /// [connection] as the taker's. False when it could not be sent; the
    /// connection is then the caller's still.
    func hand(_ line: Data, to connection: Int32) -> Bool {
        guard !down, !taken else { return false }
        // cmsghdr { length, level, type } and one descriptor: 16 bytes here.
        var control = [UInt8](repeating: 0, count: 16)
        withUnsafeBytes(of: socklen_t(16)) { control.replaceSubrange(0..<4, with: $0) }
        withUnsafeBytes(of: Int32(SOL_SOCKET)) { control.replaceSubrange(4..<8, with: $0) }
        withUnsafeBytes(of: Int32(SCM_RIGHTS)) { control.replaceSubrange(8..<12, with: $0) }
        withUnsafeBytes(of: descriptor) { control.replaceSubrange(12..<16, with: $0) }
        var bytes = [UInt8](line)
        let sent = bytes.withUnsafeMutableBytes { body -> Int in
            control.withUnsafeMutableBytes { held -> Int in
                var part = iovec(iov_base: body.baseAddress, iov_len: body.count)
                return withUnsafeMutablePointer(to: &part) { parts -> Int in
                    var message = msghdr()
                    message.msg_iov = parts
                    message.msg_iovlen = 1
                    message.msg_control = held.baseAddress
                    message.msg_controllen = socklen_t(held.count)
                    return sendmsg(connection, &message, 0)
                }
            }
        }
        guard sent > 0 else { return false }
        if sent < line.count { sendReply(line.suffix(line.count - sent), to: connection) }
        taker = connection
        return true
    }

    /// The taker's connection first, then the daemon's own descriptor: the
    /// interface goes once the engine has closed its own.
    func takeDown() {
        guard !down else { return }
        down = true
        if taker >= 0 {
            close(taker)
            taker = -1
        }
        close(descriptor)
    }

    private static func words(_ code: Int32) -> String {
        String(cString: strerror(code))
    }
}
