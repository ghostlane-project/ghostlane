package org.olcbox.app.net

import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings

/**
 * What sing-box does with a connection: everything through the tunnel, or a
 * regional split where matching destinations use the physical network.
 *
 * A builder-level model, deliberately separate from the persisted setting
 * ([org.olcbox.app.data.model.RoutingMode]): the setting is one word, this is
 * what the platform resolved that word into — where it put the rule-set files
 * and which resolver "direct" traffic may use.
 */
sealed interface Routing {
    /** Everything through the tunnel: the shape every builder emitted before routing existed. */
    data object Global : Routing

    /** What the bundled lists mean under a rule-based routing. */
    sealed interface Policy {
        /** No list: everything rides the tunnel but the user's own direct rules. */
        data object Tunnel : Policy

        /** [region]'s lists and the local network go straight out; the rest rides the tunnel. */
        data class Bypass(val region: String) : Policy

        /**
         * The inverse: only the blocked-in-Russia lists ([RuleSets.blocked]) and the
         * user's own tunnel rules ride the tunnel; everything else goes straight out.
         */
        data object BlockedOnly : Policy
    }

    sealed interface RuleBased : Routing {
        val ruleSetDir: String
        val directDns: DirectDns
        val policy: Policy
        val custom: CustomRules

        /**
         * Programs whose traffic leaves outside the line, as absolute paths (a path ending in a
         * separator is every program under that folder). Only the Windows tunnel writes any:
         * the engine finds the program of a flow there. Empty everywhere else, and then
         * nothing of it is written.
         */
        val outsideApps: List<String>

        /** What the list in use adds beyond a policy and plain rules: its sets, and what it blocks. */
        val listed: ListedSets? get() = null
    }

    /** The original iOS routing shape, kept stable for its Xray and olcRTC paths. */
    data class BypassRussia(
        override val ruleSetDir: String,
        override val directDns: DirectDns
    ) : RuleBased {
        override val policy: Policy = Policy.Bypass("ru")
        override val custom: CustomRules = CustomRules.NONE
        override val outsideApps: List<String> = emptyList()
    }

    /**
     * Android and desktop: [policy]'s lists, with the user's own rules ([custom])
     * ahead of them. Name resolution follows the traffic: a name bound for the
     * tunnel is resolved through it.
     *
     * [ruleSetDir] holds the files in [RuleSets]. Absolute where the app knows
     * the path (Android); relative to the core's working directory where only
     * the extension does (iOS, [RuleSets.IOS_RELATIVE_DIR]).
     */
    data class Rules(
        override val ruleSetDir: String,
        override val directDns: DirectDns,
        override val policy: Policy,
        override val custom: CustomRules = CustomRules.NONE,
        override val outsideApps: List<String> = emptyList(),
        override val listed: ListedSets? = null
    ) : RuleBased {
        /** A bypass region and nothing of the user's: what every caller built before custom rules. */
        constructor(ruleSetDir: String, directDns: DirectDns, region: String) :
            this(ruleSetDir, directDns, Policy.Bypass(region))
    }
}

/**
 * The user's own rules, parsed: [direct] goes straight out and [tunnel] rides the
 * tunnel, whatever the policy's lists say. An entry is in one of them only.
 */
data class CustomRules(val direct: List<RoutingRule>, val tunnel: List<RoutingRule>) {
    val isEmpty: Boolean get() = direct.isEmpty() && tunnel.isEmpty()

    companion object {
        val NONE = CustomRules(emptyList(), emptyList())

        /** From the stored texts; the tunnel list wins an entry both claim, as the screen does. */
        fun of(direct: List<String>, tunnel: List<String>): CustomRules {
            val tunnelRules = RoutingRule.parseAll(tunnel)
            return CustomRules(RoutingRule.parseAll(direct) - tunnelRules.toSet(), tunnelRules)
        }
    }
}

internal val List<RoutingRule>.domains: List<String> get() = filterIsInstance<RoutingRule.Domain>().map { it.name }
internal val List<RoutingRule>.cidrs: List<String> get() = filterIsInstance<RoutingRule.Cidr>().map { it.prefix }

/**
 * The resolver for names that go direct. It must not be the tunnel: the whole
 * point of resolving `sberbank.ru` here is that neither the query nor the
 * connection that follows it leaves through the exit.
 */
