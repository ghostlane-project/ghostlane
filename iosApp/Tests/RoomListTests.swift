import Foundation

/// Compiled with the production RoomList and RoomMemoryRecord by
/// scripts/test-ios-room-list.sh. No Cores framework, signing identity or device
/// is needed; a swift.org toolchain on Linux runs it as well as Xcode does.
///
/// ai-generated: the whole file.
@main
enum RoomListTests {
    static func check(_ condition: Bool, _ message: String, line: Int = #line) {
        if !condition {
            print("FAIL line \(line): \(message)")
            exit(1)
        }
    }

    static let key = String(repeating: "a", count: 64)
    static let otherKey = String(repeating: "b", count: 64)

    static func main() {
        // The header under our line, comma or space separated; the primary is
        // never repeated even when the server lists it again.
        let body = """
        #name: Israel
        olcrtc://telemost?vp8channel@11115586048655#\(key)$Israel
        ##name: IL-1
        ##rooms: 81055221156696, 52664279650262 11115586048655
        olcrtc://telemost?vp8channel@99990000000000#\(otherKey)$Other
        ##rooms: 12345
        """
        let parsed = RoomList.parse(body, keyHex: key, carrier: "telemost")
        check(parsed?.primary == "11115586048655", "primary is the matching line's room")
        check(parsed?.extras == ["81055221156696", "52664279650262"], "extras from the header, primary dropped: \(String(describing: parsed?.extras))")
        check(parsed?.all == ["11115586048655", "81055221156696", "52664279650262"], "all: primary first")

        // Another location's header is not ours.
        check(RoomList.parse(body, keyHex: otherKey, carrier: "telemost")?.extras == ["12345"], "the other line has its own header")
        check(RoomList.parse(body, keyHex: String(repeating: "c", count: 64), carrier: "telemost") == nil, "a key nobody carries")

        // Several lines with one key are one group: the first is the primary.
        let lines = "olcrtc://telemost?vp8channel@R1#\(key)\nolcrtc://telemost?vp8channel@R2#\(key)%client$Name\n##rooms: R3"
        check(RoomList.parse(lines, keyHex: key, carrier: "telemost") == RoomList.Parsed(primary: "R1", extras: ["R2", "R3"]), "same-key lines join the group")

        // One origin, three carriers, one key: the platform's shape. Each
        // location is its own carrier's lines and headers, nothing else - a
        // Telemost engine given a WB room id as a failover only loses time.
        let origin = """
        olcrtc://telemost?vp8channel@https://telemost.yandex.ru/j/99#\(key)$NL · olcRTC
        ##rooms: https://telemost.yandex.ru/j/98
        olcrtc://wbstream?vp8channel@wbcod#\(key)$NL · olcRTC · WB
        ##rooms: wbnext
        olcrtc://salutejazz?datachannel@sjcode:sjpass1#\(key)$NL · olcRTC · SJ
        olcrtc://telemost?vp8channel@https://telemost.yandex.ru/j/97#\(key)$NL · olcRTC
        """
        check(RoomList.parse(origin, keyHex: key, carrier: "telemost") == RoomList.Parsed(
            primary: "https://telemost.yandex.ru/j/99",
            extras: ["https://telemost.yandex.ru/j/98", "https://telemost.yandex.ru/j/97"]
        ), "Telemost sees its own lines and header only: \(String(describing: RoomList.parse(origin, keyHex: key, carrier: "telemost")))")
        check(RoomList.parse(origin, keyHex: key, carrier: "wbstream") == RoomList.Parsed(primary: "wbcod", extras: ["wbnext"]),
              "WB Stream: its own room first, its own header, no Telemost or SaluteJazz room")
        check(RoomList.parse(origin, keyHex: key, carrier: "salutejazz") == RoomList.Parsed(primary: "sjcode:sjpass1", extras: []),
              "SaluteJazz: its one room, and no WB header leaking in")
        check(RoomList.parse(origin, keyHex: key, carrier: "jitsi") == nil, "a carrier the origin does not offer")

        // The carrier is compared as the engine names it: the app hands over
        // `telemost`, a third-party line may say `yandex` or `JAZZ`.
        check(RoomList.parse("olcrtc://Yandex?vp8channel@R1#\(key)", keyHex: key, carrier: " TELEMOST ")?.primary == "R1", "carrier aliases and case")
        check(RoomList.parse("olcrtc://jazz?datachannel@S1#\(key)", keyHex: key, carrier: "salutejazz")?.primary == "S1", "jazz is SaluteJazz")
        check(RoomList.parse("olcrtc://VK?vp8channel@https://vk.ru/call/join/V1#\(key)", keyHex: key, carrier: "vkcalls")?.primary == "https://vk.ru/call/join/V1",
              "vk is VK Calls, and its room is the whole join link")
        check(RoomList.parse("olcrtc://vkcalls?vp8channel@https://vk.ru/call/join/V1#\(key)", keyHex: key, carrier: "wbstream") == nil,
              "a VK Calls line is not WB Stream's")
        check(RoomList.parse("olcrtc://MTS?vp8channel@https://my.mts-link.ru/j/1/2#\(key)", keyHex: key, carrier: "mtslink")?.primary == "https://my.mts-link.ru/j/1/2",
              "mts is MTS Link, and its room is the whole join link")
        check(RoomList.parse("olcrtc://mtslink?vp8channel@https://my.mts-link.ru/j/1/2#\(key)", keyHex: key, carrier: "wbstream") == nil,
              "an MTS Link line is not WB Stream's")
        check(RoomList.normalizedCarrier("DION") == "dion", "DION is its own carrier")
        check(RoomList.parse("olcrtc://DION?vp8channel@abc-def-ghi#\(key)", keyHex: key, carrier: "dion")?.primary == "abc-def-ghi",
              "a DION line carries the bare slug as its room")
        check(RoomList.parse("olcrtc://dion?vp8channel@https://dion.vc/event/abc-def-ghi#\(key)", keyHex: key, carrier: "dion")?.primary == "https://dion.vc/event/abc-def-ghi",
              "a DION line may carry the whole link, unchanged")
        check(RoomList.parse("olcrtc://dion?vp8channel@abc-def-ghi#\(key)", keyHex: key, carrier: "salutejazz") == nil,
              "a DION line is not SaluteJazz's")
        check(RoomList.normalizedCarrier("MyTeam") == "vkteams", "myteam is VK Teams")
        check(RoomList.parse("olcrtc://vkteams?vp8channel@https://calls.myteam.mail.ru/join/abcdefghijkl#\(key)", keyHex: key, carrier: "vkteams")?.primary == "https://calls.myteam.mail.ru/join/abcdefghijkl",
              "a VK Teams line carries the call's link as its room")
        check(RoomList.parse("olcrtc://vkteams?vp8channel@https://calls.myteam.mail.ru/join/abcdefghijkl#\(key)", keyHex: key, carrier: "vkcalls") == nil,
              "a VK Teams line is not VK Calls'")
        check(RoomList.normalizedCarrier("KTALK") == "ktalk", "Kontur Talk is its own carrier")
        check(RoomList.parse("olcrtc://ktalk?datachannel@acme.ktalk.ru/abcdefghijkl#\(key)", keyHex: key, carrier: "ktalk")?.primary == "acme.ktalk.ru/abcdefghijkl",
              "a Kontur Talk line carries the room's link as its room")
        check(RoomList.parse("olcrtc://ktalk?datachannel@acme.ktalk.ru/abcdefghijkl#\(key)", keyHex: key, carrier: "jitsi") == nil,
              "a Kontur Talk line is not Jitsi's")
        check(RoomList.normalizedCarrier("Bitrix24") == "bitrix24", "Bitrix24 is its own carrier")
        check(RoomList.parse("olcrtc://bitrix24?datachannel@acme.bitrix24.ru/abcd1234#\(key)", keyHex: key, carrier: "bitrix24")?.primary == "acme.bitrix24.ru/abcd1234",
              "a Bitrix24 line carries the portal and the alias as its room")
        check(RoomList.parse("olcrtc://bitrix24?datachannel@acme.bitrix24.ru/abcd1234#\(key)", keyHex: key, carrier: "ktalk") == nil,
              "a Bitrix24 line is not Kontur Talk's")

        // A carrier this file does not know joins no known carrier's group,
        // where Kotlin's picker would have called it WB Stream.
        let unknown = "olcrtc://wbstream?vp8channel@W1#\(key)\nolcrtc://newcarrier?datachannel@N1#\(key)\n##rooms: N2\nolcrtc://wbstream?vp8channel@W2#\(key)"
        check(RoomList.parse(unknown, keyHex: key, carrier: "wbstream") == RoomList.Parsed(primary: "W1", extras: ["W2"]), "an unknown carrier's line and header are left out")
        check(RoomList.parse("olcrtc://newcarrier?datachannel@N1#\(key)", keyHex: key, carrier: "wbstream") == nil, "an unknown carrier is not WB Stream here")
        check(RoomList.fields(of: "olcrtc://?vp8channel@R1#\(key)") == nil, "no carrier, no location (as in Kotlin)")

        // The key is compared without case, and stops at % or $.
        check(RoomList.fields(of: "olcrtc://jitsi?datachannel@https://meet.example/room#ABC%dev$n")?.key == "ABC", "key ends at %")
        check(RoomList.fields(of: "olcrtc://jitsi?datachannel@https://meet.example/room#ABC%dev$n")?.room == "https://meet.example/room", "a room may be a URL")
        check(RoomList.fields(of: "olcrtc://jitsi-meet?datachannel@https://meet.example/room#ABC")?.carrier == "jitsi", "the carrier, normalized")
        check(RoomList.fields(of: "olcrtc://nothing-here") == nil, "not a location line")
        check(RoomList.parse(body, keyHex: key.uppercased(), carrier: "telemost")?.primary == "11115586048655", "key case does not matter")

        // A base64 body is unwrapped; plain text is left alone.
        let encoded = Data(body.utf8).base64EncodedString()
        check(RoomList.parse(encoded, keyHex: key, carrier: "telemost")?.extras == ["81055221156696", "52664279650262"], "base64 body")
        let unpadded = String(encoded.reversed().drop { $0 == "=" }.reversed())
        check(RoomList.parse(unpadded, keyHex: key, carrier: "telemost")?.primary == "11115586048655", "unpadded base64 body")
        check(RoomList.decodeBody("not a subscription at all") == "not a subscription at all", "prose passes through")

        encrypted(body: body, encoded: encoded)
        serverKeys()

        check(RoomList.splitRooms(" a,b  c\t,d ") == ["a", "b", "c", "d"], "split on comma and whitespace")

        // The carrier check the app's pushed list goes through.
        check(RoomList.sameCarrier("wbstream", "WB-Stream"), "an alias is the same carrier")
        check(!RoomList.sameCarrier("wbstream", "telemost"), "a sibling carrier is not")
        check(!RoomList.sameCarrier("", ""), "no carrier matches nothing, itself included")

        memory()
        print("ok")
    }

