package org.olcbox.app.vpn.desktop

import java.net.ServerSocket
import java.net.Socket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
