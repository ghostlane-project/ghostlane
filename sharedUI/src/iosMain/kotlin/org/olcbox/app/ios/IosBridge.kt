package org.olcbox.app.ios

import org.olcbox.app.vpn.NoticeAhead
import org.olcbox.app.vpn.NoticePermission

data class IosOlcRtcStartRequest(
    val carrierName: String,
    val transportName: String,
    val roomId: String,
    val clientId: String,
    val keyHex: String,
    val socksPort: Int,
    val socksUser: String,
    val socksPass: String,
    val vp8Fps: Int,
    val vp8BatchSize: Int,
    /**
     * The room's rules ([OlcrtcDirectRules]): what goes direct, what rides the
     * room and what is blocked, in order; empty when nothing leaves the room.
     * The engine dials a direct destination itself and resolves a direct name on
     * the network's resolver; there is no router in front of it on this platform
     * since hev took the tun (1.0.428).
     */
    val directRules: String = "",
    /**
     * The other rooms of the location's failover group (`##rooms`), the
     * primary excluded; the engine hops to them when the room it is in ends.
     */
    val failoverRooms: List<String> = emptyList(),
    /**
     * Where the room list came from, when it came from a subscription. The
     * extension re-reads it through the tunnel after every room handover,
     * because the app that owns the list is suspended for most of the
     * tunnel's life. A server-list URL is a credential: it goes into the App
     * Group beside the key, and nowhere else.
     */
    val subscriptionUrl: String? = null,
    /**
     * The build's crypt1 master key (base64), when [subscriptionUrl] answers with an
     * encrypted body ([org.olcbox.app.crypt.CryptCodec.listKeyFor]); null otherwise. The
     * extension's re-read of the list opens that body with it, as the app's own list
     * fetch does: the extension links no Kotlin, so it has no other way to the key.
     * Into the App Group beside [keyHex], and nowhere else.
     */
    val listKey: String? = null,
    /** The engine's DTLS ClientHello profile ([org.olcbox.app.net.OlcrtcDtls]). */
    val dtlsProfile: String = "off",
    /**
     * The room is a line of the build's external module
     * ([org.olcbox.app.vpn.olc.ExternalModule]): a provider the app does not
     * carry and the module does. The extension starts the module for it
     * instead of the olcRTC client, with [carrierName], [transportName],
     * [roomId] and [keyHex] passed on unread.
     */
    val externalModule: Boolean = false,
    /** The server key the location names; empty for none. */
    val serverKey: String = ""
)

data class IosOlcRtcCheckRequest(
    val carrierName: String,
    val transportName: String,
    val roomId: String,
    val clientId: String,
    val keyHex: String,
    val timeoutMillis: Long,
    val pingUrl: String,
    val vp8Fps: Int,
    val vp8BatchSize: Int,
    /** As [IosOlcRtcStartRequest.dtlsProfile]: a probe shakes hands the way the tunnel would. */
    val dtlsProfile: String = "off",
    /** The server key the location names; empty for none. */
    val serverKey: String = ""
)

data class IosBridgeResult(
    val success: Boolean,
    val message: String?
)

data class IosLongResult(
    val success: Boolean,
    val valueMillis: Long,
    val message: String?
)

interface IosLogWriter {
    fun writeLog(message: String)
}

/**
 * Why a text could not be had. A code and not a sentence: the sentence comes
 * from the shared strings, in the person's language.
 *
 * In capitals, because Swift takes its names from these: `CAMERA_OFF` is its
 * `.cameraOff`, where `CameraOff` would be `.cameraoff`.
 */
enum class IosTextProblem { CAMERA_OFF, CAMERA_UNAVAILABLE, FILE_UNREADABLE }

/** Answers once, with exactly one of the three. */
interface IosTextCallback {
    fun onSuccess(text: String)
    fun onError(problem: IosTextProblem)

    /** The person closed the picker or the scanner: there is nothing to say. */
    fun onCancelled()
}