    /// The server key of a line, per room.
    static func serverKeys() {
        let a = String(repeating: "a", count: 64)
        let b = String(repeating: "b", count: 64)
        let line = "olcrtc://jitsi?datachannel@R1#\(key)%server-key=\(a)$name"
        check(RoomList.serverKey(of: line) == a, "from the % part")
        check(RoomList.fields(of: line)?.key == key, "the room key stops before it")
        check(RoomList.serverKey(of: "olcrtc://jitsi?datachannel@R1#\(key)$x%server-key=\(a)") == "", "not from the name")
        let list = "\(line)\n##rooms: R2\nolcrtc://jitsi?datachannel@R3#\(key)%server-key=\(b)\nolcrtc://jitsi?datachannel@R4#\(key)"
        let parsed = RoomList.parse(list, keyHex: key, carrier: "jitsi")
        check(parsed?.serverKeys == ["R1": a, "R2": a, "R3": b], "each line's key, and its ##rooms")
        check(parsed?.all == ["R1", "R2", "R3", "R4"], "the rooms as before")
    }

    /// Where the list key's opener stands in the reading of an answer, with a
    /// stand-in for it: ListCrypt itself is CommonCrypto's, and is tested
    /// against the shared crypt1 vectors where CommonCrypto is
    /// (ListCryptTests.swift, from the same script).
    static func encrypted(body: String, encoded: String) {
        let sealed = "SEALEDsealedSEALEDsealed"
        var asked: [String] = []
        let opener: (String) -> String? = { blob in
            asked.append(blob)
            return blob == sealed ? body : nil
        }
        let refuses: (String) -> String? = { _ in nil }

        // An answer it opens is read as the list it holds.
        check(RoomList.read(sealed, open: opener) == .text(body), "an encrypted list is opened")
        check(RoomList.read("SEALEDsealed\nSEALEDsealed", open: opener) == .text(body), "wrapped over lines, opened as one blob")
        check(RoomList.parse(sealed, keyHex: key, carrier: "telemost", open: opener)?.extras == ["81055221156696", "52664279650262"],
              "the rooms of an encrypted list")

        // Without the key, or under another one, it is no list: never its
        // base64 read as lines, nor the answer itself.
        check(RoomList.read(sealed) == .unreadable, "no key: no list")
        check(RoomList.read(sealed, open: refuses) == .unreadable, "another key: no list")
        check(RoomList.parse(sealed, keyHex: key, carrier: "telemost") == nil, "no key: no rooms")

        // A list asked for encrypted that answers in the clear is no list, as it
        // stands or in base64: anyone on the way could have written it.
        check(RoomList.read(body, open: refuses) == .unreadable, "a plain answer with a key in hand")
        check(RoomList.read(encoded, open: refuses) == .unreadable, "a base64 answer with a key in hand")
        check(RoomList.parse(encoded, keyHex: key, carrier: "telemost", open: refuses) == nil, "and no rooms of it")
        check(RoomList.read(body) == .text(body), "without a key a plain list is read as ever")
        check(!asked.isEmpty, "the opener was asked")
        check(RoomList.read("not a subscription at all", open: refuses) == .unreadable, "prose is no list")
    }

