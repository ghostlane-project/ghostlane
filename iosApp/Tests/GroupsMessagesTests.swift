import Foundation

// The messages of a session with groups as the extension reads them, and the
// bound on the connections it sends back (scripts/test-ios-groups-messages.sh).
@main
struct GroupsMessagesTests {
    static func main() {
        var failed = 0
        func expect(_ what: String, _ holds: Bool) {
            print("\(holds ? "ok  " : "FAIL") \(what)")
            if !holds { failed += 1 }
        }
        func read(_ text: String) -> GroupsAsk? {
            let object = try! JSONSerialization.jsonObject(with: Data(text.utf8)) as! [String: Any]
            return GroupsAsk.read(object)
        }

        expect("selection", read(#"{"type":"groups","ask":"selection"}"#) == .selection)
        expect("connections", read(#"{"type":"groups","ask":"connections"}"#) == .connections)
        expect("a choice", read(#"{"type":"groups","ask":"select","group":"g0","member":"s1"}"#) == .select(group: "g0", member: "s1"))
        expect("a choice taken back", read(#"{"type":"groups","ask":"select","group":"g0"}"#) == .select(group: "g0", member: nil))
        expect("a check", read(#"{"type":"groups","ask":"check","group":"g0"}"#) == .check(group: "g0"))
        expect("a close", read(#"{"type":"groups","ask":"close","connection":12345678901}"#) == .close(connection: 12_345_678_901))
        expect("new rules", read(#"{"type":"groups","ask":"rules","as":"ab12"}"#) == .rules(session: "ab12"))
        expect("new rules of no session", read(#"{"type":"groups","ask":"rules"}"#) == nil)
        expect("another message's type", read(#"{"type":"reload"}"#) == nil)
        expect("an order this build does not know", read(#"{"type":"groups","ask":"later"}"#) == nil)
        expect("a check of nothing", read(#"{"type":"groups","ask":"check"}"#) == nil)
        expect("a choice in no group", read(#"{"type":"groups","ask":"select","group":""}"#) == nil)
        expect("a close of nothing", read(#"{"type":"groups","ask":"close","connection":"7"}"#) == nil)

        func rows(_ text: String, _ name: String) -> [Int] {
            let root = try! JSONSerialization.jsonObject(with: Data(text.utf8)) as! [String: Any]
            return (root[name] as! [[String: Any]]).map { ($0["id"] as! NSNumber).intValue }
        }
        func document(open: Int, ended: Int) -> String {
            let o = (0..<open).map { "{\"id\":\($0),\"startedUnixMs\":\($0)}" }.joined(separator: ",")
            let e = (0..<ended).map { "{\"id\":\(1000 + $0),\"startedUnixMs\":0,\"endedUnixMs\":\($0)}" }.joined(separator: ",")
            return "{\"schemaVersion\":1,\"connections\":[\(o)],\"ended\":[\(e)]}"
        }
        let short = document(open: 3, ended: 2)
        expect("a short document goes as it is", GroupsAsk.bounded(short, most: 5) == short)
        let mixed = GroupsAsk.bounded(document(open: 3, ended: 4), most: 5)!
        expect("the open ones stay", rows(mixed, "connections") == [2, 1, 0])
        expect("and the newest of the ended", rows(mixed, "ended") == [1003, 1002])
        expect("the schema stays", mixed.contains("\"schemaVersion\":1"))
        let many = GroupsAsk.bounded(document(open: 500, ended: 10))!
        expect("at most 300, the newest", rows(many, "connections").count == 300 && rows(many, "connections").first == 499)
        expect("no room for an ended one", rows(many, "ended").isEmpty)
        expect("not a document", GroupsAsk.bounded("nonsense") == nil)

        expect("a message for this session", !GroupsAsk.isForAnother(["session": "a"], running: "a"))
        expect("one for another", GroupsAsk.isForAnother(["session": "b"], running: "a"))
        expect("an older app says none", !GroupsAsk.isForAnother([:], running: "a"))
        expect("the answer to another", GroupsAsk.another(running: "a") == #"{"session":"a"}"#)
        expect("a document says its session", GroupsAsk.stamped(#"{"schemaVersion":1}"#, session: "a") == #"{"session":"a","schemaVersion":1}"#)
        expect("and none where none is known", GroupsAsk.stamped(#"{"schemaVersion":1}"#, session: nil) == #"{"schemaVersion":1}"#)
        expect("and that the phone has no network", GroupsAsk.stamped(#"{"schemaVersion":1}"#, session: "a", hasNetwork: false)
            == #"{"session":"a","network":false,"schemaVersion":1}"#)
        expect("an empty one says nothing", GroupsAsk.stamped("{}", session: "a", hasNetwork: false) == "{}")

        let container = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try! FileManager.default.createDirectory(at: container, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: container) }
        expect("no file, no choices", GroupsChoices.read(in: container).isEmpty)
        try! Data(#"{"g1":"s0"}"#.utf8).write(to: container.appendingPathComponent("choices.json"))
        expect("what the app wrote is read", GroupsChoices.read(in: container) == ["g1": "s0"])
        try! GroupsChoices.keep(group: "g0", member: "s2", in: container)
        try! GroupsChoices.keep(group: "g1", member: "s3", in: container)
        expect("a choice is kept beside the others", GroupsChoices.read(in: container) == ["g0": "s2", "g1": "s3"])
        try! GroupsChoices.keep(group: "g1", member: nil, in: container)
        expect("a choice taken back is gone", GroupsChoices.read(in: container) == ["g0": "s2"])
        try! Data("nonsense".utf8).write(to: container.appendingPathComponent("choices.json"))
        expect("a file that cannot be read is none", GroupsChoices.read(in: container).isEmpty)

        func put(_ text: String, _ name: String) {
            try! Data(text.utf8).write(to: container.appendingPathComponent(name))
        }
        func text(_ name: String) -> String? {
            try? String(contentsOf: container.appendingPathComponent(name), encoding: .utf8)
        }
        expect("no rules handed over", GroupsNext.rules(in: container) == nil)
        put("old", "core.json")
        put("new", "core-next.json")
        put("rules", "rules-next.json")
        expect("the rules handed over are read", GroupsNext.rules(in: container) == "rules")
        try! GroupsNext.takeIntoUse(in: container)
        expect("their config is the one of the next start", text("core.json") == "new")
        expect("and nothing is left to take again", text("core-next.json") == nil && text("rules-next.json") == nil)
        put("other", "core-next.json")
        put("rules", "rules-next.json")
        GroupsNext.discard(in: container)
        expect("a change that was refused leaves no trace",
               text("core.json") == "new" && text("core-next.json") == nil && text("rules-next.json") == nil)

        if failed > 0 { exit(1) }
        print("the groups messages are read and bounded")
    }
}
