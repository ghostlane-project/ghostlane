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
        strictPrivateDns: Boolean = false
    ) = FlowOwner.carries(owner, protocol, port, allowList) { strictPrivateDns }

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
        assertTrue(FlowOwner.carries(10123, FlowOwner.TCP, 443, true) { fail("asked") })
        assertTrue(carries(0, protocol = FlowOwner.UDP))
    }

    @Test
    fun anOwnerAndroidDoesNotNameIsAnAppLeftOut() {
        assertFalse(carries(FlowOwner.UNKNOWN))
        assertFalse(carries(FlowOwner.UNKNOWN, protocol = FlowOwner.UDP))
        assertFalse(carries(FlowOwner.UNKNOWN, allowList = true))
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

    private fun address(vararg bytes: Int) = ByteArray(16).also { out -> bytes.forEachIndexed { i, b -> out[i] = b.toByte() } }

    @Test
    fun theCoresQuestionIsReadInBothFamilies() {
        val v4 = FlowOwner.question(FlowOwner.UDP, 4, 40000, 53, address(10, 0, 88, 88), address(1, 1, 1, 1))
        assertEquals(
            FlowQuestion(
                ticket = 0,
                protocol = FlowOwner.UDP,
                app = InetSocketAddress(InetAddress.getByName("10.0.88.88"), 40000),
                destination = InetSocketAddress(InetAddress.getByName("1.1.1.1"), 53)
            ),
            v4
        )
        val v6 = FlowOwner.question(FlowOwner.TCP, 6, 65535, 443, address(0x20, 0x01, 0x0d, 0xb8), address(0x20, 0x01, 0x0d, 0xb8, 1))
        assertEquals(InetSocketAddress(InetAddress.getByName("2001:db8::"), 65535), v6?.app)
        assertEquals(InetSocketAddress(InetAddress.getByName("2001:db8:100::"), 443), v6?.destination)
        assertNull(FlowOwner.question(FlowOwner.TCP, 5, 1, 2, address(), address()))
        assertNull(FlowOwner.question(FlowOwner.TCP, 6, 1, 2, ByteArray(4), address()))
    }

    @Test
    fun aNameAskedOfTheTunsResolverIsCarriedWithoutAskingAndroid() {
        fun flow(protocol: Int, destination: String, port: Int) = FlowQuestion(
            0, protocol, InetSocketAddress("10.0.88.88", 40000), InetSocketAddress(InetAddress.getByName(destination), port)
        )
        var asked = 0
        fun admits(question: FlowQuestion) = FlowOwner.admits(question, "1.1.1.1") { asked++; false }

        assertTrue(admits(flow(FlowOwner.UDP, "1.1.1.1", 53)))
        assertTrue(admits(flow(FlowOwner.TCP, "1.1.1.1", 53)))
        assertEquals(0, asked)
        // Another resolver, another port, another protocol: Android is asked, and its answer stands.
        assertFalse(admits(flow(FlowOwner.UDP, "8.8.8.8", 53)))
        assertFalse(admits(flow(FlowOwner.TCP, "1.1.1.1", 853)))
        assertFalse(admits(flow(1, "1.1.1.1", 53)))
        assertEquals(3, asked)
        assertTrue(FlowOwner.admits(flow(FlowOwner.TCP, "192.0.2.1", 443), "1.1.1.1") { true })
    }
}
