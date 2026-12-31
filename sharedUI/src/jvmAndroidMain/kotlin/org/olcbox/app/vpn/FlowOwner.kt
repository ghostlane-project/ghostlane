package org.olcbox.app.vpn

import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer

/**
 * A new connection or UDP flow in the tun, as whoever reads it asks about it:
 * hev (olcbox_flow_gate.h) by a [ticket] to answer, the core (XrayTunFlow) by
 * a call that returns the answer.
 */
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

    private const val DNS_PORT = 53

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

    /**
     * Whether the flow asks the tun's own resolver for a name. The core is asked
     * about these as about any flow and answers them itself, as hev does without
     * asking: they are carried, whoever sends them.
     */
    fun isNameQuestion(question: FlowQuestion, resolver: String): Boolean =
        (question.protocol == TCP || question.protocol == UDP) &&
            question.destination.port == DNS_PORT &&
            question.destination.address == InetAddress.getByName(resolver)

    /** The core's admission of one flow: names go through, and the rest as [carried] says of its owner. */
    fun admits(question: FlowQuestion, resolver: String, carried: (FlowQuestion) -> Boolean): Boolean =
        isNameQuestion(question, resolver) || carried(question)

    /**
     * A question of the core's (XrayTunFlow): [family] 4 or 6, the addresses in
     * network order in the first 4 or 16 bytes. Null when it is not one.
     */
    fun question(
        protocol: Int,
        family: Int,
        sourcePort: Int,
        destinationPort: Int,
        source: ByteArray,
        destination: ByteArray
    ): FlowQuestion? {
        val length = when (family) {
            4 -> 4
            6 -> 16
            else -> return null
        }
        if (source.size < length || destination.size < length) return null
        fun address(bytes: ByteArray, port: Int) =
            InetSocketAddress(InetAddress.getByAddress(bytes.copyOf(length)), port and 0xFFFF)
        return FlowQuestion(0, protocol, address(source, sourcePort), address(destination, destinationPort))
    }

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
