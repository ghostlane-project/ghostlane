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

        if failed > 0 { exit(1) }
        print("the groups messages are read and bounded")
    }
}
