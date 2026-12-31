package org.olcbox.app.net.core

import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.Routing
import org.olcbox.app.net.RoutingDefaults
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.XrayConfig

/** How the core answers names: the `dns` object and the `dns` outbound. */
object CoreDns {
    /**
     * The fake addresses the core hands out for names bound for the tunnel:
     * RFC 2544's benchmarking block, which nothing on the internet answers
     * from, and the range sing-box's shapes hand out. IPv4 only: a question
     * for an IPv6 address gets no record ([addDnsOutbound]).
     */
    const val FAKE_IP_POOL = "198.18.0.0/15"

    /**
     * What is written where the direct resolver goes on iOS; the extension
     * replaces it with the network's own before starting the core
     * (`DirectResolver.substitute`). TEST-NET-2, so an unreplaced placeholder
     * can only fail loudly, never resolve.
     */
    const val DIRECT_DNS_PLACEHOLDER = "198.51.100.53"

    /**
     * Yandex DNS. What "direct" resolution uses when the platform offered no
     * resolver the core can be given. Russian because the mode is: it is the
     * resolver most likely to answer on a Russian mobile network that meets
     * 1.1.1.1 with silence, and it answers everywhere else too.
     */
    const val DIRECT_DNS_FALLBACK = "77.88.8.8"

    /** The resolver tag whose queries go straight out. */
    internal const val DNS_DIRECT = "dns-direct"

    /** DNS type HTTPS (RFC 9460), refused as sing-box's iOS shape refuses it. */
    internal const val QTYPE_HTTPS = 65

    /** REFUSED: what sing-box's DNS `reject` answers, and a client reads as "no such record". */
    internal const val RCODE_REFUSED = 5

    /**
     * Every query type but A (1), AAAA (28) and HTTPS (65): what the `dns`
     * outbound's forward rule sends through the line. Type 0 is left out too
     * and gets the outbound's empty answer.
     */
    internal const val QTYPES_FORWARDED = "2-27,29-64,66-65535"

    /** The core takes the one asked first and up to seven behind it: two of the network's own, and [RoutingDefaults.PUBLIC_DNS]. */
    private const val OWN_RESOLVERS = 2

    /**
     * The core's own two ends of a tun. It refuses either as a resolver, and
     * the config with it. A machine names one when another VPN client of the
     * same habit (a Clash, a Surge) is its network.
     */
    private val CORES_OWN = setOf("198.18.0.1", "198.18.0.2")

    /**
     * Where names bound direct are asked, the first alone while it answers:
     * the network's own resolvers, then the public ones. On iOS the first two
     * are placeholders, which the extension replaces with the network's own
     * before the core starts (`DirectResolver.substitute`, every quoted
     * occurrence). An explicit list elsewhere, without what the core's parser
     * refuses: a zoned link-local address, and one of [CORES_OWN].
     */
    internal fun directResolvers(direct: DirectDns): List<String> {
        val own = when (direct) {
            DirectDns.Placeholder -> listOf(DIRECT_DNS_PLACEHOLDER, RoutingDefaults.DIRECT_DNS_SECOND_PLACEHOLDER)
            is DirectDns.Servers -> direct.own.filterNot { it in CORES_OWN }.take(OWN_RESOLVERS)
            DirectDns.System -> throw IllegalArgumentException("the Rust core cannot name the system resolver: give it an address")
        }
        return (own + RoutingDefaults.PUBLIC_DNS).distinct()
    }

    /**
     * A core that answers names and carries nothing else: a loopback port of
     * the system's choosing that demands [login], and behind it the `dns`
     * outbound, which asks [servers] by datagram, the first alone while it
     * answers. How the desktop asks for a server's name beside its own tunnel.
     */
    internal fun asker(servers: List<String>, login: SocksLogin): String = buildJsonObject {
        putJsonArray("inbounds") {
            addJsonObject {
                put("tag", CoreInbound.TAG); put("protocol", "socks")
                put("listen", CoreInbound.LOOPBACK); put("port", 0)
                putJsonObject("settings") {
                    put("auth", "password")
                    putJsonArray("accounts") {
                        addJsonObject { put("user", login.username); put("pass", login.password) }
                    }
                }
            }
        }
        putJsonArray("outbounds") {
            addJsonObject {
                put("tag", "dns-out"); put("protocol", "dns")
                putJsonObject("settings") {
                    put("rewriteNetwork", "udp")
                    put("rewriteAddress", servers.first()); put("rewritePort", 53)
                    putJsonArray("rewriteFallbacks") { servers.drop(1).forEach { add(it) } }
                    putJsonArray("rules") { addJsonObject { put("action", "direct") } }
                }
            }
        }
    }.toString()
}

