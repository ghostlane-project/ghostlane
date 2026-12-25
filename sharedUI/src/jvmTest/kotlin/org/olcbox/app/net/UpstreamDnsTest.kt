package org.olcbox.app.net

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

// The engine takes its resolvers as one string: the servers of the network
// the tunnel stands on first, in the order the platform lists them, and the
// public operators behind them for the networks where the carrier's servers
// stop answering. Some mobile networks answer only their own servers, which
// is how a room that worked on Wi-Fi came back "i/o timeout" on cellular
// (olcbox#16).
class UpstreamDnsTest {
    @Test
    fun theNetworksServersComeFirstAndThePublicOperatorsLast() {
        assertEquals(
            "10.0.0.1,10.0.0.2,77.88.8.8:53,9.9.9.9:53",
            UpstreamDns.list(listOf("10.0.0.1", "10.0.0.2"))
        )
    }

    @Test
    fun aLinkLocalServerKeepsItsZone() {
        assertEquals(
            "fe80::1%rmnet0,77.88.8.8:53,9.9.9.9:53",
            UpstreamDns.list(listOf("fe80::1%rmnet0"))
        )
    }

    @Test
    fun loopbackBlanksAndDuplicatesAreDropped() {
        assertEquals(
            "10.0.0.1,77.88.8.8:53,9.9.9.9:53",
            UpstreamDns.list(listOf("127.0.0.1", "", " 10.0.0.1 ", "::1", "10.0.0.1"))
        )
    }

    @Test
    fun noServersMeansThePublicOperatorsAlone() {
        assertEquals("77.88.8.8:53,9.9.9.9:53", UpstreamDns.list(emptyList()))
    }

    /** The iPhone's extension links no Kotlin and keeps its own copy of the list. */
    @Test
    fun theIphoneAsksTheSameOperators() {
        val swift = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "iosApp/PacketTunnel/OlcrtcEngine.swift") }
            .first { it.isFile }.readText()
        val list = Regex("""publicResolvers = \[(.*?)]""").find(swift)!!.groupValues[1]
        assertEquals(UpstreamDns.PUBLIC_OPERATORS, list.split(',').joinToString(",") { it.trim().trim('"') })
    }
}
