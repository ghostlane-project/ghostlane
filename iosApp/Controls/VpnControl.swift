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

    func perform() async throws -> some IntentResult {
        try await VpnProfile.set(on: value)
        return .result()
    }
}
