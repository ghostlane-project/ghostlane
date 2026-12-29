package org.olcbox.app.vpn

import org.olcbox.app.ui.features.home.NOTICES
import org.olcbox.app.vpn.OlcrtcFailure.TakenOver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OlcrtcFailureTest {

    @Test
    fun anOlderServerIsNamedAsSuch() {
        val raw = "olcRTC start failed: handshake: peer speaks an incompatible olcrtc protocol: read welcome: i/o timeout"
        assertEquals(OlcrtcFailure.PROTOCOL, OlcrtcFailure.describe(raw))
    }

    // This used to assert PROTOCOL, on the reasoning that a server too old to
    // read our records cannot answer. So are three other causes, and the engine
    // keeps ErrPeerSilent apart from its protocol errors on purpose.
    @Test
    fun aSilentPeerIsNotAnAccusationAboutVersions() {
        assertEquals(OlcrtcFailure.SILENT, OlcrtcFailure.describe("handshake: peer did not answer the handshake"))
        assertEquals(
            OlcrtcFailure.SILENT,
            OlcrtcFailure.describe(
                "olcRTC start failed: run public client: client: handshake: " +
                    "peer did not answer the handshake: handshake client: read welcome: handshake: read hdr: timeout"
            )
        )
    }

    @Test
    fun theEnginesOwnVersionErrorsMapToo() {
        assertEquals(OlcrtcFailure.PROTOCOL, OlcrtcFailure.describe("x: incompatible protocol version: server v2, client v3"))
        assertEquals(OlcrtcFailure.PROTOCOL, OlcrtcFailure.describe("handshake rejected: protocol version mismatch"))
    }

    @Test
    fun aWrongKeyAndAnEmptyRoomHaveTheirOwnLines() {
        assertEquals(OlcrtcFailure.KEY, OlcrtcFailure.describe("handshake: key does not match the peer: read welcome"))
        assertEquals(OlcrtcFailure.NO_PEER, OlcrtcFailure.describe("failed: handshake: no peer in room: read welcome"))
    }

    /**
     * What answered in the room did not prove it is the server the link names. The engine's words
     * (`ErrServerUnproven`, olc-wire's `Unproven`) end with why the wait for a better answer
     * ended, and that is not the reason.
     */
    @Test
    fun aServerThatIsNotTheLinksOneIsNamedAsSuch() {
        for (raw in listOf(
            "handshake: handshake client: the server did not prove itself: its welcome carries no proof",
            "failed: handshake: the server did not prove itself: its proof does not verify (read welcome: timed out)"
        )) assertEquals(OlcrtcFailure.NOT_THE_SERVER, OlcrtcFailure.describe(raw), raw)
    }

    /** The desktop's and Android's words for a line that came up and carried nothing. */
    @Test
    fun aLineThatCarriedNothingSaysWhatToDo() {
        for (raw in listOf(
            "Desktop proxy is up but no traffic reached the internet through it",
            "Desktop macOS TUN is up but no traffic reached the internet through it",
            "No traffic reached the internet through the tunnel"
        )) assertEquals(OlcrtcFailure.NOTHING_BACK, OlcrtcFailure.describe(raw))
    }

    /**
     * The engine's own words (ghostlane-engine, `escape.rs`), as a room's start ends with them and
     * as the log has them behind a line that carried nothing.
     */
    @Test
    fun aConnectionAnotherProgramTakesOverNamesTheFileToExcept() {
        val said = "another program on this computer takes over the connections of ghostlane-engine"
        for (raw in listOf(
            "olcRTC failed before desktop proxy was enabled: ended (failed): carrier: dial 192.0.2.1:443: " +
                "$said: The requested address is not valid in its context. (os error 10049)",
            "Desktop Windows TUN is up but no traffic reached the internet through it: $said"
        )) assertEquals(OlcrtcFailure.TAKEN_OVER, OlcrtcFailure.describe(raw), raw)
    }

    /** The two lines of the engine's log, as `escape.rs` writes them. */
    @Test
    fun theLogTellsConnectionsThatGoThroughAnotherProgramFromThoseThatDoNot() {
        val said = "ghostlane-engine: engine: another program on this computer takes over the connections of ghostlane-engine"
        assertEquals(TakenOver.GoesThrough, OlcrtcFailure.takenOver("$said: they go out through it"))
        assertEquals(
            TakenOver.Stuck,
            OlcrtcFailure.takenOver(
                "$said (an antivirus or a proxy program, for example): " +
                    "add C:\\Program Files\\Ghostlane Runtime\\ghostlane-engine.exe to its exceptions"
            )
        )
        assertNull(OlcrtcFailure.takenOver("ghostlane-engine: ready: socks on 127.0.0.1:10808"))
    }

    /** Only the log said it: named where a failure's own words give no reason, and only there. */
    @Test
    fun whatTheLogSaidOfAnotherProgramIsTheReasonWhereNoOtherIsKnown() {
        fun shown(raw: String, how: TakenOver) = OlcrtcFailure.describe(OlcrtcFailure.becauseTakenOver(raw, how))
        val silent = "Desktop Windows TUN is up but no traffic reached the internet through it"
        val certificate =
            "olcRTC failed before desktop proxy was enabled: ended (failed): carrier: invalid peer certificate: UnknownIssuer"
        assertEquals(OlcrtcFailure.TAKEN_OVER, shown(silent, TakenOver.Stuck))
        assertEquals(OlcrtcFailure.TAKEN_OVER, shown(certificate, TakenOver.Stuck))

        // They do go out through that program: a server that does not answer is not its fault,
        // a certificate that is not the server's is.
        assertEquals(OlcrtcFailure.NOTHING_BACK, shown(silent, TakenOver.GoesThrough))
        assertEquals(OlcrtcFailure.TAKEN_OVER, shown(certificate, TakenOver.GoesThrough))

        val nobody = "olcRTC failed before desktop proxy was enabled: no peer in room"
        for (how in TakenOver.entries) assertEquals(OlcrtcFailure.NO_PEER, shown(nobody, how))
    }

    @Test
    fun whatNobodyClassifiedIsSaidInOneSentenceAPersonCanActOn() {
        for (raw in listOf(
            "carrier auth failed",
            "core exited before desktop proxy was enabled",
            "olcRTC exited before SOCKS5 was ready",
            "packet tunnel start failed",
            "Desktop start failed"
        )) assertEquals(OlcrtcFailure.GENERIC, OlcrtcFailure.describe(raw), raw)
    }

    @Test
    fun theCommonFailuresOfTheAppHaveTheirOwnSentences() {
        fun assert(expected: String, vararg raws: String) {
            for (raw in raws) assertEquals(expected, OlcrtcFailure.describe(raw), raw)
        }
        assert(
            OlcrtcFailure.NO_NETWORK,
            "No physical interface", "No physical interface: ''",
            "PowerShell failed with code 1: \nNo physical IPv4 default route"
        )
        assert(OlcrtcFailure.TOO_SLOW, "olcRTC start timed out", "timed out waiting for the tunnel")
        assert(
            OlcrtcFailure.PORT_TAKEN,
            "port 10808 still answers to another process",
            "SOCKS port 10808 is still in use",
            "LAN port 192.168.1.2:1080 is already in use"
        )
        assert(OlcrtcFailure.NO_SERVER, "No active location")
        assert(OlcrtcFailure.ANDROID_NOT_ALLOWED, "VPN permission is missing")
        assert(OlcrtcFailure.STILL_CLOSING, "The previous tunnel has not stopped yet")
        assert(OlcrtcFailure.APP_INCOMPLETE, "tun2socks native libraries are unavailable")
        assert(OlcrtcFailure.IOS_NOT_ALLOWED, "no VPN configuration")
        assert(OlcrtcFailure.IOS_STOPPED, "the tunnel stopped right after starting")
        assert(OlcrtcFailure.IOS_NOT_STARTED, "the tunnel extension did not start — check the VPN profile in Settings")
        assert(OlcrtcFailure.NOT_PREPARED, "Could not prepare the packet tunnel configuration")
    }

    /** The iPhone puts the engine's log under the first line: a word in it says nothing about the failure. */
    @Test
    fun theTailOfAnEnginesLogDoesNotDecide() {
        assertEquals(
            OlcrtcFailure.GENERIC,
            OlcrtcFailure.describe("failed: core exited\nwarn: dial timed out")
        )
    }

    /** The app's own sentences are already for a person, the kill switch's among them. */
    @Test
    fun whatIsAlreadyASentenceForAPersonIsKept() {
        for (said in NOTICES.keys + "Cannot start Berlin: the app reads no link in it") {
            assertEquals(said, OlcrtcFailure.describe(said))
        }
    }
}
