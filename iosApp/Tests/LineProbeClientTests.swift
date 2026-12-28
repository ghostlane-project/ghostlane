import Foundation

// The probe's client against scripts/p6-tests/ios-line-probe.sh's stub: a SOCKS5
// port with a login, whose hosts answer as their names say. The script gives the
// stub's port as the first argument. Prints a line per check; leaves with 1 after
// a failure.

@main
enum LineProbeClientTests {
    nonisolated(unsafe) static var failed = false

    static func check(_ what: String, _ holds: Bool) {
        print("\(holds ? "ok  " : "FAIL") \(what)")
        if !holds { failed = true }
    }

    static func timed(_ work: () -> Bool) -> (Bool, TimeInterval) {
        let from = ProcessInfo.processInfo.systemUptime
        let result = work()
        return (result, ProcessInfo.processInfo.systemUptime - from)
    }

    static func main() {
        guard CommandLine.arguments.count > 1, let port = UInt16(CommandLine.arguments[1]) else {
            print("FAIL the stub's port is not given")
            exit(1)
        }
        let bulk = 65_536
        let small = LineProbeClient.Question(host: "small.test", path: "/generate_204", status: 204, atLeast: 0)
        func big(_ host: String) -> LineProbeClient.Question {
            LineProbeClient.Question(host: host, path: "/__down?bytes=65536", status: 200, atLeast: bulk)
        }
        /// `host`, and another to ask when it refuses.
        func spared(_ host: String, _ spare: String) -> LineProbeClient.Question {
            var question = big(host)
            question.spare = [big(spare)]
            return question
        }
        func client(_ timeout: TimeInterval = 5, password: String = "stub-password") -> LineProbeClient {
            LineProbeClient(port: port, user: "stub-user", password: password, timeout: timeout)
        }

        check("a line that answers both passes", client().passes([small, big("whole.test")]))
        check("an answer in crumbs is put together", client().passes([big("crumbs.test")]))
        check("no question is no pass", !client().passes([]))

        let (frozen, waited) = timed { client(1.5).passes([small, big("frozen.test")]) }
        check("a line frozen after 16 KB does not pass", !frozen)
        check("and is given up on at the timeout (\(waited))", waited >= 1.4 && waited < 2.5)

        check("a body that ends early does not pass", !client().passes([big("short.test")]))
        check("another status does not pass", !client().passes([
            LineProbeClient.Question(host: "whole.test", path: "/", status: 204, atLeast: 0),
        ]))
        check("a site that turns the address away does not pass", !client().passes([big("forbidden.test")]))
        check("and another is asked for the same", client().passes([small, spared("forbidden.test", "whole.test")]))
        check("which has to answer whole", !client().passes([spared("forbidden.test", "short.test")]))
        check("a body that ends early is not asked for again", !client().passes([spared("short.test", "whole.test")]))
        check("a refused CONNECT does not pass", !client().passes([big("refused.test")]))
        check("something that is not HTTP does not pass", !client().passes([big("noise.test")]))
        check("a wrong login does not pass", !client(password: "another").passes([small]))

        let cancelled = client(20)
        DispatchQueue.global().asyncAfter(deadline: .now() + 0.5) { cancelled.cancel() }
        let (answer, took) = timed { cancelled.passes([big("frozen.test")]) }
        check("a cancelled probe does not pass", !answer)
        check("and ends at once (\(took))", took < 1.5)

        guard let free = LineProbeClient.freePort() else {
            check("there is a free port", false)
            exit(1)
        }
        check("a free port is not the stub's", free != port && free > 0)
        let (nobody, gaveUp) = timed {
            LineProbeClient(port: free, user: "u", password: "p", timeout: 1).passes([small])
        }
        check("a port nobody listens on does not pass (\(gaveUp))", !nobody && gaveUp < 2)

        check("an address is its own answer", LineProbeClient.addresses(of: "192.0.2.7") == ["192.0.2.7"])
        check("a name is resolved, IPv4 first", LineProbeClient.addresses(of: "localhost").first == "127.0.0.1")
        check("a name with no address has none", LineProbeClient.addresses(of: "no-such-name.invalid").isEmpty)
        check("smart connect asks for more than a frozen connection carries",
              LineProbeClient.smartConnect.contains { $0.atLeast > 20 * 1024 })

        exit(failed ? 1 : 0)
    }
}
