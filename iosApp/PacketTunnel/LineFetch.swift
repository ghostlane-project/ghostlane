import Foundation
import Network

/// The SOCKS5 port of the line that runs inside the extension, with the login
/// it asks for.
struct LineSocks: Equatable {
    let port: UInt16
    let user: String
    let password: String
}

/// A GET the extension makes by its own choice, sent through the line.
///
/// A socket the extension opens is not routed into its own tunnel: the system
/// keeps a provider's traffic out of it. So the request goes into the line's
/// SOCKS port on loopback, by name, and the exit resolves and dials it. When
/// the line does not take it, the request fails. There is no other way out.
///
/// From iOS 17 that is `URLSession` with a proxy that takes a login and never
/// falls back. Before, the system's session has no such proxy, so the socket is
/// opened by `LineProbeClient` and the system's TLS runs over it.
enum LineFetch {
    typealias Completion = @Sendable (Data?, URLResponse?, Error?) -> Void

    private static let timeout: TimeInterval = 30
    /// The most of an answer that is held: the extension has little memory.
    private static let maxAnswer = 4 * 1024 * 1024
    private static let maxRedirects = 5

    static func get(_ request: URLRequest, through line: LineSocks, completion: @escaping Completion) {
        if #available(iOS 17.0, macOS 14.0, *) {
            let session = self.session(through: line)
            session.dataTask(with: request, completionHandler: completion).resume()
            session.finishTasksAndInvalidate()
        } else {
            DispatchQueue.global(qos: .utility).async {
                let answer = streamed(request, through: line)
                completion(answer?.body, answer?.response, answer == nil ? URLError(.cannotConnectToHost) : nil)
            }
        }
    }

    @available(iOS 17.0, macOS 14.0, *)
    static func session(through line: LineSocks) -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 20
        configuration.timeoutIntervalForResource = timeout
        configuration.waitsForConnectivity = false
        var proxy = ProxyConfiguration(socksv5Proxy: .hostPort(
            host: "127.0.0.1", port: NWEndpoint.Port(integerLiteral: line.port)
        ))
        proxy.applyCredential(username: line.user, password: line.password)
        // Off is the default; said here because the whole point rests on it.
        proxy.allowFailover = false
        configuration.proxyConfigurations = [proxy]
        return URLSession(configuration: configuration)
    }

    // MARK: Before iOS 17

    /// Blocking. Follows redirects, never from https to http.
    static func streamed(_ request: URLRequest, through line: LineSocks) -> (body: Data, response: HTTPURLResponse)? {
        guard var url = request.url else { return nil }
        let headers = request.allHTTPHeaderFields ?? [:]
        let deadline = ProcessInfo.processInfo.systemUptime + timeout
        for _ in 0...maxRedirects {
            let left = deadline - ProcessInfo.processInfo.systemUptime
            guard left > 0, let answer = once(url, headers: headers, through: line, timeout: left) else { return nil }
            guard [301, 302, 303, 307, 308].contains(answer.response.statusCode),
                  let location = answer.response.value(forHTTPHeaderField: "Location") else { return answer }
            guard let next = URL(string: location, relativeTo: url)?.absoluteURL,
                  next.scheme == "https" || (next.scheme == "http" && url.scheme == "http") else { return nil }
            url = next
        }
        return nil
    }

    private static func once(
        _ url: URL, headers: [String: String], through line: LineSocks, timeout: TimeInterval
    ) -> (body: Data, response: HTTPURLResponse)? {
        guard let scheme = url.scheme?.lowercased(), scheme == "https" || scheme == "http",
              let host = url.host,
              let port = UInt16(exactly: url.port ?? (scheme == "https" ? 443 : 80)) else { return nil }
        let client = LineProbeClient(port: line.port, user: line.user, password: line.password, timeout: timeout)
        guard let fd = client.tunnelled(to: host, port: port) else { return nil }
        defer { close(fd) }
        // The streams below wait on the socket themselves; a shutdown when the
        // time is up is what ends a wait on a far end that says nothing.
        guard fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) & ~O_NONBLOCK) == 0 else { return nil }
        let timer = DispatchSource.makeTimerSource(queue: DispatchQueue.global(qos: .utility))
        timer.schedule(deadline: .now() + timeout)
        timer.setEventHandler { shutdown(fd, SHUT_RDWR) }
        timer.resume()
        defer { timer.cancel() }

        var readStream: Unmanaged<CFReadStream>?
        var writeStream: Unmanaged<CFWriteStream>?
        CFStreamCreatePairWithSocket(nil, fd, &readStream, &writeStream)
        guard let readStream, let writeStream else { return nil }
        let input = readStream.takeRetainedValue() as InputStream
        let output = writeStream.takeRetainedValue() as OutputStream
        if scheme == "https" {
            let settings = [kCFStreamSSLPeerName as String: host]
            for stream in [input as Stream, output as Stream] {
                stream.setProperty(StreamSocketSecurityLevel.negotiatedSSL.rawValue, forKey: .socketSecurityLevelKey)
                stream.setProperty(settings, forKey: Stream.PropertyKey(kCFStreamPropertySSLSettings as String))
            }
        }
        input.open()
        output.open()
        defer {
            input.close()
            output.close()
        }

        var path = URLComponents(url: url, resolvingAgainstBaseURL: true)?.percentEncodedPath ?? ""
        if path.isEmpty { path = "/" }
        if let query = URLComponents(url: url, resolvingAgainstBaseURL: true)?.percentEncodedQuery {
            path += "?" + query
        }
        var head = "GET \(path) HTTP/1.1\r\nHost: \(url.port.map { "\(host):\($0)" } ?? host)\r\n"
        for (name, value) in headers where !value.contains("\r") && !value.contains("\n") {
            head += "\(name): \(value)\r\n"
        }
        head += "Accept-Encoding: identity\r\nConnection: close\r\n\r\n"
        let bytes = Array(head.utf8)
        var sent = 0
        while sent < bytes.count {
            let count = bytes.withUnsafeBufferPointer { output.write($0.baseAddress! + sent, maxLength: bytes.count - sent) }
            guard count > 0 else { return nil }
            sent += count
        }

        var answer = Data()
        var buffer = [UInt8](repeating: 0, count: 16 * 1024)
        while true {
            let count = input.read(&buffer, maxLength: buffer.count)
            if count < 0 { return nil }
            if count > 0 { answer.append(buffer, count: count) }
            if let parsed = LineAnswer.parse(answer, ended: count == 0) {
                guard let response = HTTPURLResponse(
                    url: url, statusCode: parsed.status, httpVersion: "HTTP/1.1", headerFields: parsed.headers
                ) else { return nil }
                return (parsed.body, response)
            }
            if count == 0 || answer.count > maxAnswer { return nil }
        }
    }
}