sealed interface DirectDns {
    /**
     * The operating system's resolver. Only where the core reaches it without
     * looping through its own tun — desktop. Inside an iOS tunnel the system
     * resolver *is* the tun, and sing-box's darwin `local` transport falls back
     * to exactly that once a tun inbound exists.
     */
    data object System : DirectDns

    /**
     * Explicit resolver addresses as the platform lists them — IP literals,
     * with or without a `%zone`. [own] are those of the network, IPv4 first,
     * then global IPv6; [pick] is the first of them, else a link-local IPv6
     * that still carries its zone — the router on an IPv6-only Wi-Fi
     * advertises exactly that — else the public fallback.
     */
    data class Servers(val addresses: List<String>) : DirectDns {
        private val hosts = addresses.map { it.trim() }
            .filter { it.isNotEmpty() && !isLoopback(it.substringBefore('%')) }

        /** The network's own servers that need no zone, the one to ask first at the head. */
        val own: List<String>
            get() = hosts.map { it.substringBefore('%') }.distinct().let { bare ->
                bare.filter { isIPv4(it) } + bare.filter { ':' in it && !isLinkLocal(it) }
            }

        fun pick(): String = own.firstOrNull()
            ?: hosts.firstOrNull { isLinkLocal(it.substringBefore('%')) && '%' in it }
            ?: RoutingDefaults.DIRECT_DNS_FALLBACK

        private fun isIPv4(host: String): Boolean =
            host.split('.').let { parts -> parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 } }

        private fun isLinkLocal(host: String): Boolean = host.startsWith("fe80:", ignoreCase = true)

        private fun isLoopback(host: String): Boolean = host.startsWith("127.") || host == "::1"
    }

    /**
     * iOS. The extension learns the network's resolver only after the config
     * has been written — it reads it just before the tunnel's settings replace
     * the system resolver with our own tun — so the builder emits
     * [RoutingDefaults.DIRECT_DNS_PLACEHOLDER] and
     * [RoutingDefaults.DIRECT_DNS_SECOND_PLACEHOLDER] and the extension
     * replaces them.
     */
    data object Placeholder : DirectDns
}

/** The policy [RoutingMode] asks of a rule-based routing; Global's is Tunnel (only the user's rules). */
fun RoutingMode.policy(): Routing.Policy = when (this) {
    RoutingMode.Global -> Routing.Policy.Tunnel
    RoutingMode.BlockedOnly -> Routing.Policy.BlockedOnly
    else -> Routing.Policy.Bypass(requireNotNull(region))
}

/** These settings as the builders take them: rules in [ruleSetDir], names direct through [directDns]. */
fun RoutingSettings.toRules(ruleSetDir: String, directDns: DirectDns): Routing.Rules =
    Routing.Rules(
        ruleSetDir = ruleSetDir,
        directDns = directDns,
        policy = mode.policy(),
        custom = CustomRules.of(directRules, tunnelRules),
        listed = listed
    )

/**
 * The resolver addresses a rule-based routing falls back on. The Rust core's
 * writers and the iOS extension read them.
 */
object RoutingDefaults {
    /** What the iOS builder writes for the direct resolver; the extension replaces it. TEST-NET-2, so it can only fail loudly. */
    const val DIRECT_DNS_PLACEHOLDER = "198.51.100.53"

    /** Yandex DNS: what "direct" resolution uses when the platform offered no resolver. */
    const val DIRECT_DNS_FALLBACK = "77.88.8.8"

    /** The same for the network's second resolver, asked when the first does not answer: 198.51.100.54 is `IosCore.HOST_PIN_PLACEHOLDER`. */
    const val DIRECT_DNS_SECOND_PLACEHOLDER = "198.51.100.55"

    /**
     * Who is asked for a name that goes past the tunnel, and for the tunnel's own
     * server, when the network's resolvers refuse, fail or keep silent; while one of
     * those answers, none of these is asked. Yandex first, as [DIRECT_DNS_FALLBACK],
     * then Quad9, which mobile networks that meet 1.1.1.1 and 8.8.8.8 with silence
     * still let through, then Cloudflare; each by IPv6 too, for a network with nothing
     * else. The iPhone's extension keeps the same list (`DirectResolver.publicResolvers`).
     */
    val PUBLIC_DNS = listOf(
        DIRECT_DNS_FALLBACK, "9.9.9.9", "1.1.1.1",
        "2a02:6b8::feed:0ff", "2620:fe::fe", "2606:4700:4700::1111",
    )
}
