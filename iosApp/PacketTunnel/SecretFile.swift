import Foundation

/// How a file that names servers, rooms or keys is written: out of the phone's
/// backups, and closed from a restart until the phone has been unlocked once.
///
/// That class, the system's usual one, is said here so that no change of the
/// app's default widens it. The stricter classes would close the files while
/// the phone is locked, when the system may start the tunnel by itself
/// (on-demand) and the extension has to read them. Before the first unlock
/// after a restart they cannot be read either way; with the kill switch the
/// traffic is held until then.
///
/// Both marks belong to the file and not to its name: an atomic write leaves a
/// new file, so they are put on after every write.
enum SecretFile {
    static func write(_ data: Data, to url: URL) throws {
        #if os(iOS)
        try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        #else
        try data.write(to: url, options: .atomic)
        #endif
        keepOutOfBackups(url)
    }

    /// A folder marked so is left out with everything in it.
    static func keepOutOfBackups(_ url: URL) {
        var marked = url
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? marked.setResourceValues(values)
    }
}