    /// RoomMemory's record: which start may begin with it.
    static func memory() {
        let digest = String(repeating: "d", count: 64)
        let otherDigest = String(repeating: "e", count: 64)
        let now: TimeInterval = 1_790_000_000
        let saved = RoomMemoryRecord(key: digest, carrier: "telemost", primary: "T1", extras: ["T2"], at: now - 60)
        let rooms = RoomList.Parsed(primary: "T1", extras: ["T2"])

        check(saved.rooms(carrier: "telemost", keyDigest: digest, startHasRoomsGroup: false, now: now) == rooms, "same carrier and key")
        check(saved.rooms(carrier: " Yandex ", keyDigest: digest, startHasRoomsGroup: false, now: now) == rooms, "an alias of the carrier")
        let handWritten = RoomMemoryRecord(key: digest, carrier: "TELEMOST", primary: "T1", extras: ["T2"], at: now - 60)
        check(handWritten.rooms(carrier: "telemost", keyDigest: digest, startHasRoomsGroup: false, now: now) == rooms, "the stored carrier's case")
        // The bug this record's carrier is for: one origin's WB Stream start
        // must not begin with the rooms its Telemost start learned.
        check(saved.rooms(carrier: "wbstream", keyDigest: digest, startHasRoomsGroup: false, now: now) == nil, "a sibling carrier, same key")
        check(saved.rooms(carrier: "wbstream", keyDigest: digest, startHasRoomsGroup: true, now: now) == nil, "a sibling carrier, with a ##rooms group too")
        check(saved.rooms(carrier: "telemost", keyDigest: otherDigest, startHasRoomsGroup: false, now: now) == nil, "another key")
        check(saved.rooms(carrier: "telemost", keyDigest: digest, startHasRoomsGroup: false, now: now - 60 + RoomMemoryRecord.maxAge) == nil, "expired")

        // What the save writes is what the load reads.
        let encoded = try? JSONEncoder().encode(saved)
        check(encoded.flatMap { try? JSONDecoder().decode(RoomMemoryRecord.self, from: $0) } == saved, "a record survives the file")

        // A record from the key-only build: the same fields, no carrier. It
        // still decodes, and is the start's own only where the app's list has
        // a ##rooms group - a rotating server, one carrier per key. The
        // platform writes no ## headers and three carriers on one key.
        let legacy = #"{"key":"\#(digest)","primary":"T1","extras":["wbroom1"],"at":\#(now - 60)}"#
        let old = try? JSONDecoder().decode(RoomMemoryRecord.self, from: Data(legacy.utf8))
        check(old != nil && old?.carrier == nil, "a record without a carrier decodes")
        check(old?.rooms(carrier: "telemost", keyDigest: digest, startHasRoomsGroup: true, now: now)
            == RoomList.Parsed(primary: "T1", extras: ["wbroom1"]), "old record, start with a ##rooms group: joined")
        check(old?.rooms(carrier: "telemost", keyDigest: digest, startHasRoomsGroup: false, now: now) == nil,
              "old record, start without one: left alone")
        check(old?.rooms(carrier: "telemost", keyDigest: otherDigest, startHasRoomsGroup: true, now: now) == nil, "old record, another key")

        roomHandover()
    }

