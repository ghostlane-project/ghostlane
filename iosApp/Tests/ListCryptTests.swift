import Foundation

/// Compiled with the production ListCrypt and RoomList by
/// scripts/test-ios-room-list.sh wherever the toolchain has CommonCrypto (a
/// Mac, as on both CI jobs that run the script). Held to the crypt1 vectors
/// the app's Kotlin codec and the CLI's port are held to,
/// sharedUI/src/commonTest/resources/vectors/crypt1.json, read under the
/// repository root the script passes.
///
/// ai-generated: the whole file.
@main
enum ListCryptTests {
    static func check(_ condition: Bool, _ message: String, line: Int = #line) {
        if !condition {
            print("FAIL line \(line): \(message)")
            exit(1)
        }
    }

    static func main() {
        guard CommandLine.arguments.count > 1 else {
            print("usage: list-crypt-tests <repository root>")
            exit(2)
        }
        let file = URL(fileURLWithPath: CommandLine.arguments[1])
            .appendingPathComponent("sharedUI/src/commonTest/resources/vectors/crypt1.json")
        guard let data = try? Data(contentsOf: file),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let cases = json["cases"] as? [[String: Any]]
        else {
            print("FAIL: no vectors at \(file.path)")
            exit(1)
        }
        check(cases.count == 14, "the number of crypt1 vectors: \(cases.count)")

        var byName: [String: [String: Any]] = [:]
        for vector in cases {
            guard let name = vector["name"] as? String,
                  let master = vector["master"] as? String,
                  let blob = vector["blob"] as? String,
                  let accept = vector["accept"] as? Bool
            else {
                check(false, "a vector without its fields: \(vector)")
                return
            }
            byName[name] = vector
            guard let crypt = ListCrypt(master: master) else {
                check(false, "\(name): the master is a key")
                return
            }
            let opened = crypt.open(blob)
            if accept {
                check(opened == vector["plain"] as? String, "\(name): opens to its plaintext")
            } else {
                check(opened == nil, "\(name): refused")
            }
        }

        // The keys the app may hand over, and the ones it may not.
        check(ListCrypt(master: "") == nil, "no key")
        check(ListCrypt(master: "too-short") == nil, "not 32 bytes")
        check(ListCrypt(master: String(repeating: "A", count: 43) + "=") != nil, "32 bytes, padded")
        check(ListCrypt(master: String(repeating: "A", count: 43)) != nil, "32 bytes, unpadded")
        check(ListCrypt(master: String(repeating: "A", count: 44)) == nil, "33 bytes")
        check(ListCrypt.equalInConstantTime([1, 2, 3], [1, 2, 3]), "equal tags")
        check(!ListCrypt.equalInConstantTime([1, 2, 3], [1, 2, 4]), "unequal tags")
        check(!ListCrypt.equalInConstantTime([1, 2, 3], [1, 2]), "tags of two lengths")

        // The room refresh with it: the vectors' two-line list, one room `r`
        // under the key `k`, of the carriers `a` and `b`.
        guard let twoLines = byName["two-lines"],
              let master = twoLines["master"] as? String,
              let blob = twoLines["blob"] as? String,
              let plain = twoLines["plain"] as? String,
              let otherMaster = byName["wrong-key"]?["master"] as? String,
              let crypt = ListCrypt(master: master),
              let other = ListCrypt(master: otherMaster)
        else {
            check(false, "the two-lines and wrong-key vectors")
            return
        }
        check(RoomList.read(blob, open: crypt.open) == .text(plain), "the list's own text")
        check(RoomList.parse(blob, keyHex: "k", carrier: "a", open: crypt.open) == RoomList.Parsed(primary: "r", extras: []),
              "the rooms of an encrypted list")
        let wrapped = stride(from: 0, to: blob.count, by: 40).map { start -> String in
            let from = blob.index(blob.startIndex, offsetBy: start)
            let to = blob.index(from, offsetBy: min(40, blob.count - start))
            return String(blob[from..<to])
        }.joined(separator: "\n")
        check(RoomList.parse(wrapped, keyHex: "k", carrier: "b", open: crypt.open)?.primary == "r", "wrapped over lines")
        check(RoomList.read(blob) == .unreadable, "no key: no list")
        check(RoomList.read(blob, open: other.open) == .unreadable, "another key: no list")
        check(RoomList.read(plain, open: crypt.open) == .unreadable, "a plain answer for an encrypted list: no list")
        let encoded = Data(plain.utf8).base64EncodedString()
        check(RoomList.read(encoded, open: crypt.open) == .unreadable, "a base64 answer for an encrypted list: no list")

        print("ok")
    }
}
