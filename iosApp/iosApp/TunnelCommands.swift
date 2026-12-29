import AppIntents
import SharedUI
import UIKit

/// What a command reaches. The system may start the app for one, with no
/// screen; the app's init has run by then and has left these here.
@available(iOS 16.4, *)
@MainActor
enum TunnelCommands {
    static var session: IosAppSession?
    static var tunnel: SwiftPacketTunnelBridge?

    /// Runs a command and returns the sentence that says how it went.
    static func run(_ command: OutsideCommand) async throws -> String {
        guard let session, let tunnel else { throw CommandRefused(reason: "Ghostlane") }
        let awake = StayAwake()
        defer { awake.release(once: { !session.isComingUp() }) }
        let stopsBefore = tunnel.stopsAsked
        // Asked of the system first. A tunnel outlives the app, and a process
        // started a moment ago knows of none.
        let profileSaved = await tunnel.readProfile()
        let answer = await withCheckedContinuation { (waiting: CheckedContinuation<CommandEnd, Never>) in
            session.runCommand(command: command, profileSaved: profileSaved, callback: CommandAnswer(waiting))
        }
        guard answer.success else { throw CommandRefused(reason: answer.message) }
        // The app may be suspended as soon as this returns, and a stop first
        // switches on-demand off and saves the profile.
        if answer.stopped { await tunnel.waitForStop(after: stopsBefore) }
        return answer.message
    }
}

/// Keeps iOS from suspending the app over a connection that outlasts the
/// command: smart connect may still be asking servers when the shortcut has its
/// answer, and nothing is up yet that would go on without the app.
@available(iOS 16.4, *)
@MainActor
private final class StayAwake {
    private var task = UIBackgroundTaskIdentifier.invalid

    init() {
        task = UIApplication.shared.beginBackgroundTask(withName: "command") { [weak self] in
            MainActor.assumeIsolated { self?.end() }
        }
    }

    /// Lets go when `done` says so, or when iOS wants the time back.
    func release(once done: @escaping @MainActor () -> Bool) {
        Task { @MainActor in
            while task != .invalid, !done() { try? await Task.sleep(nanoseconds: 500_000_000) }
            end()
        }
    }

    private func end() {
        guard task != .invalid else { return }
        let ending = task
        task = .invalid
        UIApplication.shared.endBackgroundTask(ending)
    }
}

/// Said in place of a result: Shortcuts shows it and stops the shortcut there.
@available(iOS 16.4, *)
struct CommandRefused: Error, CustomLocalizedStringResourceConvertible {
    let reason: String
    var localizedStringResource: LocalizedStringResource { "\(reason)" }
}

/// How a command ended, as values that may cross to the task waiting for it.
private struct CommandEnd: Sendable {
    let success: Bool
    let stopped: Bool
    let message: String
}

private final class CommandAnswer: NSObject, IosCommandCallback {
    private let waiting: CheckedContinuation<CommandEnd, Never>

    init(_ waiting: CheckedContinuation<CommandEnd, Never>) { self.waiting = waiting }

    func onCommandResult(result: IosCommandResult) {
        waiting.resume(returning: CommandEnd(success: result.success, stopped: result.stopped, message: result.message))
    }
}

@available(iOS 16.4, *)
struct ConnectIntent: AppIntent {
    static let title: LocalizedStringResource = "Connect"
    static let description = IntentDescription("Connects to the server selected in Ghostlane.")

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let said = try await TunnelCommands.run(.connect)
        return .result(dialog: "\(said)")
    }
}

@available(iOS 16.4, *)
struct DisconnectIntent: AppIntent {
    static let title: LocalizedStringResource = "Disconnect"
    static let description = IntentDescription("Disconnects Ghostlane.")
    /// Off is not for whoever picks up a locked phone; on is harmless.
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let said = try await TunnelCommands.run(.disconnect)
        return .result(dialog: "\(said)")
    }
}

@available(iOS 16.4, *)
struct ToggleIntent: AppIntent {
    static let title: LocalizedStringResource = "Connect or disconnect"
    static let description = IntentDescription("Disconnects Ghostlane when it is connected, and connects it when it is not.")
    /// It may switch off, so it asks as Disconnect does.
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let said = try await TunnelCommands.run(.toggle)
        return .result(dialog: "\(said)")
    }
}

/// The three are in Shortcuts, Spotlight and Siri with nothing to set up.
@available(iOS 16.4, *)
struct GhostlaneShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: ConnectIntent(),
            phrases: ["Connect \(.applicationName)", "Turn on \(.applicationName)"],
            shortTitle: "Connect",
            systemImageName: "bolt.fill"
        )
        AppShortcut(
            intent: DisconnectIntent(),
            phrases: ["Disconnect \(.applicationName)", "Turn off \(.applicationName)"],
            shortTitle: "Disconnect",
            systemImageName: "bolt.slash.fill"
        )
        AppShortcut(
            intent: ToggleIntent(),
            phrases: ["Toggle \(.applicationName)"],
            shortTitle: "Connect or disconnect",
            systemImageName: "power"
        )
    }
}