/** Answers once: whether the phone lets the app show notices. */
interface IosNoticeCallback {
    fun onAnswer(permission: NoticePermission)
}

/** How saving or sharing a file ended. Answers once, with exactly one of the three. */
interface IosMessageCallback {
    fun onSuccess()
    fun onError()

    /** The person closed the sheet: there is nothing to say. */
    fun onCancelled()
}

/**
 * olcRTC in the app's own process: the room check and the probe, each one
 * room joined through the Rust core and left before the call returns
 * (SwiftOlcRtcManager). The tunnel's engine runs in the packet tunnel
 * extension ([IosPacketTunnelBridge]), never here, so there is nothing to
 * start and nothing that keeps running between calls.
 */
interface IosOlcRtcBridge {
    /** Where the engine's lines go, each with its newline; null takes the writer away. */
    fun setLogWriter(writer: IosLogWriter?)

    /** Ends nothing that outlives a call; kept for the manager's teardown. */
    fun stop()

    /**
     * The room joined, then the best of the HTTP requests to
     * [IosOlcRtcCheckRequest.pingUrl] through it, in ms.
     */
    fun ping(request: IosOlcRtcCheckRequest): IosLongResult

    /** The room joined and its SOCKS port up, in ms. */
    fun check(request: IosOlcRtcCheckRequest): IosLongResult
}

/**
 * What smart connect asks a line with: [coreConfig] is the `core.json` the
 * tunnel would be started from, with the probe's own [port] and login
 * ([org.olcbox.app.net.IosCore.probeConfig]).
 */
data class IosLineProbeRequest(
    val coreConfig: String,
    val port: Int,
    val username: String,
    val password: String,
    val timeoutMillis: Long
)

/** A probe that is running. */
interface IosLineProbe {
    /** Ends it early; it still answers, and nothing has to wait for that. */
    fun cancel()
}

/**
 * Whether a line gets through, asked with no tunnel up by a core of the
 * probe's own in the app's process (SwiftLineProbe). Probes may run side by
 * side, each on its own port.
 */
interface IosLineProbeBridge {
    /** A loopback port nothing listens on, or 0. */
    fun freePort(): Int

    /**
     * Starts the probe and answers through [callback]: whether the line passed,
     * and the reason when its core could not be started.
     */
    fun startProbe(request: IosLineProbeRequest, callback: IosBridgeCallback): IosLineProbe
}

/** How a command of Shortcuts or Siri ended, in a sentence for a person. */
data class IosCommandResult(
    val success: Boolean,
    /** The tunnel was taken down: the system is asked for that and has yet to finish it. */
    val stopped: Boolean,
    val message: String
)

/** Delivers the answer to a command, exactly once. */
interface IosCommandCallback {
    fun onCommandResult(result: IosCommandResult)
}

/** Delivers the answer to an asynchronous bridge call, exactly once. */
interface IosBridgeCallback {
    fun onResult(result: IosBridgeResult)
}

/**
 * Everything the extension needs to bring one location up: one file, which
 * decides the start (TunArrangement.decide). [coreConfig] is `core.json`, the
 * Rust core's config for a line of the core
 * ([org.olcbox.app.net.XrayConfig.buildIosCore]), and [olcrtc] the parameters
 * of an olcRTC room (`olcrtc.json`). Exactly one is set: what the app starts
 * is decided before the request is made ([org.olcbox.app.net.IosCore.start]),
 * and a line it can write neither for is refused in the app, naming the line,
 * with no request at all. Either engine listens on a loopback SOCKS port with
 * a login, and hev-socks5-tunnel owns the tun and forwards to it.
 *
 * The bridge writes the one file and removes the other, so a file from a
 * previous connection cannot start a second engine.
 */
