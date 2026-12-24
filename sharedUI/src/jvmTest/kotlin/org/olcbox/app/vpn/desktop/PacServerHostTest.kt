package org.olcbox.app.vpn.desktop

import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The PAC server answers a request that names it by its own address, and no other. */
class PacServerHostTest {
    private var server: PacServer? = null

    @AfterTest
    fun stop() {
        server?.stop()
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private class Answer(val status: Int, val body: String)

    private fun ask(port: Int, host: String?): Answer {
        Socket("127.0.0.1", port).use { socket ->
            val request = buildString {
                append("GET /proxy.pac HTTP/1.1\r\n")
                if (host != null) append("Host: $host\r\n")
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().write(request.toByteArray())
            socket.getOutputStream().flush()
            val text = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
            val status = text.lineSequence().first().split(" ")[1].toInt()
            return Answer(status, text.substringAfter("\r\n\r\n", ""))
        }
    }

    /** A Mac in the field: another proxy program held 10809, and the connect died with "Address already in use". */
    @Test
    fun aPortHeldByAnotherProgramMovesTheServerAndItsUrl() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { other ->
            val spare = freePort()
            val pac = PacServer(port = other.localPort, sparePort = spare).also { server = it }
            pac.start(socksPort = 45678)
            assertEquals("http://127.0.0.1:$spare/proxy.pac", pac.url)
            val answer = ask(spare, "127.0.0.1:$spare")
            assertEquals(200, answer.status)
            assertTrue("45678" in answer.body, answer.body)
        }
    }

    @Test
    fun bothPortsHeldIsSaidInWords() {
        val here = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, here).use { one ->
            ServerSocket(0, 1, here).use { two ->
                val refused = assertFailsWith<BindException> {
                    PacServer(port = one.localPort, sparePort = two.localPort).start()
                }
                assertTrue("held by other programs" in refused.message.orEmpty(), refused.message)
            }
        }
    }

    @Test
    fun onlyTheServersOwnAddressIsAnswered() {
        val port = freePort()
        val pac = PacServer(port = port).also { server = it }
        pac.start(socksUsername = "user", socksPassword = "secret")

        for (host in listOf("127.0.0.1:$port", "localhost:$port", "LocalHost:$port")) {
            val answer = ask(port, host)
            assertEquals(200, answer.status, host)
            assertTrue("FindProxyForURL" in answer.body, host)
        }
        for (host in listOf(
            "rebound.example.com:$port", "rebound.example.com", "127.0.0.1", "localhost", "127.0.0.1:${port + 1}",
            "evil.example:$port", "127.0.0.1.evil.example:$port", "[::1]:$port", ""
        )) {
            val answer = ask(port, host)
            assertEquals(403, answer.status, "Host: $host")
            assertEquals("", answer.body, "a refusal has no body ($host)")
        }
    }

    @Test
    fun theHostRuleIsExactlyTwoNames() {
        assertTrue(PacServer.hostAllowed("127.0.0.1:10809", 10809))
        assertTrue(PacServer.hostAllowed("localhost:10809", 10809))
        assertFalse(PacServer.hostAllowed(null, 10809))
        assertFalse(PacServer.hostAllowed("127.0.0.1:10809.evil.example", 10809))
        assertFalse(PacServer.hostAllowed("evil.example:10809", 10809))
    }
}
