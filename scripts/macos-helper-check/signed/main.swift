// Asks of the programs in a finished app what the tunnel helper asks of them on
// a user's Mac, by the helper's own code (desktopApp/tunneldaemon/
// PeerAuthority.swift): who may ask the helper, which is the app, and what the
// helper runs as root or in its group, which is a copy of hev, of itself, and
// of a line's program. One of them signed under another name than the helper
// asks for is a tunnel that does not start, and nothing else in a build shows it.
//
// Built from that file and this one by release.yml and pr-checks.yml, and run
// against the app as it lies in the DMG:
//
//   helper-signed <the app> <the engine, out of its jar> [<the external module, out of its jar>]
import Foundation

let arguments = Array(CommandLine.arguments.dropFirst())
guard arguments.count == 2 || arguments.count == 3 else {
    print("usage: helper-signed <the app> <the engine> [<the external module>]")
    exit(64)
}
let app = URL(fileURLWithPath: arguments[0], isDirectory: true)
let copies = FileManager.default.temporaryDirectory.appendingPathComponent("helper-signed-\(getpid())", isDirectory: true)
try FileManager.default.createDirectory(at: copies, withIntermediateDirectories: true)
var failed = false

func say(_ what: String, _ holds: Bool) {
    print("\(holds ? "ok     " : "REFUSED") \(what)")
    if !holds { failed = true }
}

/// The helper runs no program where it finds it: it copies it, and asks the copy.
func ask(_ what: String, _ program: URL, as identifiers: [String]) throws {
    let copy = copies.appendingPathComponent(program.lastPathComponent)
    try? FileManager.default.removeItem(at: copy)
    try FileManager.default.copyItem(at: program, to: copy)
    say("\(what), as \(identifiers.joined(separator: " or "))", PeerAuthority.isTrusted(at: copy, as: identifiers))
}

do {
    say("the app may ask the helper", PeerAuthority.isTrustedBinary(at: app, requirement: PeerAuthority.clientRequirement))
    try ask("hev", app.appendingPathComponent("Contents/Resources/hev-socks5-tunnel"), as: [PeerAuthority.hevIdentifier])
    try ask("the helper itself, for the step into a group",
            app.appendingPathComponent("Contents/MacOS/ProofKitTunnelDaemon"), as: [PeerAuthority.stepIdentifier])
    try ask("the engine", URL(fileURLWithPath: arguments[1]), as: PeerAuthority.lineIdentifiers)
    if arguments.count == 3 {
        try ask("the external module", URL(fileURLWithPath: arguments[2]), as: PeerAuthority.lineIdentifiers)
    }
} catch {
    print("REFUSED \(error.localizedDescription)")
    failed = true
}
try? FileManager.default.removeItem(at: copies)
exit(failed ? 1 : 0)
