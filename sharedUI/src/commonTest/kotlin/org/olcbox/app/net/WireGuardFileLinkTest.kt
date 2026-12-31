package org.olcbox.app.net

import org.olcbox.app.data.datasource.ListReader
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** `amneziawg://` and its sisters with a whole `.conf` in base64, and a server written twice. */
@OptIn(ExperimentalEncodingApi::class)
class WireGuardFileLinkTest {
    private fun key(byte: Int) = Base64.encode(ByteArray(32) { byte.toByte() })

    private val conf = "[Interface]\nPrivateKey = ${key(1)}\nAddress = 10.8.0.2/32\nJc = 4\n" +
        "[Peer]\nPublicKey = ${key(2)}\nEndpoint = 198.51.100.7:51820\n"

    private val inBase64 = "amneziawg://" + Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        .encode(conf.encodeToByteArray())

    @Test fun oneLinkAddedByHandIsTheServerOfItsFile() {
        val server = assertNotNull(LinkParser.parse("$inBase64#My%20server")) as OutboundSpec.WireGuard
        assertNull(server.unsupported)
        assertEquals("My server", server.tag)
        assertEquals("198.51.100.7" to 51820, server.host to server.port)
        assertEquals(4, server.amnezia?.jc)
        val read = assertNotNull(ListReader.read(inBase64))
        assertEquals(listOf("198.51.100.7"), read.bundle.locations.map { it.location.name })
    }

    @Test fun serversThatCannotBeDialledAreNotTakenForOne() {
        val broken = "wireguard://short@198.51.100.7:1?publickey=x"
        val read = assertNotNull(ListReader.read("$broken#a\n$broken#b\n"))
        assertEquals(2, read.bundle.locations.size)
    }

    @Test fun aServerWrittenTwiceDoesNotCountAgainstTheLimit() {
        val lines = (1..1500).joinToString("") { n ->
            val line = "wireguard://${key(1).replace("=", "%3D")}@h$n.example:1?publickey=${key(2).replace("=", "%3D")}"
            "$line#a\n$line#b\n"
        }
        val read = assertNotNull(ListReader.read(lines, subscriptionUrl = "https://list.example/s"))
        assertEquals(1500, read.bundle.locations.size)
    }
}
