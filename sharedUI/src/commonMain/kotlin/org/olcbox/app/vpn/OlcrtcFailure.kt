package org.olcbox.app.vpn

import org.olcbox.app.ui.features.home.NOTICES

/**
 * The engine says what it saw; the user needs what to do. The engine's
 * sentinel texts are matched as substrings because they arrive wrapped
 * ("handshake: <sentinel>: read welcome: ...") and, on iOS, behind the
 * extension's "failed: " breadcrumb.
 */
object OlcrtcFailure {
    const val PROTOCOL =
        "This room's server runs a different olcRTC version. " +
            "Update the app, or ask your provider to update the server."
    const val KEY = "The key does not match this server. Import the link again."

    /**
     * A peer was there and never answered. That is all the engine claims, and
     * it is all this should claim.
     *
     * It used to say [PROTOCOL], on the reasoning that a server too old to read
     * our records cannot answer. True, and so are the alternatives: a server
     * that no longer holds our key, one that dropped us, or a path losing the
     * reply. Naming one of four and telling the user to update something sends
     * them after a fix that does nothing — as it did on a room whose media
     * track closed after 173 frames on a link that was timing out to TURN.
     *
     * The engine deliberately keeps [ErrPeerSilent] apart from its protocol
     * errors; this had put them back together.
     */
    const val SILENT = "This room's server did not answer. It may be offline, out of date, " +
        "or no longer hold your key. Try another room, or refresh the server list."
    /**
     * A server that no longer holds our key cannot answer at all, so the engine
     * reports a silent peer. The app knows better when the status probe has
     * already marked the key as gone.
     */
    const val KEY_GONE = "Your key for this room is no longer valid. Refresh the server list, then try again."
    const val NO_PEER = "Nobody is serving this room right now."

    /**
     * The link names its server's key, and what answered in the room could not prove it holds it:
     * a server set up anew since the list was fetched, or somebody else in its place. The app does
     * not know which, so it names neither.
     */
    const val NOT_THE_SERVER = "The server in this room is not the one from your link. " +
        "Refresh the server list, or try another server."

    /**
     * The line came up and nothing came back through it: what a server the network filters looks
     * like. The log keeps the engine's own words; the person needs the next step.
     */
    const val NOTHING_BACK = "This server does not work on your network. Try another one."

    /**
     * A program on Windows that takes other programs' connections over by turning them back to
     * itself. The tunnel mode holds the engine to the network card, and Windows refuses such a
     * connection; in proxy mode nothing is held, and it goes through.
     */
    const val TAKEN_OVER =
        "Another program on this PC takes over Ghostlane's connections, an antivirus for example. " +
            "Add ghostlane-engine.exe from Program Files\\Ghostlane Runtime to its exceptions, " +
            "or switch to Proxy in Settings."

    /**
     * What is said of a failure nobody classified. The raw words are in the log, where each
     * platform writes them before it reports the failure; a person who reads no programmer's
     * English needs a next step and not the sentence.
     */
    const val GENERIC = "Could not connect. Try another server, or open the log for details."
    const val NO_NETWORK = "No internet connection. Check your network and connect again."
    const val TOO_SLOW = "The server took too long to answer. Connect again, or try another server."
    const val PORT_TAKEN =
        "Another program is using what Ghostlane needs to connect. Close other VPN apps, then connect again."
    const val NO_SERVER = "No server is picked. Choose one from the list, then connect."

    /** Android's own consent is missing, or another VPN app has taken it. */
    const val ANDROID_NOT_ALLOWED = "Android did not allow the VPN. Press Connect again and choose OK."
    const val APPS_NOT_PICKED = "No apps are chosen for the VPN. Choose them in Split tunneling, then connect."
    const val APPS_GONE = "The chosen apps are no longer on this phone. Choose apps again in Split tunneling."
    const val STILL_CLOSING =
        "The last connection has not closed yet. Wait a moment and connect again. " +
            "If it repeats, close Ghostlane and open it."
    const val APP_INCOMPLETE = "A part of the app is missing. Install Ghostlane again."
    const val PROXY_ADDRESS =
        "In proxy mode the address must be 127.0.0.1. Change it in Settings, or use VPN mode."
    const val VPN_MODE_ONLY = "This server works only in VPN mode. Switch to VPN mode in Settings."

    /** What the iPhone's side of the app says ([describe] reads its words, it does not change them). */
    const val IOS_NOT_ALLOWED =
        "iOS did not let Ghostlane add a VPN. Press Connect again and choose Allow."
    const val IOS_STOPPED =
        "The connection stopped right after it started. Connect again, or try another server."
    const val IOS_NOT_STARTED =
        "iOS did not start the VPN. Connect again. If it repeats, delete the Ghostlane VPN in iPhone Settings."
    const val NOT_PREPARED =
        "Could not prepare the connection. Refresh the server list, or try another server."

