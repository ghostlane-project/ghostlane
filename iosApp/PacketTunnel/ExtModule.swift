import Foundation
#if canImport(Darwin)
import Darwin
#else
import Glibc
#endif

/// The external module: a closed library a build may carry
/// (`GhostlaneExt.framework` in the app's Frameworks, where the release puts
/// it: an extension may hold no Frameworks folder of its own), which runs
/// olcRTC lines on providers the app itself does not carry.
///
/// The open side knows the module only through its C slot, version 1
/// (`glext_*`; the open copy of the declarations is
/// iosApp/Tests/ExtModule/glext.h): whether it accepts a provider, and, for a
/// line it accepts, a start with the link's four fields, a loopback SOCKS5
/// port with a login this side made up, and a directory of its own. It is told
/// when the line is ready, refused or ended. Nothing about how the line works
/// is known here, and nothing about it is logged here.
///
/// The module is optional: nothing links it. It is looked up at run time with
/// `dlopen`/`dlsym`, so a build without it builds and runs as before, and
/// `embedded` is nil there.
///
/// Foundation only, so a swift.org toolchain compiles it with its test and
/// the test double (scripts/test-ios-ext-module.sh).
///
/// ai-generated: the whole file.
final class ExtModule: @unchecked Sendable {

    /// The framework's name, and the file of its binary inside it.
    static let frameworkName = "GhostlaneExt"

    /// The version of the slot this side speaks.
    static let abiVersion: UInt32 = 1

    /// The module the build embeds, loaded once; nil when the build carries
    /// none, or carries one this side cannot speak to. Looked for in the
    /// containing app's Frameworks (the extension is `PlugIns/PacketTunnel.appex`
    /// inside the app), then in the extension's own.
    static let embedded: ExtModule? = {
        let app = Bundle.main.bundleURL
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Frameworks")
        let places = [app, Bundle.main.privateFrameworksURL].compactMap { $0 }
        for frameworks in places {
            let binary = frameworks
                .appendingPathComponent("\(frameworkName).framework")
                .appendingPathComponent(frameworkName)
            if let module = load(path: binary.path) { return module }
        }
        return nil
    }()

    // The slot's functions, as glext.h declares them. size_t is Int on every
    // platform this runs on (64-bit).
    typealias LogCallback = @convention(c) (Int32, UnsafePointer<CChar>?, Int, UnsafeMutableRawPointer?) -> Void
    typealias EventCallback = @convention(c) (Int32, UnsafePointer<CChar>?, UnsafeMutableRawPointer?) -> Void
    private typealias AbiVersionFn = @convention(c) () -> UInt32
    private typealias AcceptsFn = @convention(c) (UnsafePointer<CChar>?) -> Int32
    private typealias NewFn = @convention(c) () -> UnsafeMutableRawPointer?
    private typealias SetLogFn = @convention(c) (UnsafeMutableRawPointer?, LogCallback?, UnsafeMutableRawPointer?) -> Int32
    private typealias SetEventsFn = @convention(c) (UnsafeMutableRawPointer?, EventCallback?, UnsafeMutableRawPointer?) -> Int32
    private typealias StartFn = @convention(c) (UnsafeMutableRawPointer?, UnsafePointer<CChar>?, UnsafeMutablePointer<UnsafeMutablePointer<CChar>?>?) -> Int32
    private typealias WaitReadyFn = @convention(c) (UnsafeMutableRawPointer?, Int64, UnsafeMutablePointer<UnsafeMutablePointer<CChar>?>?) -> Int32
    private typealias StopFn = @convention(c) (UnsafeMutableRawPointer?, Int64) -> Int32
    private typealias FreeFn = @convention(c) (UnsafeMutableRawPointer?) -> Void
    private typealias StringFreeFn = @convention(c) (UnsafeMutablePointer<CChar>?) -> Void

    /// Every name this side looks up (scripts/test-ios-ext-module.sh holds the
    /// list to glext.h). `glext_set_protect` is not among them: the iPhone
    /// never sets it.
    static let symbols = [
        "glext_abi_version", "glext_accepts", "glext_new", "glext_set_log", "glext_set_events",
        "glext_start", "glext_wait_ready", "glext_stop", "glext_free", "glext_string_free",
    ]

    private let library: UnsafeMutableRawPointer
    private let acceptsFn: AcceptsFn
    private let newFn: NewFn
    private let setLogFn: SetLogFn
    private let setEventsFn: SetEventsFn
    private let startFn: StartFn
    private let waitReadyFn: WaitReadyFn
    private let stopFn: StopFn
    private let freeFn: FreeFn
    private let stringFreeFn: StringFreeFn

