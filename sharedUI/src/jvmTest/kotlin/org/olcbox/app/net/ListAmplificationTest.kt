package org.olcbox.app.net

import java.io.ByteArrayOutputStream
import java.util.zip.DeflaterOutputStream
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.olcbox.app.data.datasource.ListReader

/**
 * A few kilobytes of a list may hold megabytes: packed, or said once and
 * repeated for every server. JVM-only for the platform's zlib. The console's
 * tests of the same are in `cli/crates/gl-links`.
 */
@OptIn(ExperimentalEncodingApi::class)
class ListAmplificationTest {
    private val most = 8 shl 20

    private fun base64(bytes: ByteArray) = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)

    private fun key(byte: Int) = Base64.encode(ByteArray(32) { byte.toByte() })

    private fun text(value: String) = "\"" + value.replace("\n", "\\n") + "\""

    private fun packed(text: String): String {
        val out = ByteArrayOutputStream()
        out.write(ByteArray(4))
        DeflaterOutputStream(out).use { it.write(text.encodeToByteArray()) }
        return "vpn://" + base64(out.toByteArray())
    }

    /** A file of [peers] servers, each of whose links carries [said] characters of the interface's. */
    private fun file(list: Int, peers: Int, said: Int) = "[Interface]\nPrivateKey = ${key(1)}\nI1 = ${"a".repeat(said)}\n" +
        (1..peers).joinToString("") { "[Peer]\nPublicKey = ${key(2)}\nEndpoint = h$list-$it.example:1\n" }

    @Test fun whatTheKeysOfAListSayTogetherIsBounded() {
        val lines = (1..12).joinToString("\n") { packed(file(it, peers = 60, said = 60_000)) }
        val read = assertNotNull(ListReader.read("$lines\ntrojan://p@a.example:1#last"))
        val links = read.bundle.locations.map { it.rawLink.orEmpty() }
        assertTrue(links.sumOf { it.length } < most + 100, "${links.sumOf { it.length }} characters")
        assertTrue(links.size > 61, "more than the first key's are shown")
        assertEquals("trojan://p@a.example:1#last", links.last())
        assertEquals(0, read.refusedLines.damaged)
    }

    @Test fun whatTheKeysOfAListAreUnpackedToIsBounded() {
        val lines = "${packed("a".repeat(4_000_000))}\n".repeat(200)
        val read = assertNotNull(ListReader.read("${lines}trojan://p@a.example:1#last"))
        assertEquals(1, read.bundle.locations.size)
        // Those past the bound are not unpacked, so nothing is said of them.
        assertTrue(read.refusedLines.damaged < 12, "${read.refusedLines.damaged} keys were unpacked")
    }

    @Test fun aResolverIsNoLongerThanAnAddress() {
        val conf = "[Interface]\nPrivateKey = ${key(1)}\nDNS = \$PRIMARY_DNS, \$SECONDARY_DNS\n" +
            "[Peer]\nEndpoint = a.example:1\n" + "# \$PRIMARY_DNS\n".repeat(1000)
        fun of(dns: String) = WgQuick.linksOfKey(
            packed("{\"dns1\":\"$dns\",\"dns2\":\"1.0.0.1\",\"containers\":[{\"awg\":{\"last_config\":${text(conf)}}}]}")
        )
        assertTrue("dns=2001%3Adb8%3A%3A1%2C%201.0.0.1" in of("2001:db8::1")!!.single())
        val link = assertNotNull(of("1".repeat(60_000)), "a server with a resolver less").single()
        assertTrue("dns=%2C%201.0.0.1" in link, link)
    }

    @Test fun whatTheWaysOfAKeySayTogetherIsBounded() {
        val way = "{\"awg\":{\"last_config\":${text(file(1, peers = 500, said = 8000))}}}"
        val links = assertNotNull(WgQuick.linksOfKey(packed("{\"containers\":[${List(6) { way }.joinToString(",")}]}")))
        assertTrue(links.sumOf { it.length } <= most, "${links.sumOf { it.length }} characters")
        assertTrue(links.size > 500)
    }

    @Test fun aNameSaidOnceForManyServersIsNotRepeatedWithoutEnd() {
        val servers = (1..300).joinToString(",") {
            "{\"protocol\":\"trojan\",\"settings\":{\"address\":\"a.example\",\"port\":$it,\"password\":\"p\"}," +
                "\"streamSettings\":{\"security\":\"tls\"}}"
        }
        val links = assertNotNull(ServerConfigs.linksOf("{\"remarks\":\"${"n".repeat(100_000)}\",\"outbounds\":[$servers]}"))
        assertTrue(links.sumOf { it.length } <= most, "${links.sumOf { it.length }} characters")
        assertTrue(links.size > 50)
    }
}
