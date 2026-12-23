import Foundation

/// Compiled with the production SpareLines.swift by scripts/p6-tests/ios-line-move.sh:
/// when the iPhone's tunnel asks its server whether it is there, and where the
/// session goes when it is not.
@main
enum LineMoveTests {
    static func check(_ condition: Bool, _ message: String, line: Int = #line) {
        if !condition {
            print("FAIL line \(line): \(message)")
            exit(1)
        }
    }

    static func main() {
        aSpareStandsInThePlaceOfTheActiveLine()
        aConfigOfAnotherStartIsLeftAlone()
        theLineLeftIsTheLastToBeTriedAgain()
        theAppIsToldWhereItsOwnServerWentTo()
        aServerThatCarriesIsNotAsked()
        aSilentServerIsAskedAfterOneBurst()
        anIdlePhoneAsksNothing()
        anUploadAsksOnceAMinuteAtMost()
        theFirstThatAnswersTakesTheSession()
        theNetworkComingBackLeavesTheSessionWhereItWas()
        nobodyAnsweringPutsTheSessionBack()
        aStopEndsTheLook()
        aLookEndsInTime()
        print("ok the iPhone's move to another server")
    }

    // MARK: The files

    static let own = SpareLines.Line(id: "de-1", head: "{", outbound: #"{"tag":"out","protocol":"vless","settings":{"address":"192.0.2.1"}}"#)
    static let named = SpareLines.Line(
        id: "de-2",
        head: #"{"meta":{"hostPin":{"server":"de.example.com","unresolved":"Cannot start DE"}},"#,
        outbound: #"{"tag":"out","protocol":"hysteria","settings":{"address":"198.51.100.54"}}"#
    )
    static let third = SpareLines.Line(id: "de-3", head: "{", outbound: #"{"tag":"out","protocol":"trojan"}"#)
    static let ask = SpareLines.Ask(user: "asks", pass: "the-line")
    static let lines = SpareLines(ask: ask, active: own, others: [named, third])

    static func core(_ line: SpareLines.Line) -> String {
        line.head + #""log":{"loglevel":"warning"},"outbounds":["# + line.outbound + #",{"tag":"direct","protocol":"freedom"}],"routing":{}}"#
    }

    static func aSpareStandsInThePlaceOfTheActiveLine() {
        for line in [named, third] {
            check(lines.config(core(own), for: line) == core(line), "\(line.id) for \(own.id)")
        }
        // And from a line with a name at its head to one without.
        check(lines.moved(to: 0).config(core(named), for: third) == core(third), "the head goes with its line")
        for line in [own, named, third] {
            check((try? JSONSerialization.jsonObject(with: Data(core(line).utf8))) != nil, "\(line.id) is JSON")
        }
    }

    static func aConfigOfAnotherStartIsLeftAlone() {
        check(lines.config(core(third), for: named) == nil, "another line's core.json")
        check(lines.config(core(own) + own.outbound, for: named) == nil, "the outbound twice")
        check(lines.config("", for: named) == nil, "nothing")
        check(lines.moved(to: 0).config(core(own), for: third) == nil, "the core.json of before the move")
    }

    static func theLineLeftIsTheLastToBeTriedAgain() {
        check(lines.moved(to: 0) == SpareLines(ask: ask, active: named, others: [third, own]), "to the first")
        check(lines.moved(to: 1) == SpareLines(ask: ask, active: third, others: [named, own]), "to the second")
        let kept = try? JSONDecoder().decode(SpareLines.self, from: JSONEncoder().encode(lines))
        check(kept == lines, "written and read again")
    }

    static func theAppIsToldWhereItsOwnServerWentTo() {
        let first = SessionMove(from: "de-1", to: "de-2"), second = SessionMove(from: "de-2", to: "de-3")
        check(first.after(nil) == first, "one move")
        check(second.after(first) == SessionMove(from: "de-1", to: "de-3"), "two moves the app slept through")
        check(second.after(SessionMove(from: "x", to: "y")) == second, "a move of another session")
    }

    // MARK: The watch

    /// Feeds one interval's traffic after another and says at which the server is to be asked.
    /// It does not answer, for twelve seconds, unless `onAsk` has it otherwise.
    static func asked(
        _ intervals: [(packets: Int, out: Int, back: Int)],
        _ onAsk: (inout SilenceWatch, inout TimeInterval) -> Void = { watch, at in at += 12; watch.doubt() }
    ) -> [Int] {
        var watch = SilenceWatch(), counters = SilenceWatch.Counters(), at: TimeInterval = 1000
        check(!watch.read(counters, at: at), "the first reading says nothing")
        var hits: [Int] = []
        for (index, one) in intervals.enumerated() {
            at += SilenceWatch.interval
            counters.txPackets += one.packets
            counters.txBytes += one.out
            counters.rxBytes += one.back
            if watch.read(counters, at: at) {
                hits.append(index)
                onAsk(&watch, &at)
            }
        }
        return hits
    }

    static func aServerThatCarriesIsNotAsked() {
        check(asked(Array(repeating: (200, 20_000, 900_000), count: 30)).isEmpty, "a download")
        check(asked(Array(repeating: (20, 5_000, 9_000), count: 30)).isEmpty, "a chat")
    }

    static func aSilentServerIsAskedAfterOneBurst() {
        // A page opened on a dead server: six connections, taken by hev itself,
        // and an app that then waits without a word.
        check(asked([(200, 20_000, 900_000), (24, 4_200, 900), (0, 0, 0)]) == [2], "asked ten seconds after the burst")
        // And goes on being asked until somebody answers.
        check(asked([(24, 4_200, 900), (3, 300, 60), (3, 300, 60)]) == [1, 2], "asked again")
        check(asked([(24, 4_200, 900), (0, 0, 0), (0, 0, 0)]) == [1, 2], "asked again of a page that only waits")
        check(asked([(1, 90, 70), (1, 90, 70), (24, 4_200, 900), (0, 0, 0)]) == [2, 3], "a burst late in a stretch")
        check(asked([(24, 4_200, 900), (30, 4_000, 60_000), (0, 0, 0)]).isEmpty, "content came back")
        check(asked([(24, 4_200, 900), (3, 300, 60), (30, 4_000, 60_000), (0, 0, 0), (0, 0, 0)]) == [1], "content after the first question")
    }

    static func anIdlePhoneAsksNothing() {
        check(asked(Array(repeating: (0, 0, 0), count: 60)).isEmpty, "nothing sent")
        check(asked(Array(repeating: (1, 90, 70), count: 60)).isEmpty, "keepalives")
    }

    static func anUploadAsksOnceAMinuteAtMost() {
        let hits = asked(Array(repeating: (900, 1_200_000, 40_000), count: 30)) { watch, at in
            watch.rest(SilenceWatch.restAfterAnswer, at: at)
        }
        check(hits.count >= 2 && zip(hits, hits.dropFirst()).allSatisfy { $1 - $0 >= 6 }, "asked at \(hits)")
    }

    // MARK: The look

    /// Runs a look over servers of which `alive` answer, with the session's own as nil.
    static func look(
        _ others: Int, alive: (Int?, TimeInterval) -> Bool, starts: (Int?) -> Bool = { _ in true }, endedAt: TimeInterval = .infinity
    ) -> (LineMove.Found, on: Int?, took: TimeInterval, tried: [Int?]) {
        var clock: TimeInterval = 0, on: Int?, tried: [Int?] = []
        let found = LineMove.look(
            others: others,
            now: { clock },
            ended: { clock >= endedAt },
            use: { line in
                tried.append(line)
                guard starts(line) else { return false }
                on = line
                return true
            },
            answers: {
                let yes = alive(on, clock)
                clock += yes ? 1 : 8
                return yes
            }
        )
        return (found, on, clock, tried)
    }

    static func theFirstThatAnswersTakesTheSession() {
        let (found, on, _, tried) = look(4, alive: { line, _ in line == 2 || line == 3 })
        check(found == .other(2) && on == 2, "\(found), on \(String(describing: on))")
        check(tried == [0, 1, 2, nil, 2], "the session's own is asked once more before it is left: \(tried)")
        let refused = look(2, alive: { line, _ in line != nil }, starts: { $0 != 0 })
        check(refused.0 == .other(1), "one the core does not take is passed over")
    }

    static func theNetworkComingBackLeavesTheSessionWhereItWas() {
        let (found, on, _, _) = look(4, alive: { _, at in at >= 16 })
        check(found == .own && on == nil, "\(found), on \(String(describing: on))")
    }

    static func nobodyAnsweringPutsTheSessionBack() {
        let (found, on, _, tried) = look(3, alive: { _, _ in false })
        check(found == .nobody && on == nil && tried.last == .some(nil), "\(found), \(tried)")
        check(look(0, alive: { _, _ in true }).0 == .nobody, "nobody to try")
    }

    static func aStopEndsTheLook() {
        let (found, _, _, tried) = look(5, alive: { _, _ in false }, endedAt: 10)
        check(found == .ended && tried == [0, 1], "\(found), \(tried)")
    }

    static func aLookEndsInTime() {
        let (found, _, took, _) = look(50, alive: { _, _ in false })
        check(found == .nobody && took < 100, "\(found) after \(took) s")
    }
}