    private init?(library: UnsafeMutableRawPointer) {
        func find<T>(_ name: String, _: T.Type) -> T? {
            guard let symbol = dlsym(library, name) else { return nil }
            return unsafeBitCast(symbol, to: T.self)
        }
        guard let abi = find("glext_abi_version", AbiVersionFn.self), abi() == Self.abiVersion,
              let accepts = find("glext_accepts", AcceptsFn.self),
              let new = find("glext_new", NewFn.self),
              let setLog = find("glext_set_log", SetLogFn.self),
              let setEvents = find("glext_set_events", SetEventsFn.self),
              let start = find("glext_start", StartFn.self),
              let waitReady = find("glext_wait_ready", WaitReadyFn.self),
              let stop = find("glext_stop", StopFn.self),
              let free = find("glext_free", FreeFn.self),
              let stringFree = find("glext_string_free", StringFreeFn.self)
        else { return nil }
        self.library = library
        acceptsFn = accepts
        newFn = new
        setLogFn = setLog
        setEventsFn = setEvents
        startFn = start
        waitReadyFn = waitReady
        stopFn = stop
        freeFn = free
        stringFreeFn = stringFree
    }

    /// The module at `path`, or nil: no file there, a file that does not
    /// load, a function missing, or another version of the slot. The library
    /// stays loaded for the life of the process, as a linked one would.
    static func load(path: String) -> ExtModule? {
        guard FileManager.default.fileExists(atPath: path),
              let library = dlopen(path, RTLD_NOW | RTLD_LOCAL)
        else { return nil }
        guard let module = ExtModule(library: library) else {
            dlclose(library)
            return nil
        }
        return module
    }

    /// The sentence for a line on a provider the app does not carry, when no
    /// module takes it either: the app's own, word for word
    /// (`RustCarriers.unknownRefusal` in the shared Kotlin;
    /// scripts/test-ios-ext-module.sh holds the two together), with the
    /// provider named as the app names it.
    static func notCarried(_ provider: String) -> String {
        "This version of the app does not carry \"\(provider.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())\" rooms. Update the app."
    }

    /// The config of `glext_start`: the link's four fields as the app parsed
    /// them, passed on unread, the loopback port with its login, and the
    /// module's own directory.
    static func configJSON(
        provider: String,
        transport: String,
        room: String,
        key: String,
        socksPort: Int,
        socksUser: String,
        socksPass: String,
        stateDir: String
    ) -> String? {
        let config: [String: Any] = [
            "line": ["provider": provider, "transport": transport, "room": room, "key": key],
            "socks_port": socksPort,
            "socks_user": socksUser,
            "socks_pass": socksPass,
            "state_dir": stateDir,
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: config, options: [.sortedKeys]) else { return nil }
        return String(data: data, encoding: .utf8)
    }

    /// A login for the loopback port, made up for one start: 32 hex
    /// characters each, inside the slot's 1 to 255 bytes. hev sends it and
    /// the module demands it, so no other app on the phone can use the port.
    static func freshLogin() -> (user: String, pass: String) {
        func hex() -> String {
            var generator = SystemRandomNumberGenerator()
            return (0..<16).map { _ -> String in
                let byte = UInt8.random(in: 0...255, using: &generator)
                return (byte < 16 ? "0" : "") + String(byte, radix: 16)
            }.joined()
        }
        return (hex(), hex())
    }

    /// Whether the module carries lines of `provider`.
    func accepts(_ provider: String) -> Bool {
        provider.withCString { acceptsFn($0) } == 1
    }

    /// A new handle whose log lines and events go to the two closures, or nil
    /// when the module could not make one. Both closures are called on the
    /// module's callback thread and must return quickly; neither may free
    /// this handle or any other (the slot forbids `glext_free` there).
    func makeHandle(
        log: @escaping (_ level: Int32, _ line: String) -> Void,
        event: @escaping (_ kind: Int32, _ detail: String) -> Void
    ) -> Handle? {
        guard let raw = newFn() else { return nil }
        return Handle(module: self, raw: raw, sink: Sink(log: log, event: event))
    }

    /// What the callbacks reach through their `user` pointer: one object for
    /// both, retained by the handle until the module has promised that no
    /// callback runs any more (`glext_free` has returned).
    final class Sink {
        let log: (Int32, String) -> Void
        let event: (Int32, String) -> Void
        init(log: @escaping (Int32, String) -> Void, event: @escaping (Int32, String) -> Void) {
            self.log = log
            self.event = event
        }
    }

    /// Kinds of `glext_set_events`.
    enum Event {
        static let ready: Int32 = 1
        static let refused: Int32 = 2
        static let ended: Int32 = 3
    }

