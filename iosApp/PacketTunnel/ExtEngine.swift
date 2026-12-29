import Foundation
import os

/// An olcRTC line on a provider the app does not carry, run by the external
/// module (`ExtModule`) when the build has one that accepts the provider.
///
/// The app decides it: it writes olcrtc.json as for any room, with
/// `externalModule` set, only when its own module answered yes for the
/// provider (`ExternalModule` in the shared Kotlin). Here the module is asked
/// again, since it is this process's copy that runs the line; a build with no
/// module, or a module that answers no, refuses the start with the app's own
/// sentence for a provider it does not carry (`ExtModule.notCarried`).
///
/// Like the other engines it listens on a loopback SOCKS port behind hev, with
/// a login this process made up for the start (`ExtModule.freshLogin`). Its
/// log lines go into olcrtc.log, where the app reads the engine's account of
/// an attempt; its events become the tunnel's: ready ends the start, a refusal
/// fails it with the module's sentence, and an end after ready cancels the
/// tunnel with the sentence of the end.
///
/// One tunnel per extension process, so a namespace, as `OlcrtcEngine` is.
///
/// ai-generated: the whole file.
enum ExtEngine {

    private static let log = Logger(subsystem: "org.proofkit.app", category: "ext")

    /// As long as the olcRTC client is given (`OlcrtcEngine.readyTimeoutMillis`):
    /// the app waits 45 s for the tunnel.
    private static let readyTimeoutMillis: Int64 = 35_000

    /// How long a stop may take before the line is abandoned to the process.
    private static let stopTimeoutMillis: Int64 = 5_000

    /// The module's directory, in the App Group container.
    static let stateDirectoryName = "ext-module"

    /// Why a start fails when the module gave no sentence of its own.
    static let couldNotStart = "the external module could not start the line"

    /// Events are taken off the module's callback thread at once and handled
    /// here, in their order: nothing the tunnel does in answer (a cancel, and
    /// the stop and free that follow it) runs on the module's thread.
    private static let events = DispatchQueue(label: "org.proofkit.ext-events")

    /// The handle of the line, the generation it belongs to, whether its start
    /// has finished, and an end that came before it had. Written by the start,
    /// the stop and the event queue; the lock is for that.
    private static let lock = NSLock()
    nonisolated(unsafe) private static var current: ExtModule.Handle?
    nonisolated(unsafe) private static var generation = 0
    nonisolated(unsafe) private static var live = false
    nonisolated(unsafe) private static var endedEarly: String?

    static var isRunning: Bool {
        lock.lock()
        defer { lock.unlock() }
        return current != nil
    }

    /// Starts the line and returns once it is ready, or throws with the
    /// sentence of why not. `onEnded` is called, off the module's thread, with
    /// the module's sentence when a line that was ready ends.
    static func start(
        _ parameters: OlcrtcEngine.Parameters,
        socks: LoopbackSocks,
        container: URL,
        onEnded: @escaping @Sendable (String) -> Void
    ) throws {
        stop()
        let provider = parameters.carrierName
        guard let module = ExtModule.embedded, module.accepts(provider) else {
            NetworkDiagnostics.record("external module: none takes this line")
            throw failure(ExtModule.notCarried(provider))
        }
        guard let user = socks.username, let pass = socks.password else {
            throw failure(couldNotStart)
        }
        let stateDir = container.appendingPathComponent(stateDirectoryName, isDirectory: true)
        do {
            try FileManager.default.createDirectory(at: stateDir, withIntermediateDirectories: true)
            SecretFile.keepOutOfBackups(stateDir)
        } catch {
            throw failure(couldNotStart)
        }
        guard let config = ExtModule.configJSON(
            provider: provider,
            transport: parameters.transportName,
            room: parameters.roomId,
            key: parameters.keyHex,
            socksPort: socks.port,
            socksUser: user,
            socksPass: pass,
            stateDir: stateDir.path
        ) else { throw failure(couldNotStart) }

        // Fresh per attempt, as the olcRTC client's: what the app reads back
        // belongs to the attempt it reports on.
        OlcrtcEngine.resetLog()

        lock.lock()
        generation += 1
        let mine = generation
        live = false
        endedEarly = nil
        lock.unlock()

        guard let handle = module.makeHandle(
            log: { level, line in
                OlcrtcEngine.note("ext \(ExtEngine.levelName(level)): \(line)")
            },
            event: { kind, detail in
                ExtEngine.events.async {
                    ExtEngine.onEvent(kind: kind, detail: detail, generation: mine, onEnded: onEnded)
                }
            }
        ) else { throw failure(couldNotStart) }

        lock.lock()
        current = handle
        lock.unlock()

        var why: String?
        let started = handle.start(configJSON: config)
        if started.answer != ExtModule.Answer.ok {
            why = started.sentence ?? couldNotStart
        } else {
            let ready = handle.waitReady(timeoutMillis: readyTimeoutMillis)
            if ready.answer != ExtModule.Answer.ok {
                why = ready.sentence ?? couldNotStart
            }
        }

        lock.lock()
        let stillMine = current === handle
        if why == nil, stillMine, let ended = endedEarly {
            why = ended
        }
        if why == nil, stillMine {
            live = true
        } else if stillMine {
            current = nil
        }
        lock.unlock()

        guard why == nil, stillMine else {
            // A stop that came during the wait has stopped and freed the
            // handle already (or will once the wait returns); these two are
            // then no-ops.
            handle.stop(timeoutMillis: stopTimeoutMillis)
            handle.free()
            throw failure(why ?? "the line was stopped")
        }
        log.info("external module ready on 127.0.0.1:\(socks.port, privacy: .public)")
    }

    /// Stops and frees the line, if one runs. Runs on every teardown,
    /// including those of tunnels that never started it. Never called from
    /// the module's callback thread.
    static func stop() {
        lock.lock()
        let handle = current
        current = nil
        live = false
        lock.unlock()
        guard let handle else { return }
        handle.stop(timeoutMillis: stopTimeoutMillis)
        handle.free()
    }

    private static func onEvent(kind: Int32, detail: String, generation: Int, onEnded: @Sendable (String) -> Void) {
        switch kind {
        case ExtModule.Event.ready:
            OlcrtcEngine.note("ext: ready")
        case ExtModule.Event.refused:
            OlcrtcEngine.note("ext: refused: \(detail)")
        case ExtModule.Event.ended:
            OlcrtcEngine.note("ext: ended: \(detail)")
            let sentence = detail.isEmpty ? "the line has ended" : detail
            lock.lock()
            guard generation == self.generation, current != nil else {
                lock.unlock()
                return
            }
            if live {
                live = false
                lock.unlock()
                NetworkDiagnostics.record("external module: the line ended")
                onEnded(sentence)
            } else {
                // Before the start has finished: the start reports it.
                endedEarly = sentence
                lock.unlock()
            }
        default:
            break
        }
    }

    private static func levelName(_ level: Int32) -> String {
        switch level {
        case 0: return "error"
        case 1: return "warn"
        case 2: return "info"
        default: return "debug"
        }
    }

    private static func failure(_ reason: String) -> NSError {
        NSError(domain: "org.proofkit.tunnel", code: 12,
                userInfo: [NSLocalizedDescriptionKey: reason])
    }
}