    /// When a room is opened again on another network (ghostlane#59).
    static func roomHandover() {
        let wait = RoomHandover.settleTime

        // From Wi-Fi to cellular through a gap: once the new one has stayed, and once.
        var room = RoomHandover()
        check(!room.isDue(now: 0), "nothing is known yet")
        room.path("en0", now: 0)
        check(!room.isDue(now: 100), "the network the room was opened on")
        room.path(nil, now: 100)
        check(!room.isDue(now: 200), "no network to open it on")
        room.path("pdp_ip0", now: 200)
        check(!room.isDue(now: 200 + wait / 2), "it has not stayed yet")
        room.path("pdp_ip0", now: 200 + wait / 2)
        check(room.isDue(now: 200 + wait), "said twice is one change")
        room.opened()
        check(!room.isDue(now: 300), "moved once")
        room.path("en0", now: 400)
        check(room.isDue(now: 400 + wait), "and back")

        // A phone at the edge of a Wi-Fi: what counts is where it stays.
        var edge = RoomHandover()
        edge.path("en0", now: 0)
        for step in 1...10 { edge.path(step % 2 == 1 ? "pdp_ip0" : "en0", now: Double(step)) }
        check(!edge.isDue(now: 100), "it stayed where the room is")
        edge.path("pdp_ip0", now: 101)
        edge.path("pdp_ip1", now: 102)
        check(!edge.isDue(now: 101 + wait), "the wait starts over with another interface")
        check(edge.isDue(now: 102 + wait), "the last one stayed")

        // ai-generated: observed Wi-Fi loss, repeated events, cancellation and fallback paths.
        var fast = RoomHandover()
        fast.path("wifi", now: 0, kind: .wifi, eligible: true)
        fast.opened()
        fast.path(nil, now: 1, kind: .wifiLost, eligible: true)
        fast.path(nil, now: 1.05, kind: .wifiLost, eligible: true)
        check(!fast.isDue(now: 1.1), "offline")
        var other = fast
        other.path("cell", now: 1.15, kind: .cellular)
        check(other.delay == wait && other.stopBudgetMillis == nil, "other carriers")
        fast.path("cell", now: 1.15, kind: .cellular, eligible: true)
        fast.path("cell", now: 1.31, kind: .cellular, eligible: true)
        check(!fast.isDue(now: 1.54) && fast.isDue(now: 1.56), "short debounced handover")
        check(fast.stopBudgetMillis == 500, "bounded stop on path loss")
        var bounce = fast
        bounce.path("wifi", now: 1.4, kind: .wifi, eligible: true)
        check(!bounce.isDue(now: 2) && bounce.stopBudgetMillis == nil, "Wi-Fi recovered")
        bounce.path("cell", now: 3, kind: .cellular, eligible: true)
        check(!bounce.isDue(now: 4) && bounce.isDue(now: 4.5), "no hard loss")
        var ambiguous = fast
        ambiguous.path("cell", now: 1.4, kind: .other, eligible: true)
        check(!ambiguous.isDue(now: 1.6) && ambiguous.stopBudgetMillis == nil, "ambiguous route")
        var changed = fast
        changed.path("cell2", now: 1.4, kind: .cellular, eligible: true)
        check(!changed.isDue(now: 1.6) && changed.stopBudgetMillis == nil, "new interface")
        fast.opened()
        check(!fast.isDue(now: 3) && fast.stopBudgetMillis == nil, "only once")
        fast.path("wifi", now: 4, kind: .wifi, eligible: true)
        check(!fast.isDue(now: 5) && fast.isDue(now: 5.5), "ordinary return to Wi-Fi")
    }
}