    /// Answers of the slot's calls.
    enum Answer {
        static let ok: Int32 = 0
        static let refused: Int32 = 1
        static let badCall: Int32 = 2
    }

    /// One handle of the module: one line, started at most once.
    ///
    /// The slot forbids `glext_free` while another call on the handle runs.
    /// Every call is counted here, and a free asked for while one runs (a
    /// tunnel stopped during a start's wait) is done by the call that
    /// finishes last, on its own thread, never on the module's.
    final class Handle: @unchecked Sendable {
        private let module: ExtModule
        private let raw: UnsafeMutableRawPointer
        private let sink: Unmanaged<Sink>
        private let lock = NSLock()
        private var inFlight = 0
        private var freeAsked = false
        private var freed = false

        fileprivate init(module: ExtModule, raw: UnsafeMutableRawPointer, sink: Sink) {
            self.module = module
            self.raw = raw
            self.sink = Unmanaged.passRetained(sink)
            let user = self.sink.toOpaque()
            _ = module.setLogFn(raw, extLogTrampoline, user)
            _ = module.setEventsFn(raw, extEventTrampoline, user)
        }

        /// `glext_start` with `configJSON`: the answer and, with 1, the module's sentence.
        func start(configJSON: String) -> (answer: Int32, sentence: String?) {
            call(fallback: Answer.badCall) { raw, module in
                var error: UnsafeMutablePointer<CChar>?
                let answer = configJSON.withCString { module.startFn(raw, $0, &error) }
                return (answer, module.take(error))
            }
        }

        /// `glext_wait_ready`: 0 once ready; 1 with the sentence of the end or of the timeout.
        func waitReady(timeoutMillis: Int64) -> (answer: Int32, sentence: String?) {
            call(fallback: Answer.badCall) { raw, module in
                var error: UnsafeMutablePointer<CChar>?
                let answer = module.waitReadyFn(raw, timeoutMillis, &error)
                return (answer, module.take(error))
            }
        }

        /// `glext_stop`. Safe while a start waits: the wait then returns.
        @discardableResult
        func stop(timeoutMillis: Int64) -> Int32 {
            call(fallback: (Answer.badCall, nil)) { raw, module in
                (module.stopFn(raw, timeoutMillis), nil)
            }.answer
        }

        /// `glext_free`, now or when the last call under way returns. Nothing
        /// is called on the handle after it.
        func free() {
            lock.lock()
            guard !freed, !freeAsked else { lock.unlock(); return }
            freeAsked = true
            let now = inFlight == 0
            if now { freed = true }
            lock.unlock()
            if now { release() }
        }

        private func call(
            fallback: (Int32, String?),
            _ body: (UnsafeMutableRawPointer, ExtModule) -> (Int32, String?)
        ) -> (answer: Int32, sentence: String?) {
            lock.lock()
            guard !freed, !freeAsked else { lock.unlock(); return fallback }
            inFlight += 1
            lock.unlock()
            let result = body(raw, module)
            lock.lock()
            inFlight -= 1
            let releaseNow = inFlight == 0 && freeAsked && !freed
            if releaseNow { freed = true }
            lock.unlock()
            if releaseNow { release() }
            return result
        }

        private func call(
            fallback: Int32,
            _ body: (UnsafeMutableRawPointer, ExtModule) -> (Int32, String?)
        ) -> (answer: Int32, sentence: String?) {
            call(fallback: (fallback, nil), body)
        }

        /// The module's free, then the sink: once `glext_free` has returned no
        /// callback holds the `user` pointer.
        private func release() {
            module.freeFn(raw)
            sink.release()
        }
    }

    /// A string the module wrote into an `error` out-parameter, copied and
    /// handed back to it.
    private func take(_ error: UnsafeMutablePointer<CChar>?) -> String? {
        guard let error else { return nil }
        let text = String(cString: error)
        stringFreeFn(error)
        return text
    }
}

// The C callbacks: no captures, so they are plain C function pointers; the
// handle's Sink arrives as `user`.

private let extLogTrampoline: ExtModule.LogCallback = { level, line, length, user in
    guard let user, let line else { return }
    let sink = Unmanaged<ExtModule.Sink>.fromOpaque(user).takeUnretainedValue()
    let bytes = UnsafeRawBufferPointer(start: UnsafeRawPointer(line), count: max(0, length))
    sink.log(level, String(decoding: bytes, as: UTF8.self))
}

private let extEventTrampoline: ExtModule.EventCallback = { kind, detail, user in
    guard let user else { return }
    let sink = Unmanaged<ExtModule.Sink>.fromOpaque(user).takeUnretainedValue()
    sink.event(kind, detail.map { String(cString: $0) } ?? "")
}
