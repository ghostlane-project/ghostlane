import Foundation

/// An HTTP/1.1 answer read off a socket of our own (`LineFetch`, before
/// iOS 17). Foundation only.
enum LineAnswer {
    struct Parsed: Equatable {
        let status: Int
        let headers: [String: String]
        let body: Data
    }

    /// The answer in `data` once it is whole; nil while more has to arrive, and
    /// for bytes that are no answer. `ended`: the far end has closed, so what
    /// has no length of its own is whole now, and what has one and is short of
    /// it stays nil.
    static func parse(_ data: Data, ended: Bool) -> Parsed? {
        let bytes = [UInt8](data)
        guard let headEnd = index(of: [13, 10, 13, 10], in: bytes, from: 0) else { return nil }
        let lines = String(decoding: bytes[0..<headEnd], as: UTF8.self).components(separatedBy: "\r\n")
        let status = lines[0].split(separator: " ")
        guard status.count >= 2, status[0].hasPrefix("HTTP/1."), let code = Int(status[1]) else { return nil }
        var headers: [String: String] = [:]
        for line in lines.dropFirst() {
            guard let colon = line.firstIndex(of: ":") else { continue }
            let name = line[..<colon].trimmingCharacters(in: .whitespaces)
            headers[name] = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
        }
        func header(_ name: String) -> String? {
            headers.first { $0.key.caseInsensitiveCompare(name) == .orderedSame }?.value
        }
        let start = headEnd + 4
        if header("Transfer-Encoding")?.lowercased().contains("chunked") == true {
            return unchunked(bytes, from: start).map { Parsed(status: code, headers: headers, body: $0) }
        }
        if let length = header("Content-Length").flatMap({ Int($0) }) {
            guard length >= 0, bytes.count - start >= length else { return nil }
            return Parsed(status: code, headers: headers, body: Data(bytes[start..<(start + length)]))
        }
        if code == 204 || code == 304 { return Parsed(status: code, headers: headers, body: Data()) }
        return ended ? Parsed(status: code, headers: headers, body: Data(bytes[start...])) : nil
    }

    private static func unchunked(_ bytes: [UInt8], from: Int) -> Data? {
        var at = from
        var body = Data()
        while true {
            guard let end = index(of: [13, 10], in: bytes, from: at) else { return nil }
            let size = String(decoding: bytes[at..<end], as: UTF8.self)
                .split(separator: ";", omittingEmptySubsequences: false).first.map(String.init) ?? ""
            guard let count = Int(size.trimmingCharacters(in: .whitespaces), radix: 16), count >= 0 else { return nil }
            at = end + 2
            if count == 0 { return body }
            guard count <= bytes.count - at - 2 else { return nil }
            body.append(contentsOf: bytes[at..<(at + count)])
            at += count + 2
        }
    }

    private static func index(of needle: [UInt8], in bytes: [UInt8], from: Int) -> Int? {
        guard from >= 0, bytes.count - from >= needle.count else { return nil }
        return (from...(bytes.count - needle.count)).first { at in
            needle.indices.allSatisfy { bytes[at + $0] == needle[$0] }
        }
    }
}
