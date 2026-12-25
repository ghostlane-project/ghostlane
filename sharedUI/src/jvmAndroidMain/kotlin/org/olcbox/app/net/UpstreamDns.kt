package org.olcbox.app.net

/**
 * The resolver list the olcRTC engine takes: the servers of the network the
 * tunnel stands on, in the platform's order, and [PUBLIC_OPERATORS] behind
 * them. The engine adds their IPv6 twins and the other operators (1.1.1.1,
 * 8.8.8.8) after them, and asks the host's resolver last. While the first
 * server answers it is asked alone; when it is silent or refuses, the others
 * are asked at once and the one that answers is kept.
 *
 * Some mobile networks answer only their own servers and meet every public
 * operator with silence, which is how a room that worked on Wi-Fi came back
 * "i/o timeout" on cellular (olcbox#16). The network's servers are what the
 * carrier's own apps resolve through, so they are what goes first.
 */
object UpstreamDns {
    /**
     * Who is asked first when the network's own servers fail, in this order.
     * These lookups leave from the person's own network, for the names that go
     * past the tunnel and for the meeting services' hosts. Yandex, as in
     * [org.olcbox.app.net.core.CoreDns.DIRECT_DNS_FALLBACK]: it is the one
     * most likely to answer on a Russian mobile network, where 1.1.1.1 and
     * 8.8.8.8 meet silence or somebody else's answer, and it answers
     * elsewhere too. The iPhone's extension keeps the same list
     * (`OlcrtcEngine.publicResolvers`).
     */
    const val PUBLIC_OPERATORS = "77.88.8.8:53,9.9.9.9:53"

    /**
     * [addresses] as the platform prints them — "10.0.0.1", "fe80::1%rmnet0" —
     * to the one string the engine parses. Blanks, loopback and repeats are
     * dropped; the order is kept.
     */
    fun list(addresses: List<String>): String {
        val servers = addresses
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isLoopback(it) }
            .distinct()
        return (servers + PUBLIC_OPERATORS).joinToString(",")
    }

    private fun isLoopback(address: String): Boolean =
        address.startsWith("127.") || address == "::1" || address.startsWith("::1%")
}
