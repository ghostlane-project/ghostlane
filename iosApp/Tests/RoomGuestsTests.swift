import Foundation

/// Compiled with the production RoomGuests by scripts/test-ios-room-list.sh,
/// on a Mac. No Cores framework, signing identity or device is needed.
@main
enum RoomGuestsTests {
    static func check(_ condition: Bool, _ message: String, line: Int = #line) {
        if !condition {
            print("FAIL line \(line): \(message)")
            exit(1)
        }
    }

    static func main() throws {
        let container = FileManager.default.temporaryDirectory
            .appendingPathComponent("room-guests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: container, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: container) }

        var told: [String] = []
        // The directory is made when it is missing, and a second call finds it.
        RoomGuests.keep(in: container) { told.append($0) }
        RoomGuests.keep(in: container) { told.append($0) }
        let directory = container.appendingPathComponent("room-guests", isDirectory: true)
        let path = directory.appendingPathComponent("room-guests.json").path
        check(told == [path, path], "the path told: \(told)")
        let mark = try URL(fileURLWithPath: directory.path)
            .resourceValues(forKeys: [.isExcludedFromBackupKey])
        check(mark.isExcludedFromBackup == true, "the directory is backed up")

        told = []
        RoomGuests.keep(in: nil) { told.append($0) }
        check(told.isEmpty, "no container, no call")
        // A file where the directory should be: nothing can be kept there.
        let blocked = container.appendingPathComponent("blocked", isDirectory: true)
        try FileManager.default.createDirectory(at: blocked, withIntermediateDirectories: true)
        try Data().write(to: blocked.appendingPathComponent("room-guests"))
        RoomGuests.keep(in: blocked) { told.append($0) }
        check(told.isEmpty, "no directory, no call")

        print("RoomGuestsTests: all passed")
    }
}
