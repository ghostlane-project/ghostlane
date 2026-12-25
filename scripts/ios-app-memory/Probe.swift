// The measurement's host app: the probe's screen (sharedUI/src/iosMemoryProbe)
// and nothing else. Built by run.sh, never by the app's project.
import SharedUI
import SwiftUI

private struct ProbeScreen: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MemoryProbeKt.memoryProbeViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

@main
struct MemoryProbeApp: App {
    var body: some Scene {
        WindowGroup {
            ProbeScreen().ignoresSafeArea()
        }
    }
}