    /** The causes that lie with this device or its settings, and with no server or its provider. */
    val OF_THIS_DEVICE = setOf(
        NO_NETWORK, NO_SERVER, PORT_TAKEN, TAKEN_OVER, STILL_CLOSING, APP_INCOMPLETE,
        ANDROID_NOT_ALLOWED, APPS_NOT_PICKED, APPS_GONE, PROXY_ADDRESS, VPN_MODE_ONLY,
        IOS_NOT_ALLOWED, IOS_NOT_STARTED,
        ADMIN_RIGHTS_REFUSED, ADMIN_RIGHTS_REFUSED_NO_PROXY, JAVA_OPTIONS_REFUSED, WINDOWS_HOLD_REFUSED,
    )

    /**
     * Only what the engine actually classified as a version problem: an
     * explicit version error, a rejection giving that reason, or records whose
     * magic belongs to another protocol. A silent peer is not one of these.
     */
    private val protocolMarkers = listOf(
        "peer speaks an incompatible olcrtc protocol",
        "incompatible protocol version",
        "protocol version mismatch"
    )

    /** How ghostlane-engine words [TAKEN_OVER], in a failed dial and in its log (`TAKEN_OVER` in `escape.rs`). */
    private const val TAKEN_OVER_MARKER = "another program on this computer takes over the connections of"

    /** What its log adds where they get out all the same (`escape.rs`). */
    private const val GOES_THROUGH_MARKER = "they go out through it"

    /** What becomes of the connections another program on the computer takes over. */
    enum class TakenOver {
        /** They go out through that program. */
        GoesThrough,

        /** They do not get out: what that program dials for them enters the tunnel again. */
        Stuck
    }

    /** What the engine says in [line], or in a failure's words, of a program that takes its connections over; null where it says nothing of one. */
    fun takenOver(line: String): TakenOver? = when {
        TAKEN_OVER_MARKER !in line -> null
        GOES_THROUGH_MARKER in line -> TakenOver.GoesThrough
        else -> TakenOver.Stuck
    }

    /**
     * A failure's raw words after the engine's log said [how] of a program that takes its
     * connections over. That program is named as the reason where the words name none and nothing
     * gets out past it. Where the connections do go out through it, a server that does not answer
     * is the server's own fault, and only a certificate that is not the server's is that
     * program's: an antivirus that reads what passes.
     */
    fun becauseTakenOver(raw: String, how: TakenOver): String = when (describe(raw)) {
        GENERIC, NOTHING_BACK ->
            if (how == TakenOver.Stuck || raw.contains("peer certificate", ignoreCase = true)) {
                "$raw: $TAKEN_OVER_MARKER ghostlane-engine"
            } else {
                raw
            }
        else -> raw
    }

    /**
     * The sentence shown for a failure's raw words. What comes out is a sentence the screen
     * can put into the person's language ([NOTICES]), or the app's own refusal that names the
     * line it could not start.
     */
    fun describe(raw: String): String {
        // Already one of the app's sentences (the kill switch's, a split tunneling list's): kept.
        if (raw in NOTICES) return raw
        // The tail of an engine's log follows the first line on the iPhone, and is no evidence.
        val first = raw.lineSequence().first()
        fun says(vararg words: String, text: String = first) = words.any { text.contains(it, ignoreCase = true) }
        return when {
            takenOver(raw) == TakenOver.Stuck -> TAKEN_OVER
            says("the server did not prove itself", text = raw) -> NOT_THE_SERVER
            protocolMarkers.any { raw.contains(it, ignoreCase = true) } -> PROTOCOL
            says("peer did not answer the handshake", text = raw) -> SILENT
            says("key does not match the peer", text = raw) -> KEY
            says("no peer in room", text = raw) -> NO_PEER
            says("no traffic reached the internet through", text = raw) -> NOTHING_BACK
            // What the app refuses before it starts anything: it names the line and why.
            raw.startsWith("Cannot start ") -> raw
            says("no physical ipv4 default route", "no physical interface", text = raw) -> NO_NETWORK
            says("no active location") -> NO_SERVER
            says("still answers to another process", "already in use", "is still in use") -> PORT_TAKEN
            says("timed out", "did not open in time", "did not say it served within") -> TOO_SLOW
            says("vpn permission is missing") -> ANDROID_NOT_ALLOWED
            says("previous tunnel has not stopped") -> STILL_CLOSING
            says("tun2socks native libraries are unavailable") -> APP_INCOMPLETE
            says("no vpn configuration") -> IOS_NOT_ALLOWED
            says("tunnel stopped right after starting") -> IOS_STOPPED
            says("tunnel extension did not start") -> IOS_NOT_STARTED
            says("could not prepare the packet tunnel", "invalid connection configuration") -> NOT_PREPARED
            else -> GENERIC
        }
    }
}
