package org.olcbox.app.vpn

import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer

/** A new connection or UDP flow in the tun, as the tunnel program asks about it (olcbox_flow_gate.h). */
data class FlowQuestion(
    val ticket: Int,
    val protocol: Int,
    val app: InetSocketAddress,
    val destination: InetSocketAddress
)

/**
 * Which new flows of the tun are carried when the person left apps out of the VPN.
 *
 * Android keeps an app left out off the VPN's routes, but such an app can tie a
 * socket to the tun and send into it all the same. So the tunnel asks whose each
 * new flow is. Android answers a VPN only about the apps it carries
 * (ConnectivityService.getConnectionOwnerUid): the owner of a left-out app's
 * connection is UNKNOWN to it, never its uid. A flow is therefore carried when
 * its owner is named, and an unnamed one is refused. Shared uids, other profiles
 * and the own app follow from that, as Android applied the lists. What a hotspot
 * sends into the VPN arrives under the tun's own address and has no owner either.
 *
 * Limits: a TCP socket tied to the tun by name is named for no one; a UDP owner
 * may be found by its port alone; a socket closed as soon as it has written has
 * no owner left to name; with a private DNS set, port 853 is open to any app.
 */
object FlowOwner {
    const val TCP = 6
    const val UDP = 17

    /** Process.INVALID_UID. */
    const val UNKNOWN = -1

    private const val DNS_OVER_TLS_PORT = 853

    /** Whether an interface built with [spec] leaves any app out; this app itself does not count. */
    fun leavesAppsOut(spec: TunSpec, ownPackage: String, isInstalled: (String) -> Boolean): Boolean =
        when (spec.splitMode) {
            "proxy_selected" -> true
            "bypass_selected" -> spec.bypassApps.any { it.isNotBlank() && it != ownPackage && isInstalled(it) }
            else -> false
        }

    /**
     * [allowList]: only the listed apps use the VPN. [strictPrivateDns]: the
     * person set a private DNS server, which Android asks itself over TLS and, with only the
     * listed apps in, as nobody the VPN is told about.
     */
    fun carries(
        owner: Int,
        protocol: Int,
        destinationPort: Int,
        allowList: Boolean,
        strictPrivateDns: () -> Boolean
    ): Boolean =
        owner != UNKNOWN ||
            (allowList && protocol == TCP && destinationPort == DNS_OVER_TLS_PORT && strictPrivateDns())

    /** A question as olcbox_flow_gate.c writes it; null when it is not whole. */
    fun question(raw: ByteArray): FlowQuestion? {
        val bytes = ByteBuffer.wrap(raw)
        if (bytes.remaining() < 6) return null
        val ticket = bytes.int
        val protocol = bytes.get().toInt()
        val length = bytes.get().toInt()
        if ((length != 4 && length != 16) || bytes.remaining() != 2 * (length + 2)) return null
        fun address(): InetSocketAddress {
            val ip = ByteArray(length).also { bytes.get(it) }
            return InetSocketAddress(InetAddress.getByAddress(ip), bytes.short.toInt() and 0xFFFF)
        }
        val app = address()
        return FlowQuestion(ticket, protocol, app, address())
    }
}