data class IosPacketTunnelStartRequest(
    val coreConfig: String?,
    val olcrtc: IosOlcRtcStartRequest?,
    /**
     * `lines.json` ([org.olcbox.app.net.IosSpareLines]): the other servers the
     * extension may go on with, or null where a session stays on its own.
     */
    val spareLines: String? = null,
    /**
     * RoutingSettings.killSwitch as it stands at this start. The bridge writes
     * it into the VPN profile before it starts the tunnel (`includeAllNetworks`
     * and on-demand), and the extension reads the profile, so one value governs
     * both halves.
     */
    val killSwitch: Boolean = false,
    /**
     * A tunnel is wanted, and one that is up or on its way up is that tunnel:
     * the bridge starts one only when there is none. The app's own reconnect
     * asks like this. What it would start is what iOS, under the kill switch,
     * is already starting from the same files, and a tunnel that came back
     * while the request was being put together is not something to stop.
     * Anything else that starts a tunnel wants its files to be the ones that
     * run, and replaces what is running.
     */
    val onlyIfDown: Boolean = false,
    /**
     * `choices.json`: what the person chose in the groups that [coreConfig]
     * cannot say, group tag to member tag. The extension tells its core these
     * at every start of it, and writes there what is chosen while it runs.
     */
    val choices: String? = null,
) {
    init {
        require((coreConfig != null) != (olcrtc != null)) {
            "A packet tunnel start names one line: core.json or an olcRTC room"
        }
        require(coreConfig == null || coreConfig.isNotEmpty()) { "An empty core.json is no line" }
    }
}

/**
 * The room list of the running olcRTC location as the app knows it now, handed
 * to a live extension when a subscription refresh changed it, so the engine
 * learns the next room before the one it is in is retired.
 *
 * [carrierName] is the carrier the list is for, named as in
 * [IosOlcRtcStartRequest]. The extension drops a list whose carrier is not the
 * running engine's: one origin's Telemost, WB Stream and SaluteJazz locations
 * share a key, and a room of one carrier is no room to an engine of another.
 */
data class IosOlcRtcRoomsUpdate(
    val carrierName: String,
    val primaryRoom: String,
    val failoverRooms: List<String>,
    /** The server key of each room that names one. */
    val serverKeys: Map<String, String>
)

/** A session that went over to another server by itself, by the locations' storage ids (LineKeeper.swift). */
data class IosSessionMove(val fromStorageId: String, val toStorageId: String)

/**
 * Starting and stopping the packet tunnel extension, which only the app can ask
 * the system to launch. Every transport goes through it, olcRTC included.
 */
interface IosPacketTunnelBridge {
    /**
     * Answers through [callback] once the tunnel is up or has failed.
     *
     * Asynchronous because it cannot honestly be otherwise: the extension takes
     * seconds to settle, and the synchronous shape this replaces held a
     * coroutine thread on a semaphore for all of them — which the Swift runtime
     * reports as `unsafeForcedSync called from Swift Concurrent context`, and
     * which can deadlock the cooperative pool outright.
     */
    fun start(request: IosPacketTunnelStartRequest, callback: IosBridgeCallback)
    fun stop()
    fun isRunning(): Boolean

    /** The move of a running session the app has not been told of yet, told once; null when there is none. */
    fun takeSessionMove(): IosSessionMove?

    /**
     * Whether iOS brings the tunnel back by itself when it goes down: the VPN
     * profile, as the app last loaded it, has on-demand on, which is how the
     * kill switch is written into it. Not the app's own setting: the two part
     * for a tunnel started from the system's Settings after a Disconnect, and
     * after a save of the profile that failed.
     */
    fun restartsByItself(): Boolean

    /**
     * Whether the tunnel that is down was stopped by the VPN switch in Control
     * Centre, which works the profile without the app. Such a stop is the
     * person's own, like a Disconnect.
     */
    fun stoppedByControl(): Boolean

    /**
     * Hands a running olcRTC tunnel the current room list. Best effort: with
     * nothing running, or a tunnel on another transport, the message goes
     * nowhere, and the extension re-reads the list itself in any case.
     */
    fun updateOlcRtcRooms(update: IosOlcRtcRoomsUpdate)

