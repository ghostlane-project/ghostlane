// Who is allowed to command the tunnel.
//
// This is the security boundary of the whole design: the socket is reachable by
// any local process, and behind it is root. Clash Verge shipped a local root
// escalation by not having this check, which is why it is the first file written
// rather than the last one remembered.
//
// The peer is identified by its *audit token*, not by its pid. A pid can be
// recycled between the moment it is read and the moment it is checked, and the
// process that answers the check is then not the process that asked. An audit
// token names one specific process for as long as that process exists.
import Foundation
import Security

/// Whose program is at the other end of the socket: the app, which asks for
/// everything but the tunnel's descriptor, or its engine, which asks for that
/// and nothing else.
enum Peer {
    case app
    case engine
}

enum PeerAuthority {
    /// All three clauses, because any two of them are satisfied by something we
    /// did not build: the anchor pins the chain to Apple, the OU pins it to our
    /// team, and the identifier pins it to our app.
    static let clientRequirement =
        "anchor apple generic and certificate leaf[subject.OU] = \"3QJG3J7L66\" " +
        "and identifier \"org.olcbox.app.desktopApp\""

    /// The identifiers of the programs the daemon runs: hev, its own copy of
    /// itself for the step into a group (GroupExec), and the two programs of a
    /// line (the engine, the external module). Each is signed with its
    /// identifier given by name (the embed step, release.yml), so that a binary
    /// signed by this team under another identifier is not one of them.
    static let hevIdentifier = "org.olcbox.app.hev"
    static let stepIdentifier = "org.olcbox.app.desktopApp.tunneld"
    static let engineIdentifier = "org.olcbox.app.engine"
    static let lineIdentifiers = [engineIdentifier, "org.olcbox.app.ext"]

    static let teamClauses =
        "anchor apple generic and certificate leaf[subject.OU] = \"3QJG3J7L66\""

    /// The team, and one of [identifiers] by name: not any program the team signed.
    static func requirement(identifiers: [String]) -> String {
        teamClauses + " and " + nameClause(identifiers)
    }

    /// The names alone. Never enough for the daemon: anybody can sign a program
    /// under any name. It is what the checks ask on a Mac without the team's
    /// certificate (scripts/macos-helper-check).
    static func nameClause(_ identifiers: [String]) -> String {
        "(" + identifiers.map { "identifier \"\($0)\"" }.joined(separator: " or ") + ")"
    }

    /// The process at the other end of [fd], when the team signed it under one
    /// of the two identifiers that may ask anything; nil for every other.
    static func peer(fd: Int32) -> Peer? {
        var token = audit_token_t()
        var length = socklen_t(MemoryLayout<audit_token_t>.size)
        // LOCAL_PEERTOKEN is not surfaced in the Swift overlay; the value is the
        // one from <sys/un.h> and has been stable since it was introduced.
        let localPeerToken: Int32 = 0x006
        let read = withUnsafeMutablePointer(to: &token) { pointer in
            getsockopt(fd, SOL_LOCAL, localPeerToken, pointer, &length)
        }
        guard read == 0, length == socklen_t(MemoryLayout<audit_token_t>.size) else { return nil }

        let tokenData = withUnsafeBytes(of: token) { Data($0) }
        let attributes = [kSecGuestAttributeAudit: tokenData] as CFDictionary
        var code: SecCode?
        guard SecCodeCopyGuestWithAttributes(nil, attributes, [], &code) == errSecSuccess,
              let running = code else { return nil }

        func satisfies(_ text: String) -> Bool {
            checkValidity(requirement: text) { rule in SecCodeCheckValidity(running, [], rule) }
        }
        if satisfies(clientRequirement) { return .app }
        if satisfies(requirement(identifiers: [engineIdentifier])) { return .engine }
        return nil
    }

    /// The same idea applied to a file on disk, used before the daemon execs
    /// it: this team's, under one of [identifiers].
    static func isTrusted(at url: URL, as identifiers: [String]) -> Bool {
        isTrustedBinary(at: url, requirement: requirement(identifiers: identifiers))
    }

    static func isTrustedBinary(at url: URL, requirement text: String) -> Bool {
        var staticCode: SecStaticCode?
        guard SecStaticCodeCreateWithPath(url as CFURL, [], &staticCode) == errSecSuccess,
              let code = staticCode else { return false }
        return checkValidity(requirement: text) { rule in
            SecStaticCodeCheckValidity(code, [], rule)
        }
    }

    private static func checkValidity(
        requirement text: String,
        _ body: (SecRequirement) -> OSStatus
    ) -> Bool {
        var requirement: SecRequirement?
        guard SecRequirementCreateWithString(text as CFString, [], &requirement) == errSecSuccess,
              let rule = requirement else { return false }
        return body(rule) == errSecSuccess
    }
}
