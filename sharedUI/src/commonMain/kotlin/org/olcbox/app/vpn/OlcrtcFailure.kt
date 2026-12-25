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
        "This room's server runs a different olcRTC protocol version. " +
            "Update the app, or ask the operator to update the server."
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
     * The line came up and nothing came back through it: what a server the network filters looks
     * like. The log keeps the engine's own words; the person needs the next step.
     */
    const val NOTHING_BACK = "This line does not carry traffic from your network. Try another one."

    /**
     * What is said of a failure nobody classified. The raw words are in the log, where each
     * platform writes them before it reports the failure; a person who reads no programmer's
     * English needs a next step and not the sentence.
     */
    const val GENERIC = "Could not connect. Try another server, or open Diagnostics for details."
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
        "iOS did not start the VPN. Connect again. If it repeats, delete the Ghostlane VPN " +
            "in the iPhone Settings and connect again."
    const val NOT_PREPARED =
        "Could not prepare the connection. Refresh the server list, or try another server."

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