    /**
     * Hands [message] to the running extension and answers once: the reply as
     * the result's message, or a failure where nothing runs or nothing was said.
     */
    fun askExtension(message: String, callback: IosBridgeCallback)

    /**
     * Puts [config], a core.json that differs from the running one in its rules alone, and the [rules] of
     * it beside that one; the extension takes both when it is told to. False when they could not be written.
     */
    fun handRules(config: String, rules: String): Boolean

    /**
     * Epoch milliseconds at which the system says the running tunnel was
     * established, or 0 when nothing is up.
     *
     * Read from the system rather than stamped when this process noticed, so it
     * survives the app being killed and relaunched over a live tunnel — which
     * on iOS is the ordinary case, not the exception.
     */
    fun connectedSinceEpochMs(): Long

    /**
     * Bytes the tunnel interface has carried, in and out.
     *
     * From the interface's own kernel counters rather than from the engine: the
     * tunnel is another process and libbox's command server is never started, so
     * there is nothing to ask. Both are 0 when no tunnel is up.
     */
    fun tunnelBytesIn(): Long
    fun tunnelBytesOut(): Long

    /**
     * Everything the tunnel's engines wrote about the last attempt, or empty.
     *
     * The failure shown on screen carries only a few lines — it sits under a
     * status pill on a phone. This is the whole of it, for the log the user can
     * share: when a connect fails, what came *before* the last line is usually
     * where the answer is.
     */
    fun engineLog(includeDetailedLogs: Boolean): String

    /**
     * Round trip to [host] by ICMP echo, in milliseconds, or -1.
     *
     * The only latency figure obtainable for a location the app is not
     * connected to: its core lives in the extension, which runs one location at
     * a time. This measures the path rather than the protocol, which is what
     * "ping" has always meant.
     */
    fun icmpLatencyMs(host: String, timeoutMillis: Long): Long
}

/** The core's converter of a list's sets (`xray_sets_convert`), which the app links and runs in its own process. */
interface IosSetsBridge {
    /** [request] is the call's JSON; answers once, off the main thread, whether the files were written. */
    fun convert(request: String, callback: IosBridgeCallback)
}

interface IosPlatformBridge {
    fun readClipboard(): String?
    fun writeClipboard(text: String)
    fun pickConfigText(callback: IosTextCallback)

    /**
     * Reads one QR code, or reports why it could not. Subscriptions are handed
     * out as QR codes, so this is the path a phone user expects — the others
     * (paste, file) assume the link already reached the device somehow.
     * [hint] and [cancelLabel] are the two texts of the scanner's screen.
     */
    fun scanQrCode(hint: String, cancelLabel: String, callback: IosTextCallback)

    /** An alert with a button that opens the app's page in the phone's Settings. */
    fun showSettingsMessage(message: String, settingsLabel: String, closeLabel: String)
    fun shareText(title: String, text: String)
    fun saveLogs(defaultName: String, content: String, callback: IosMessageCallback)
    fun shareLogs(defaultName: String, content: String, callback: IosMessageCallback)
    fun showMessage(message: String)

    /** Opens an https link in the system browser. */
    fun openUrl(url: String)

    /** Asks for a rating in the App Store; false when nothing can be shown now. */
    fun askForRating(): Boolean

    /** Whether the phone lets the app show notices. Asks nobody. */
    fun noticePermission(callback: IosNoticeCallback)

    /** The system's question whether the app may show notices, which it puts once in the app's life. */
    fun askForNotices(callback: IosNoticeCallback)

    /**
     * Makes [notices] all that the phone has of the app's to come. They are the
     * app's own words about the lists it holds, and the phone shows them by
     * itself: nothing is sent to it from anywhere.
     */
    fun planNotices(notices: List<NoticeAhead>)

    /** [hour] o'clock by the phone's clock, on the date so many days before the one [epochMs] falls on. */
    fun hourOfDate(epochMs: Long, daysBefore: Int, hour: Int): Long
}
