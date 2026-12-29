import AppIntents
import NetworkExtension
import SwiftUI
import WidgetKit

@main
struct GhostlaneControls: WidgetBundle {
    var body: some Widget {
        VpnControl()
    }
}

/// The VPN's switch in Control Centre, on the Lock Screen and on the Action
/// button.
struct VpnControl: ControlWidget {
    /// The app asks for a reload by this name.
    static let kind = "org.proofkit.app.control.vpn"

    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: Self.kind, provider: Provider()) { state in
            ControlWidgetToggle("Ghostlane", isOn: state != .off, action: SetVpnIntent()) { isOn in
                let word: LocalizedStringKey = !isOn ? "Off" : state == .connecting ? "Connecting" : "On"
                let symbol = !isOn ? "shield.slash" : state == .connecting ? "shield.lefthalf.filled" : "checkmark.shield.fill"
                Label(word, systemImage: symbol)
            }
        }
        .displayName("Ghostlane")
        .description("Turns the VPN on and off.")
    }

    struct Provider: ControlValueProvider {
        var previewValue: VpnState { .off }

        /// Asked of the system every time, never remembered.
        func currentValue() async throws -> VpnState {
            VpnState(try await VpnProfile.load()?.connection.status)
        }
    }
}

/// What a tap asks for: [value] is the state the switch was moved to.
struct SetVpnIntent: SetValueIntent {
    static let title: LocalizedStringResource = "VPN"
    static let isDiscoverable = false

    @Parameter(title: "Connected")
    var value: Bool

    /// One action serves both ways, so the system cannot be told to ask for
    /// the unlock for off alone: a locked phone is refused it here, and on is
    /// let through.
    func perform() async throws -> some IntentResult {
        if !value, isPhoneLocked() { throw UnlockFirst() }
        try await VpnProfile.set(on: value)
        return .result()
    }

    /// The system closes a file of this class while the phone is locked (some
    /// seconds after it locks). A phone with no passcode is never locked.
    private func isPhoneLocked() -> Bool {
        let probe = FileManager.default.temporaryDirectory.appendingPathComponent("locked-probe")
        do {
            try Data([1]).write(to: probe, options: .completeFileProtection)
            return false
        } catch {
            return true
        }
    }
}

private struct UnlockFirst: Error, CustomLocalizedStringResourceConvertible {
    var localizedStringResource: LocalizedStringResource { "Unlock your iPhone to turn the VPN off." }
}
