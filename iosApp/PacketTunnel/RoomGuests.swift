import Foundation

/// The file the core keeps a meeting room's guest in, one path for the app's
/// checks and the extension's tunnel: without it every start and every check
/// is a new guest of a room that takes only so many.
enum RoomGuests {
    /// A directory of its own, left out of backups: a backup restored on a
    /// second phone would make two phones one guest. The mark is on the
    /// directory because the core writes a new file and renames it over the
    /// old one, which would drop a mark on the file.
    static let directory = "room-guests"
    static let file = "room-guests.json"

    /// Tells the core of the file, through `set` (olc-ffi's `setGuestStore`),
    /// before a room is joined. Without the App Group's container, or a
    /// directory that is left out of backups, the core is told nothing.
    static func keep(
        in container: URL? = FileManager.default.containerURL(
            forSecurityApplicationGroupIdentifier: "group.org.proofkit.app"),
        _ set: (String) -> Void
    ) {
        guard let container else { return }
        var directory = container.appendingPathComponent(Self.directory, isDirectory: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try directory.setResourceValues(values)
        } catch {
            return
        }
        set(directory.appendingPathComponent(file).path)
    }
}
