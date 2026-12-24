package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.delay
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * This machine's own ports, asked before a listener of the app's is started on one.
 *
 * 10808 and 10809 are the usual pair of other proxy programs too. With one of them running, a room's
 * start took its listener on 10808 for the room's own and then failed on 10809 with a bare
 * "Address already in use".
 */
internal object LoopbackPorts {
    private const val HOST = "127.0.0.1"
    private const val CONNECT_MS = 200
    private const val RELEASE_WAIT_MS = 1_500L
    private const val RELEASE_POLL_MS = 100L

    /**
     * Whether something listens on [port]. Asked by connecting: a bind is refused on a Mac for a
     * while after a listener has gone, when only its closed connections are left.
     */
    fun answers(port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(HOST, port), CONNECT_MS) }
    }.isSuccess

    /** A port nothing holds. */
    fun free(): Int = ServerSocket(0, 1, InetAddress.getByName(HOST)).use { it.localPort }

    /**
     * [preferred], unless another program answers there and goes on doing so for [releaseWaitMs]
     * (what the app itself has just stopped can take a moment to let go): then a free one, told to
     * [moved].
     */
    suspend fun orFree(preferred: Int, releaseWaitMs: Long = RELEASE_WAIT_MS, moved: (Int) -> Unit): Int {
        val deadline = System.nanoTime() + releaseWaitMs * 1_000_000
        while (answers(preferred)) {
            if (System.nanoTime() >= deadline) return free().also(moved)
            delay(RELEASE_POLL_MS)
        }
        return preferred
    }
}
