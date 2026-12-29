import Foundation

/// The extension's own request (`LineFetch`, what RoomKeeper reads the room
/// list with), against iosApp/Tests/line_fetch_servers.py on this machine: a
/// SOCKS5 port that stands for the line, and a web server reached by a name
/// only that port knows, and by the machine's own address as well.
///
/// The system's session takes no proxy to an address of the machine itself, as
/// it takes none to loopback. So what it does without a line is asked of
/// servers elsewhere, which this machine reaches directly: the test needs the
/// internet for that.
///
/// Arguments: the SOCKS port, the web server's port and address, and the file
/// it writes each request's path into. With LINE_FETCH_DIRECT=1 in the
/// environment the requests are made by the system's own session instead,
/// which has to fail this test.
@main
enum LineFetchTests {
    static var failed = false

    static func check(_ condition: Bool, _ message: String, line: Int = #line) {
        if !condition {
            print("FAIL line \(line): \(message)")
            failed = true
        }
    }

    struct Answer: Sendable {
        let status: Int
        let body: String
    }

    static func fetch(_ url: String, _ line: LineSocks, streamed: Bool) -> Answer? {
        var request = URLRequest(url: URL(string: url)!)
        request.setValue("yes", forHTTPHeaderField: "X-Line-Test")
        request.timeoutInterval = 10
        if ProcessInfo.processInfo.environment["LINE_FETCH_DIRECT"] == "1" {
            return wait { done in
                URLSession(configuration: .ephemeral).dataTask(with: request, completionHandler: done).resume()
            }
        }
        if streamed {
            guard let answer = LineFetch.streamed(request, through: line) else { return nil }
            return Answer(status: answer.response.statusCode, body: String(decoding: answer.body, as: UTF8.self))
        }
        return wait { done in LineFetch.get(request, through: line, completion: done) }
    }

    final class Box: @unchecked Sendable { var answer: Answer? }

    static func wait(_ start: (@escaping LineFetch.Completion) -> Void) -> Answer? {
        let box = Box()
        let done = DispatchSemaphore(value: 0)
        start { data, response, error in
            if error == nil, let http = response as? HTTPURLResponse, let data {
                box.answer = Answer(status: http.statusCode, body: String(decoding: data, as: UTF8.self))
            }
            done.signal()
        }
        _ = done.wait(timeout: .now() + 40)
        return box.answer
    }

    static func parsing() {
        func parse(_ text: String, ended: Bool = false) -> LineAnswer.Parsed? {
            LineAnswer.parse(Data(text.utf8), ended: ended)
        }
        check(parse("HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\nab") == nil, "short of its length")
        check(parse("HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\nab", ended: true) == nil, "cut short is no answer")
        check(parse("HTTP/1.1 200 OK\r\ncontent-length: 3\r\n\r\nabc")?.body == Data("abc".utf8), "by length")
        check(parse("HTTP/1.1 200 OK\r\n\r\nabc") == nil, "no length: whole at the end only")
        check(parse("HTTP/1.1 200 OK\r\n\r\nabc", ended: true)?.body == Data("abc".utf8), "ended")
        check(parse("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nab\r\n1\r\nc\r\n0\r\n\r\n")?.body
              == Data("abc".utf8), "chunks")
        check(parse("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nab\r\n", ended: true) == nil, "no last chunk")
        check(parse("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nffffffffffffffff\r\n", ended: true) == nil, "a size that is none")
        check(parse("HTTP/1.1 204 No Content\r\n\r\n")?.status == 204, "no body")
        check(parse("junk\r\n\r\n", ended: true) == nil, "not HTTP")
    }

    static func main() {
        let arguments = CommandLine.arguments
        let socks = UInt16(arguments[1])!
        let web = arguments[2]
        let address = arguments[3]
        let hits = arguments[4]
        let line = LineSocks(port: socks, user: "u", password: "p")
        func seen(_ path: String) -> Bool {
            (try? String(contentsOfFile: hits, encoding: .utf8))?.contains(path + "\n") == true
        }

        parsing()
        var ways = [true]
        if #available(macOS 14.0, *) { ways.append(false) } else { check(false, "this test needs macOS 14") }
        for streamed in ways {
            let way = streamed ? "streamed" : "session"
            // A name that exists only behind the line.
            let through = fetch("http://list.invalid:\(web)/list-\(way)", line, streamed: streamed)
            check(through?.status == 200 && through?.body == "room list", "\(way): the list arrives through the line")
            let moved = fetch("http://list.invalid:\(web)/moved-\(way)", line, streamed: streamed)
            check(moved?.status == 200 && moved?.body == "room list", "\(way): a redirect is followed through the line")

            // No line, a line that refuses the login: nothing goes, though the
            // server is one this machine reaches without any line.
            let gone = LineSocks(port: 1, user: "u", password: "p")
            let wrong = LineSocks(port: socks, user: "u", password: "other")
            for elsewhere in ["http://captive.apple.com/hotspot-detect.html", "http://1.1.1.1/"] {
                let direct = wait { done in
                    let request = URLRequest(url: URL(string: elsewhere)!, timeoutInterval: 10)
                    URLSession(configuration: .ephemeral).dataTask(with: request, completionHandler: done).resume()
                }
                check(direct != nil, "\(elsewhere) answers this machine directly, or nothing is proven")
                check(fetch(elsewhere, gone, streamed: streamed) == nil, "\(way): no line, no answer of \(elsewhere)")
                check(fetch(elsewhere, wrong, streamed: streamed) == nil, "\(way): a refused login, no answer of \(elsewhere)")
            }
            guard streamed else { continue }
            let beside = "http://\(address):\(web)"
            check(fetch("\(beside)/no-line-\(way)", gone, streamed: streamed) == nil, "\(way): no line, no answer")
            check(!seen("/no-line-\(way)"), "\(way): no line, and the server saw nothing")
            check(fetch("\(beside)/wrong-login-\(way)", wrong, streamed: streamed) == nil, "\(way): a refused login, no answer")
            check(!seen("/wrong-login-\(way)"), "\(way): a refused login, and the server saw nothing")
        }
        if failed { exit(1) }
        print("line fetch: ok")
    }
}
