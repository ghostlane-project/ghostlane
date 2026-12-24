package org.olcbox.app.vpn.desktop

import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * A room's port when another program is there first. Its answer was read as the room's own, so the
 * system's proxy would have been pointed at that program.
 */
class LoopbackPortsTest {
    private fun listener() = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))

    @Test
    fun aPortNobodyHoldsIsKept() = runBlocking {
        val port = LoopbackPorts.free()
        var moved: Int? = null
        assertEquals(port, LoopbackPorts.orFree(port, releaseWaitMs = 300) { moved = it })
        assertNull(moved)
    }

    @Test
    fun aPortAnotherProgramHoldsIsLeftToIt() = runBlocking {
        listener().use { other ->
            assertTrue(LoopbackPorts.answers(other.localPort))
            var moved: Int? = null
            val port = LoopbackPorts.orFree(other.localPort, releaseWaitMs = 300) { moved = it }
            assertNotEquals(other.localPort, port)
            assertEquals(port, moved)
            assertFalse(LoopbackPorts.answers(port))
        }
    }

    @Test
    fun aListenerThatIsJustClosingIsWaitedFor() = runBlocking {
        val closing = listener()
        val port = closing.localPort
        thread {
            Thread.sleep(300)
            closing.close()
        }
        var moved: Int? = null
        assertEquals(port, LoopbackPorts.orFree(port, releaseWaitMs = 5_000) { moved = it })
        assertNull(moved)
    }
}
