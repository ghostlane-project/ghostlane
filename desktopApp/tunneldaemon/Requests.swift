// Reading what a client asks and writing the reply, with a limit on how long
// either may take. The socket is open to every local user, and a program the
// signature check admits can connect and then say nothing: it costs that
// thread some seconds and nobody else anything.
import Foundation

/// How long one read or write may wait, and how long a whole request may take to arrive.
let requestPatience: (step: TimeInterval, whole: TimeInterval) = (5, 10)

/// Gives [fd] its limits on a read and a write.
func limitWaits(_ fd: Int32, to seconds: TimeInterval) {
    var wait = timeval(tv_sec: Int(seconds), tv_usec: Int32((seconds - seconds.rounded(.down)) * 1_000_000))
    let size = socklen_t(MemoryLayout<timeval>.size)
    _ = setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &wait, size)
    _ = setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &wait, size)
}

/// Read until the newline that ends a request.
///
/// Not one `recv`: a stream socket may hand over a request in pieces, and a
/// config with a dozen route exclusions is comfortably large enough for that to
/// happen. A single read would parse half a request as a whole one and answer
/// "unparseable" to something perfectly well formed.
///
/// Up to 4 MiB: a start under "only blocked sites through the tunnel" carries the
/// blocked lists, about 860 KB in base64 today, and they grow. Older daemons stop
/// at 1 MiB, which the app keeps a start under (MacOsTunControllerTest).
///
/// Nil for one that sent no whole request in time.
func readRequest(_ fd: Int32, within: (step: TimeInterval, whole: TimeInterval) = requestPatience) -> String? {
    limitWaits(fd, to: within.step)
    let deadline = Date().addingTimeInterval(within.whole)
    var collected = Data()
    var chunk = [UInt8](repeating: 0, count: 16 * 1024)
    while collected.count < 4 * 1_048_576 && Date() < deadline {
        let read = recv(fd, &chunk, chunk.count, 0)
        if read < 0 && errno == EINTR { continue }
        if read < 0 { return nil }
        if read == 0 { break }
        collected.append(contentsOf: chunk[0..<read])
        if chunk[0..<read].contains(UInt8(ascii: "\n")) { break }
    }
    guard !collected.isEmpty, Date() < deadline else { return nil }
    return String(data: collected, encoding: .utf8)
}

func sendReply(_ data: Data, to fd: Int32) {
    data.withUnsafeBytes { buffer in
        var offset = 0
        while offset < buffer.count {
            let written = write(fd, buffer.baseAddress!.advanced(by: offset), buffer.count - offset)
            if written <= 0 { return }
            offset += written
        }
    }
}

/// The process at the other end of [fd], by the kernel's word; nil when it has none to say.
func peerProcess(_ fd: Int32) -> pid_t? {
    var pid: pid_t = 0
    var length = socklen_t(MemoryLayout<pid_t>.size)
    // SOL_LOCAL and LOCAL_PEERPID, as <sys/un.h> has them.
    let read = getsockopt(fd, 0, 0x002, &pid, &length)
    return read == 0 && pid > 0 ? pid : nil
}
