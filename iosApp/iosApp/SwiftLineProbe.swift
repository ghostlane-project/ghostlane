import Foundation
import SharedUI
import XrayRust

/// Smart connect's question on the iPhone: whether a line gets through, asked
/// before any tunnel is started, with a core of the probe's own in this process.
///
/// The core is the extension's (ghostlane-core, which this app links for the
/// room check already), started from the core.json the app writes for the tunnel
/// with another loopback port and login (`IosCore.probeConfig`), a server named
/// by a hostname resolved as the extension resolves it (HostPin.swift). What is
/// asked through its port is `LineProbeClient.smartConnect`.
///
/// No socket is pinned to an interface, as the extension has to: it is asked
/// only with no tunnel up (`IosVpnManager.canProbeTransports`).
final class SwiftLineProbe: NSObject, @unchecked Sendable, IosLineProbeBridge {

    func freePort() -> Int32 {
        LineProbeClient.freePort().map { Int32($0) } ?? 0
    }

    /// Answers through `callback` once. A cancelled probe answers too, and
    /// lets go of its core as soon as it sees it was cancelled.
    func startProbe(request: IosLineProbeRequest, callback: IosBridgeCallback) -> IosLineProbe {
        let client = LineProbeClient(
            port: UInt16(clamping: request.port),
            user: request.username,
            password: request.password,
            timeout: TimeInterval(request.timeoutMillis) / 1000
        )
        let config = request.coreConfig
        let answer = LineProbeAnswer(callback)
        DispatchQueue.global(qos: .userInitiated).async {
            Self.run(client, config, answer)
        }
        return RunningLineProbe(client)
    }

    private static func run(_ client: LineProbeClient, _ written: String, _ answer: LineProbeAnswer) {
        let config: String
        switch HostPin.apply(
            to: written,
            lookup: { name in
                // The system's resolver, and the public ones where that one
                // does not know the server or keeps silent: the extension
                // asks the same way.
                let system: [@Sendable () -> [String]] = [{ LineProbeClient.addresses(of: name) }]
                let others: [@Sendable () -> [String]] = DirectResolver.publicResolvers.map { server in
                    { HostPin.lookup(name, server: server, pin: { _ in true }) }
                }
                return HostPin.firstToKnow(system + others, routes: { HostPin.routes($0, pin: { _ in true }) })
            },
            routes: { HostPin.routes($0, pin: { _ in true }) }
        ) {
        case .unchanged: config = written
        case .pinned(let pinned, _): config = pinned
        case .refused(let why): return answer.give(false, why)
        }
        // The resolver may have taken the whole of the time.
        guard !client.over else { return answer.give(false, nil) }

        var error: OpaquePointer?
        guard let core = xray_core_new(&error) else { return answer.give(false, reason(error)) }
        defer { xray_core_free(core) }
        guard config.withCString({ xray_core_load_config_json(core, $0, &error) }) == XRAY_STATUS_OK,
              xray_core_start(core, &error) == XRAY_STATUS_OK
        else { return answer.give(false, reason(error)) }
        // Answered before the core is stopped: a tunnel is waiting for it.
        answer.give(client.passes(LineProbeClient.smartConnect), nil)
        if xray_core_stop(core, &error) != XRAY_STATUS_OK { _ = reason(error) }
    }

    /// The core's words for what went wrong, and the error let go.
    private static func reason(_ error: OpaquePointer?) -> String {
        guard let error else { return "the core gave no reason" }
        defer { xray_error_free(error) }
        return xray_error_message(error).map { String(cString: $0) } ?? "the core gave no reason"
    }
}

/// Carries the answer to the thread the probe runs on.
private struct LineProbeAnswer: @unchecked Sendable {
    private let callback: IosBridgeCallback

    init(_ callback: IosBridgeCallback) { self.callback = callback }

    func give(_ through: Bool, _ why: String?) {
        callback.onResult(result: IosBridgeResult(success: through, message: why))
    }
}

private final class RunningLineProbe: NSObject, IosLineProbe {
    private let client: LineProbeClient

    init(_ client: LineProbeClient) { self.client = client }

    func cancel() { client.cancel() }
}
