import Foundation

// When a tunnel that iOS gives no network begins anew, and how often
// (scripts/test-ios-start-watch.sh).
@main
struct StartWatchTests {
    static func main() {
        var failed = 0
        func expect(_ what: String, _ holds: Bool) {
            print("\(holds ? "ok  " : "FAIL") \(what)")
            if !holds { failed += 1 }
        }

        let watch = StartWatch(began: 100)
        expect("a start is given its time", watch.finding(hasNetwork: false, hasRoute: true, at: 105) == .wait)
        expect("then it is held", watch.finding(hasNetwork: false, hasRoute: true, at: 106) == .held)
        expect("one with its network is done", watch.finding(hasNetwork: true, hasRoute: true, at: 101) == .done)
        expect("and stays so", watch.finding(hasNetwork: true, hasRoute: true, at: 110) == .done)
        expect("a phone with no way out is waited for", watch.finding(hasNetwork: false, hasRoute: false, at: 130) == .wait)
        expect("and begins anew once it has one", watch.finding(hasNetwork: false, hasRoute: true, at: 140) == .held)
        expect("a minute later it is no matter of the start", watch.finding(hasNetwork: false, hasRoute: true, at: 160) == .done)
        var asked = 0
        func route() -> Bool { asked += 1; return true }
        _ = watch.finding(hasNetwork: true, hasRoute: route(), at: 110)
        _ = watch.finding(hasNetwork: false, hasRoute: route(), at: 101)
        expect("the interfaces are asked only when it counts", asked == 0)

        let container = FileManager.default.temporaryDirectory.appendingPathComponent("start-watch-\(UUID().uuidString)")
        try! FileManager.default.createDirectory(at: container, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: container) }
        func may(_ now: TimeInterval) -> Bool { StartWatch.mayStartAnew(in: container, at: now) }
        expect("the first new start", may(1_000))
        expect("the second", may(1_010))
        expect("no third", !may(1_020))
        expect("nor ten minutes after the first, by a second", !may(1_599))
        expect("ten minutes after the first", may(1_600))
        expect("a clock that was set back does not lock it for good", may(500))
        try! Data("nonsense".utf8).write(to: container.appendingPathComponent(StartWatch.file))
        expect("a file that cannot be read is none", may(2_000))
        expect("where nothing can be kept there is no new start", !StartWatch.mayStartAnew(in: container.appendingPathComponent("gone"), at: 3_000))

        expect("nothing is known before the system says it", PhoneNetwork.isUsable == nil)
        PhoneNetwork.note(false)
        expect("no network", PhoneNetwork.isUsable == false)
        PhoneNetwork.note(nil)
        expect("a new run knows nothing again", PhoneNetwork.isUsable == nil)

        if failed > 0 { exit(1) }
        print("a tunnel without its network begins anew, and not for ever")
    }
}
