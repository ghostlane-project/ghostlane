// Which user may ask the daemon for what.
//
// The socket is open to every local user, and the code signature of a peer says
// which program asks, not what was loaded into it. So the daemon also asks the
// kernel who the peer is, and holds that user to two rules:
//
//   1. What changes the whole machine (the tunnel, the system's resolver, the
//      routes, the kill switch) is taken from root or from the user at the
//      console, and from nobody else.
//   2. What one user has put up is changed or taken away only by that user, or
//      by root. Nothing stands: any user the first rule lets in. The one
//      exception is the way back: the user at the console may always stop the
//      tunnel and release the block, also what another user put up, so that
//      whoever sits at the machine is never left without a network.
//
// The rules close what another user can ask of the helper. They do not
// separate two programs of the same user: a process of the console user that
// the app's signature admits can ask what the app can ask.
//
// Kept to values in and a verdict out, so that a table can drive it.
import Foundation

enum CallerPolicy {
    /// A verb that changes machine-wide state, or the one program run in the
    /// tunnel's group: asked from the console user or root only.
    static let changing: Set<String> = ["tun", "stop", "release", "line", "line-stop", "line-say"]

    /// The verbs the console user may run whoever put the tunnel or the block up.
    static let alwaysForConsole: Set<String> = ["stop", "release"]

    /// The user logged in at the console, by who owns it. Nil where nobody is.
    static func consoleUser() -> uid_t? {
        var info = stat()
        guard stat("/dev/console", &info) == 0, info.st_uid != 0 else { return nil }
        return info.st_uid
    }

    /// Why [verb], asked by [caller], is refused, or nil when it is let through.
    /// [owner] is who put up what stands now (nil: nothing stands, or nobody is known to have).
    static func refusal(verb: String, caller: uid_t?, console: uid_t?, owner: uid_t?) -> String? {
        guard changing.contains(verb) else { return nil }
        guard let caller else { return "the user who asks cannot be named" }
        if caller == 0 { return nil }
        guard caller == console else { return "only the user at the console may change the tunnel" }
        if alwaysForConsole.contains(verb) { return nil }
        if let owner, owner != caller { return "what stands was put up by another user" }
        return nil
    }
}
