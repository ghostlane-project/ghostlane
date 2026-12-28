package org.olcbox.app.vpn

import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class FlowOwnerTest {
    private fun spec(mode: String, proxy: Set<String> = emptySet(), bypass: Set<String> = emptySet()) =
        TunSpec(mode, proxy, bypass)

    private fun carries(
        owner: Int,
        protocol: Int = FlowOwner.TCP,
        port: Int = 443,
        allowList: Boolean = false,
        fromThisPhone: Boolean = true,
        strictPrivateDns: Boolean = false
    ) = FlowOwner.carries(owner, protocol, port, allowList, { fromThisPhone }, { strictPrivateDns })

    @Test
    fun nothingIsAskedWhenNoAppIsLeftOut() {
        val installed = { name: String -> name != "gone.example" }
        fun leaves(spec: TunSpec) = FlowOwner.leavesAppsOut(spec, "own.example", installed)
        assertFalse(leaves(spec("all_apps", bypass = setOf("a.example"))))
        assertFalse(leaves(spec("bypass_selected")))
        assertFalse(leaves(spec("bypass_selected", bypass = setOf("own.example", "gone.example", " "))))
        assertTrue(leaves(spec("bypass_selected", bypass = setOf("a.example"))))
        // Only the listed apps: every other app is left out.
        assertTrue(leaves(spec("proxy_selected", proxy = setOf("a.example"))))
        assertFalse(leaves(spec("something_else", bypass = setOf("a.example"))))
    }

    // Android names the owner only of a connection of an app the VPN carries.
    @Test
    fun aNamedOwnerIsCarriedWithoutAnotherQuestion() {
        assertTrue(FlowOwner.carries(10123, FlowOwner.TCP, 443, true, { fail("asked") }, { fail("asked") }))
        assertTrue(carries(0, protocol = FlowOwner.UDP))
    }

    @Test
    fun anOwnerAndroidDoesNotNameIsAnAppLeftOut() {
        assertFalse(carries(FlowOwner.UNKNOWN))
        assertFalse(carries(FlowOwner.UNKNOWN, protocol = FlowOwner.UDP))
        assertFalse(carries(FlowOwner.UNKNOWN, allowList = true))
    }

    @Test
    fun whatComesFromAnotherDeviceIsCarried() {
        assertTrue(carries(FlowOwner.UNKNOWN, fromThisPhone = false))
    }

    // Android's own DNS over TLS is no listed app's, so with "only these apps" its
    // owner is not named; without it a set private DNS would stop answering.
    @Test
    fun theSystemsPrivateDnsIsCarriedWithOnlyTheseApps() {
        assertTrue(carries(FlowOwner.UNKNOWN, port = 853, allowList = true, strictPrivateDns = true))
        assertFalse(carries(FlowOwner.UNKNOWN, port = 853, allowList = true))
        assertFalse(carries(FlowOwner.UNKNOWN, port = 853, strictPrivateDns = true))
        assertFalse(carries(FlowOwner.UNKNOWN, port = 443, allowList = true, strictPrivateDns = true))
        assertFalse(carries(FlowOwner.UNKNOWN, protocol = FlowOwner.UDP, port = 853, allowList = true, strictPrivateDns = true))
    }

    @Test
    fun aQuestionOfTheTunnelIsRead() {
        val raw = byteArrayOf(
            0x01, 0x02, 0x03, 0x04, 6, 4,
            10, 0, 88, 88, 0x9c.toByte(), 0x40,
            192.toByte(), 0, 2, 1, 0x01, 0xbb.toByte()
        )
        assertEquals(
            FlowQuestion(
                ticket = 0x01020304,
                protocol = FlowOwner.TCP,
                app = InetSocketAddress(InetAddress.getByName("10.0.88.88"), 40000),
                destination = InetSocketAddress(InetAddress.getByName("192.0.2.1"), 443)
            ),
            FlowOwner.question(raw)
        )
        assertNull(FlowOwner.question(raw.copyOf(raw.size - 1)))
        assertNull(FlowOwner.question(byteArrayOf(1, 2, 3)))
    }
}
