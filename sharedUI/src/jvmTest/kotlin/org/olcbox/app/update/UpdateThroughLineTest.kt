package org.olcbox.app.update

import org.olcbox.app.data.repository.SubscriptionFetchProxy
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** With a session up, the update's files are asked for through the running line. */
class UpdateThroughLineTest {

    @Test
    fun theDownloadAsksTheProxyByName() {
        val asked = StringBuilder()
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { proxy ->
            val serving = thread {
                proxy.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    val output = socket.getOutputStream()
                    input.readByte()
                    repeat(input.readUnsignedByte()) { input.readByte() }
                    output.write(byteArrayOf(5, 0))
                    repeat(3) { input.readByte() }
                    if (input.readUnsignedByte() == 3) {
                        val name = ByteArray(input.readUnsignedByte()).also(input::readFully)
                        asked.append(name.decodeToString())
                    }
                    // Refused: what matters is that the request came here, unresolved.
                    output.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0))
                }
            }
            val transport = HttpUpdateTransport(
                allowStart = { true },
                proxy = SubscriptionFetchProxy("127.0.0.1", proxy.localPort)
            )

            val failed = runCatching { transport.open("http://releases.example.invalid/file") }.isFailure
            serving.join(10_000)

            assertTrue(failed)
        }
        assertEquals("releases.example.invalid", asked.toString())
    }
}
