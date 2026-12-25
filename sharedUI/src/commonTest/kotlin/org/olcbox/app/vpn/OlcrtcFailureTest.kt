package org.olcbox.app.vpn

import org.olcbox.app.ui.features.home.NOTICES
import kotlin.test.Test
import kotlin.test.assertEquals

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

    /** The desktop's and Android's words for a line that came up and carried nothing. */
    @Test
    fun aLineThatCarriedNothingSaysWhatToDo() {
        for (raw in listOf(
            "Desktop proxy is up but no traffic reached the internet through it",
            "Desktop macOS TUN is up but no traffic reached the internet through it",
            "No traffic reached the internet through the tunnel"
        )) assertEquals(OlcrtcFailure.NOTHING_BACK, OlcrtcFailure.describe(raw))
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
