import Foundation
import SharedUI
import XCTest
@testable import AppRoomCheckBridge

/// Smart connect's probe on the iPhone, in a simulator: SwiftLineProbe,
/// compiled unchanged from iosApp/iosApp with what it is made of, starts a core
/// of its own from a core.json and asks through its port. The line goes to a
/// stand-in proxy on loopback (SocksUpstream), so nothing leaves the machine.
/// That the app hands it the very core.json the tunnel would be started from is
/// held in the shared Kotlin (IosStartHostPinTest).
final class LineProbeTests: XCTestCase {

    /// The app's own `ios-core-socks.json` (`iosCoreSocks`, which the script
    /// that writes this package copies from the reference configs), with this
    /// port, this login and this server.
    func config(port: Int32, server: UInt16) throws -> String {
        var config = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(iosCoreSocks.utf8)) as? [String: Any])
        var inbounds = try XCTUnwrap(config["inbounds"] as? [[String: Any]])
        var settings = try XCTUnwrap(inbounds[0]["settings"] as? [String: Any])
        settings["accounts"] = [["user": "probe-user", "pass": "probe-password"]]
        inbounds[0]["settings"] = settings
        inbounds[0]["port"] = Int(port)
        config["inbounds"] = inbounds
        var outbounds = try XCTUnwrap(config["outbounds"] as? [[String: Any]])
        XCTAssertEqual(outbounds[0]["protocol"] as? String, "socks")
        var line = try XCTUnwrap(outbounds[0]["settings"] as? [String: Any])
        line["address"] = "127.0.0.1"
        line["port"] = Int(server)
        outbounds[0]["settings"] = line
        config["outbounds"] = outbounds
        return String(decoding: try JSONSerialization.data(withJSONObject: config), as: UTF8.self)
    }

    func request(_ config: String, port: Int32, timeoutMillis: Int64 = 10_000) -> IosLineProbeRequest {
        IosLineProbeRequest(
            coreConfig: config, port: port, username: "probe-user", password: "probe-password",
            timeoutMillis: timeoutMillis
        )
    }

    /// Runs a probe and waits for its answer, saying what came back and in how long.
    func answer(
        _ what: String, _ request: IosLineProbeRequest, cancelAfter: TimeInterval? = nil
    ) throws -> (IosBridgeResult, TimeInterval) {
        let given = expectation(description: what)
        let callback = Answered(given)
        let started = Date()
        let probe = SwiftLineProbe().startProbe(request: request, callback: callback)
        if let cancelAfter {
            Thread.sleep(forTimeInterval: cancelAfter)
            probe.cancel()
        }
        wait(for: [given], timeout: 30)
        let took = Date().timeIntervalSince(started)
        let result = try XCTUnwrap(callback.result)
        print("note \(what): through \(result.success), in \(Int(took * 1000)) ms: \(result.message ?? "no message")")
        return (result, took)
    }

    func testALineThatCarriesEverythingPasses() throws {
        let server = try SocksUpstream(.whole)
        defer { server.stop() }
        let port = SwiftLineProbe().freePort()
        XCTAssertGreaterThan(port, 0)
        let (result, took) = try answer("a line that works", request(try config(port: port, server: server.port), port: port))
        XCTAssertTrue(result.success)
        XCTAssertEqual(server.asked, ["www.gstatic.com", "speed.cloudflare.com"], "asked by name, through the line")
        XCTAssertLessThan(took, 5)
    }

    func testALineFrozenAfterItsFirstKilobytesDoesNotPass() throws {
        let server = try SocksUpstream(.frozen)
        defer { server.stop() }
        let port = SwiftLineProbe().freePort()
        let (result, took) = try answer(
            "a frozen line", request(try config(port: port, server: server.port), port: port, timeoutMillis: 2_000)
        )
        XCTAssertFalse(result.success)
        XCTAssertEqual(server.asked.count, 2, "the small answer passed, as it does on such a line")
        XCTAssertGreaterThanOrEqual(took, 1.9)
        XCTAssertLessThan(took, 5)
    }

    func testACancelledProbeEndsAtOnce() throws {
        let server = try SocksUpstream(.frozen)
        defer { server.stop() }
        let port = SwiftLineProbe().freePort()
        let (result, took) = try answer(
            "a cancelled probe", request(try config(port: port, server: server.port), port: port, timeoutMillis: 20_000),
            cancelAfter: 1
        )
        XCTAssertFalse(result.success)
        XCTAssertLessThan(took, 3)
    }

    func testAConfigTheCoreRefusesSaysWhy() throws {
        let port = SwiftLineProbe().freePort()
        let refused = try config(port: port, server: 9).replacingOccurrences(of: "\"socks\"", with: "\"no-such-protocol\"")
        let (result, _) = try answer("a refused config", request(refused, port: port))
        XCTAssertFalse(result.success)
        XCTAssertFalse((result.message ?? "").isEmpty)
    }

    /// Smart connect asks up to three lines at once, each by a core of its own.
    func testThreeProbesRunSideBySide() throws {
        let good = try SocksUpstream(.whole)
        defer { good.stop() }
        let bad = try SocksUpstream(.frozen)
        defer { bad.stop() }
        var waiting: [XCTestExpectation] = [], answers: [Answered] = []
        for server in [bad, good, bad] {
            let port = SwiftLineProbe().freePort()
            let given = expectation(description: "port \(port)")
            let callback = Answered(given)
            waiting.append(given)
            answers.append(callback)
            _ = SwiftLineProbe().startProbe(
                request: request(try config(port: port, server: server.port), port: port, timeoutMillis: 3_000),
                callback: callback
            )
        }
        wait(for: waiting, timeout: 30)
        XCTAssertEqual(answers.map { $0.result?.success }, [false, true, false])
    }
}

/// Keeps the answer; a second one would fail the test.
final class Answered: NSObject, IosBridgeCallback, @unchecked Sendable {
    private let lock = NSLock()
    private let given: XCTestExpectation
    private var kept: IosBridgeResult?

    init(_ given: XCTestExpectation) { self.given = given }

    var result: IosBridgeResult? {
        lock.lock()
        defer { lock.unlock() }
        return kept
    }

    func onResult(result: IosBridgeResult) {
        lock.lock()
        kept = result
        lock.unlock()
        given.fulfill()
    }
}
