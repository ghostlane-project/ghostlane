// Registering the root tunnel daemon, from inside the JVM.
//
// SMAppService is the supported way to install a root daemon since macOS 13, and
// the reason this design ships no installer script: the plist travels inside the
// bundle, the user approves it once in Login Items, and deleting the app takes it
// away again. Nothing is written to /Library that would outlive an uninstall.
//
// Polled rather than called back into, exactly as every other bridge in this app
// is: a JNA callback arrives on whatever thread the JVM lends, and marshalling
// one into an Apple main-queue callback is a class of crash worth more than an
// integer read once a second.
import Foundation
import ServiceManagement
import AppKit

private let plistName = "org.olcbox.app.desktopApp.tunneld.plist"
private var lastMessage = ""

private func currentStatusCode() -> Int32 {
    guard #available(macOS 13.0, *) else { return -1 }
    switch SMAppService.daemon(plistName: plistName).status {
    case .notRegistered: return 0
    case .requiresApproval: return 1
    case .enabled: return 2
    case .notFound: return 3
    @unknown default: return 0
    }
}

@_cdecl("olcbox_tunneld_status")
public func olcbox_tunneld_status() -> Int32 {
    currentStatusCode()
}

@_cdecl("olcbox_tunneld_register")
public func olcbox_tunneld_register() -> Int32 {
    guard #available(macOS 13.0, *) else {
        lastMessage = "the system-wide tunnel needs macOS 13 or newer"
        return -1
    }
    do {
        try SMAppService.daemon(plistName: plistName).register()
        lastMessage = ""
    } catch {
        // Verbatim, not a paraphrase. "Operation not permitted" and "already
        // registered" both mean nothing happened, and only Apple's own text says
        // which of them it was.
        lastMessage = error.localizedDescription
    }
    return currentStatusCode()
}

@_cdecl("olcbox_tunneld_unregister")
public func olcbox_tunneld_unregister() -> Int32 {
    guard #available(macOS 13.0, *) else { return -1 }
    do {
        try SMAppService.daemon(plistName: plistName).unregister()
        lastMessage = ""
    } catch {
        lastMessage = error.localizedDescription
    }
    return currentStatusCode()
}

@_cdecl("olcbox_tunneld_open_settings")
public func olcbox_tunneld_open_settings() {
    guard #available(macOS 13.0, *) else { return }
    SMAppService.openSystemSettingsLoginItems()
}

@_cdecl("olcbox_tunneld_message")
public func olcbox_tunneld_message(_ buffer: UnsafeMutablePointer<CChar>, _ capacity: Int32) -> Int32 {
    guard capacity > 1 else { return 0 }
    let bytes = Array(lastMessage.utf8.prefix(Int(capacity) - 1))
    guard !bytes.isEmpty else { return 0 }
    buffer.withMemoryRebound(to: UInt8.self, capacity: bytes.count) { destination in
        bytes.withUnsafeBufferPointer { source in
            destination.update(from: source.baseAddress!, count: bytes.count)
        }
    }
    return Int32(bytes.count)
}

// The Dock, from inside the JVM.
//
// What the Dock and Cmd-Tab show of a running app is its activation policy, and
// -[NSApplication setActivationPolicy:] has to run on the main thread. The hop
// to it is made here, in Swift, and nothing here calls back into the JVM: the
// request returns at once and Kotlin reads the outcome the polled way.
private let dockLock = NSLock()
private var dockAppPolicy: Int32 = -1

// policy: 0 regular (in the Dock), 1 accessory (not). bringForward: nonzero
// activates the app once the policy is taken, which a window ordered in while
// the app was an accessory needs to come to the front. 0 when the request is
// queued, -1 for an argument that is none of those.
@_cdecl("olcbox_dock_request")
public func olcbox_dock_request(_ policy: Int32, _ bringForward: Int32) -> Int32 {
    guard policy == 0 || policy == 1,
          let wanted = NSApplication.ActivationPolicy(rawValue: Int(policy)) else { return -1 }
    DispatchQueue.main.async {
        let app = NSApplication.shared
        let taken = app.setActivationPolicy(wanted)
        if taken && bringForward != 0 {
            app.activate(ignoringOtherApps: true)
        }
        dockLock.lock()
        dockAppPolicy = Int32(app.activationPolicy().rawValue)
        dockLock.unlock()
    }
    return 0
}

// The system's record of this process (NSRunningApplication), from any thread.
@_cdecl("olcbox_dock_policy")
public func olcbox_dock_policy() -> Int32 {
    Int32(NSRunningApplication.current.activationPolicy.rawValue)
}

// What the application object said after the last request that ran on the main
// thread, -1 before any has. A second reading, not the one the app decides by.
@_cdecl("olcbox_dock_app_policy")
public func olcbox_dock_app_policy() -> Int32 {
    dockLock.lock()
    defer { dockLock.unlock() }
    return dockAppPolicy
}

// The look of the whole app: its windows' title bars and the system's own
// dialogs. 0 follows the system, 1 light, 2 dark. The JDK sets the one the app
// starts in (apple.awt.application.appearance); this is for a change while it
// runs.
private var appLook: Int32 = -1

@_cdecl("olcbox_appearance_set")
public func olcbox_appearance_set(_ look: Int32) {
    DispatchQueue.main.async {
        let app = NSApplication.shared
        switch look {
        case 1: app.appearance = NSAppearance(named: .aqua)
        case 2: app.appearance = NSAppearance(named: .darkAqua)
        default: app.appearance = nil
        }
        let taken: Int32
        if let appearance = app.appearance {
            taken = appearance.name == .darkAqua ? 2 : 1
        } else {
            taken = 0
        }
        dockLock.lock()
        appLook = taken
        dockLock.unlock()
    }
}

// What the application object said after the last change that ran on the main
// thread, -1 before any has.
@_cdecl("olcbox_appearance")
public func olcbox_appearance() -> Int32 {
    dockLock.lock()
    defer { dockLock.unlock() }
    return appLook
}