/**
 * Fake addresses for every name bound for the tunnel, IPv4 only as in
 * sing-box's iOS shape. Under the bypass one resolver, `dns-direct`, which
 * only names the direct side resolves: a Russian name handed to `direct`
 * after a sniff (sing-box's `default_domain_resolver`). Its own queries
 * are routed by its tag to the `dns` outbound, which asks them straight out
 * of whichever resolver answers ([addDnsOutbound]).
 */
internal fun JsonObjectBuilder.putDns(directResolver: String?) {
    putJsonObject("dns") {
        put("queryStrategy", "UseIPv4")
        putJsonObject("fakeIp") {
            put("enabled", true)
            put("ipv4Pool", CoreDns.FAKE_IP_POOL)
        }
        if (directResolver != null) {
            putJsonArray("servers") {
                addJsonObject {
                    put("tag", CoreDns.DNS_DIRECT)
                    put("address", directResolver); put("port", 53)
                }
            }
        }
    }
}

/**
 * Answers every query the routing sends here. An A query gets a
 * fake address and an AAAA none, as sing-box's `fakeip` server answers
 * them; HTTPS is refused, as sing-box's iOS shape refuses it. Every other
 * type (SRV, TXT, MX, PTR, SVCB…) is forwarded unchanged through the line
 * to the resolver the Go engines ask there, [XrayConfig.REMOTE_DNS_SERVER],
 * as sing-box's `dns-remote` answers it: the `forward` rule, which only
 * xray-rust has (Go's Xray refuses the action, so no Go config carries it).
 * Under the bypass a name on the region's lists is first asked of the
 * network's own resolver, every type, as sing-box sends those names to
 * `dns-direct`. The first rule that matches wins, so the forward rule is
 * last. [directResolvers] ([CoreDns.directResolvers]) are who such a name is
 * asked of, none when nothing goes direct: the core asks the first alone while
 * it answers, and the others at once when it refuses, fails or keeps silent
 * (`rewriteFallbacks`, which only xray-rust has).
 */
internal fun JsonArrayBuilder.addDnsOutbound(directResolvers: List<String>, plan: RulePlan?) {
    addJsonObject {
        put("tag", "dns-out"); put("protocol", "dns")
        putJsonObject("settings") {
            if (directResolvers.isNotEmpty()) {
                // Where a `direct` rule forwards a query; unset, it would
                // go back to the tun's resolver, which is this outbound.
                put("rewriteAddress", directResolvers.first())
                put("rewritePort", 53)
                putJsonArray("rewriteFallbacks") { directResolvers.drop(1).forEach { add(it) } }
            }
            putJsonArray("rules") {
                if (plan != null) {
                    // The user's own rules ahead of the region's: a direct name is asked of the
                    // network, every type; a tunnel name is answered as every name the lists
                    // leave to the tunnel, even when the region's list holds it: a fake A (AAAA
                    // empty) and every other type through the line, nothing asked of the
                    // network. (`hijack` answers A and AAAA only and returns its rCode for the
                    // rest, so the forward comes first; HTTPS stays refused, as for every name.)
                    // Under Global no tunnel rule: unclaimed names are the tunnel's already.
                    names("direct", plan.directNames)
                    if (plan.policy != Routing.Policy.Tunnel && plan.tunnelNames.isNotEmpty()) {
                        addJsonObject {
                            put("action", "forward")
                            put("qType", CoreDns.QTYPES_FORWARDED)
                            putJsonArray("domain") { plan.tunnelNames.forEach { add(it) } }
                            put("address", XrayConfig.REMOTE_DNS_SERVER); put("port", 53)
                            put("outboundTag", CoreConfig.LINE)
                        }
                        names("hijack", plan.tunnelNames, CoreDns.RCODE_REFUSED)
                    }
                    plan.lists?.let { names("direct", it.domains) }
                }
                addJsonObject {
                    put("action", "return")
                    put("qType", CoreDns.QTYPE_HTTPS)
                    put("rCode", CoreDns.RCODE_REFUSED)
                }
                addJsonObject {
                    put("action", "forward")
                    put("qType", CoreDns.QTYPES_FORWARDED)
                    put("address", XrayConfig.REMOTE_DNS_SERVER); put("port", 53)
                    put("outboundTag", CoreConfig.LINE)
                }
            }
        }
    }
}

/** A dns-out rule for [domains]; none for an empty list, which would be no condition and match every name. */
private fun JsonArrayBuilder.names(action: String, domains: List<String>, rCode: Int? = null) {
    if (domains.isEmpty()) return
    addJsonObject {
        put("action", action)
        putJsonArray("domain") { domains.forEach { add(it) } }
        if (rCode != null) put("rCode", rCode)
    }
}
