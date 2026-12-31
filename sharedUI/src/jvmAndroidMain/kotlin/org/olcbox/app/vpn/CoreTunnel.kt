package org.olcbox.app.vpn

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.LocationKind

/**
 * Who reads the Android tun. A line of the core serves it itself
 * (`xray_core_serve_tunnel`), with nothing between the packets and the line;
 * hev-socks5-tunnel reads it in front of a room and of the external module,
 * which are no lines of the core. The interface's packet size follows the
 * reader, so a session that goes from one kind to the other needs a new
 * interface ([TunSpec.mtu], [TunnelSession.needsHandover]).
 */
object CoreTunnel {
    /** The interface a core serves: large packets, so fewer of them. */
    const val MTU = 9000

    /** The interface hev reads. */
    const val HEV_MTU = 1500

    /**
     * The resolver the interface announces, whoever reads it: hev and the core
     * both answer what comes to it at port 53 themselves.
     */
    const val RESOLVER = HevTunnelConfig.MAPDNS_ADDRESS

    /**
     * Whether a session on [location] is to have its tun served by the core. Said
     * ahead of the start, where an interface goes up before the line; once a
     * transport runs, the session says it of what runs.
     */
    fun serves(tunMode: Boolean, location: LocationConfig): Boolean =
        tunMode && location.kind != LocationKind.Olcrtc

    fun mtu(coreServes: Boolean): Int = if (coreServes) MTU else HEV_MTU

    /**
     * The core's counters in the order hev's are read: packets and bytes the apps
     * sent, then what they were sent. The core counts no packets on that way, so
     * its bytes stand for both: the stall watch asks only whether anything came.
     */
    fun stats(packets: Long, sentBytes: Long, receivedBytes: Long): LongArray =
        longArrayOf(packets, sentBytes, receivedBytes, receivedBytes)
}

/**
 * Which interface the running core has been handed. Handing it one ends the
 * connections of the one before, so the same interface is not handed twice; a
 * core that started anew has none.
 */
class CoreHandover {
    private var held: Any? = null

    /** Whether the running core still has to be handed [tun]. */
    @Synchronized
    fun isDue(tun: Any): Boolean = held !== tun

    @Synchronized
    fun handed(tun: Any) {
        held = tun
    }

    /** The core stopped, or another started. */
    @Synchronized
    fun coreChanged() {
        held = null
    }
}
