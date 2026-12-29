package org.olcbox.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.olcbox.app.net.ListedSets
import org.olcbox.app.net.ReadySets
import org.olcbox.app.net.RoutingRule

/** What leaves through the tunnel. */
@Serializable
enum class RoutingMode {
    /** Everything. The exit is the server's, for every connection. */
    @SerialName("global")
    Global,

    /**
     * Russian sites, Russian TLDs and the local network go straight out; the
     * rest rides the tunnel, name resolution included. The lists are bundled
     * (see `RuleSets`), so this needs nothing from the network to work.
     */
    @SerialName("bypass_russia")
    BypassRussia,
    @SerialName("bypass_iran")
    BypassIran,
    @SerialName("bypass_china")
    BypassChina,

    /**
     * The inverse of the bypass modes: only destinations on the bundled list of
     * sites blocked in Russia (Re:filter, see `RuleSets`) ride the tunnel, and
     * everything else goes straight out. On the phones olcRTC rooms still carry
     * everything: the bundled list is a file for the core, and a room has none in
     * front of it there (`OlcrtcDirectRules`).
     */
    @SerialName("blocked_only")
    BlockedOnly;

    val region: String? get() = when (this) {
        Global -> null
        BypassRussia -> "ru"
        BypassIran -> "ir"
        BypassChina -> "cn"
        BlockedOnly -> null
    }

    fun title(): String = when (this) {
        Global -> "All traffic through the tunnel"
        BypassRussia -> "Bypass Russia"
        BypassIran -> "Bypass Iran"
        BypassChina -> "Bypass China"
        BlockedOnly -> "Only blocked sites through the tunnel"
    }

    fun summary(): String = when (this) {
        Global -> "Every connection leaves through the tunnel. Your exit is the server's."
        BypassRussia -> "Russian sites, .ru domains and your local network go straight out. Everything else rides the tunnel, DNS included."
        BypassIran -> "Iranian destinations and your local network connect directly. Other traffic uses the VPN."
        BypassChina -> "Chinese destinations and your local network connect directly. Other traffic uses the VPN."
        BlockedOnly -> "Sites blocked in Russia, and services that shut Russian users out, go through the tunnel; " +
            "everything else connects directly. On a phone, olcRTC rooms still carry everything."
    }

    /** The one line the settings hub shows. */
    fun hubSummary(): String = when (this) {
        Global -> "Everything through the tunnel"
        BypassRussia -> "Russia and local network direct"
        BypassIran -> "Iran and local network direct"
        BypassChina -> "China and local network direct"
        BlockedOnly -> "Only blocked sites through the tunnel"
    }
}

/**
 * The mode a new install starts with: the own country's sites direct where
 * [region] is one with a list, everything through the tunnel elsewhere. Banks
 * and state sites often refuse a foreign address, and few people find the
 * setting. An install that has a stored bundle never asks this.
 */
fun startingRoutingMode(region: String?): RoutingMode =
    RoutingMode.entries.firstOrNull { it.region != null && it.region.equals(region, ignoreCase = true) }
        ?: RoutingMode.Global

/**
 * Carried inside [LocationBundleV4] for the reason [SubscriptionSettings] is:
 * one persisted copy per device, identical on every platform. A field with a
 * default reads back cleanly from a bundle written before it existed.
 */
@Serializable
data class RoutingSettings(
    @SerialName("mode")
    val mode: RoutingMode = RoutingMode.Global,
    /** Opt-in core diagnostics. Off by default because debug logs name destinations. */
    @SerialName("verbose_debug_logs")
    val verboseDebugLogs: Boolean = false,
    /**
     * olcRTC rooms open their DTLS handshake with Chrome's ClientHello
     * ([org.olcbox.app.net.OlcrtcDtls.CHROME]) instead of the WebRTC library's
     * own. Experimental and off by default. It sits here for the reason
     * [verboseDebugLogs] does: one persisted copy, read by every platform
     * each time it starts a room or checks one.
     */
    @SerialName("olcrtc_chrome_dtls")
    val olcrtcChromeDtls: Boolean = false,
    /**
     * Your own "always direct" rules, each in [RoutingRule.text]'s spelling. They win
     * over the mode's lists, in rooms as on servers.
     */
    @SerialName("direct_rules")
    val directRules: List<String> = emptyList(),
    /** Your own "always through the tunnel" rules; they win over the mode's lists too. */
    @SerialName("tunnel_rules")
    val tunnelRules: List<String> = emptyList(),
    /**
     * The kill switch, where the platform has one the app can ask for. On iOS
     * that is every route sent into the tunnel (`includeAllNetworks`) and the
     * system told to bring the tunnel back whenever it is not up (on-demand):
     * with the tunnel gone, traffic is dropped rather than sent directly. Off
     * by default because of what it costs: with the tunnel gone and unable to
     * come back, the phone has no network until the VPN is switched off in
     * Settings. It sits here for the reason [verboseDebugLogs] does: one
     * persisted copy, read at every start.
     */
    @SerialName("kill_switch")
    val killSwitch: Boolean = false,
    /**
     * What the list in use adds beyond a mode and plain rules. Only in the
     * settings a tunnel starts with ([tunnelRouting]): never stored, and never
     * part of what the screens show and save.
     */
    @Transient
    val listed: ListedSets? = null
) {
    /** Whether anything here asks for rules at all: a mode other than Global, a rule of your own, or a list's. */
    val needsRules: Boolean
        get() = mode != RoutingMode.Global || directRules.isNotEmpty() || tunnelRules.isNotEmpty() || listed != null

    /** The routing of a start in one line of its log: the mode's words, or what the list in use makes of it. */
    fun logSummary(): String =
        if (listed?.onlyListed == true) "Only what the list names through the tunnel" else mode.hubSummary()

    /** [rule] in the direct list, and out of the tunnel list: an entry lives in one list. */
    fun withDirectRule(rule: RoutingRule): RoutingSettings =
        copy(directRules = directRules - rule.text + rule.text, tunnelRules = tunnelRules - rule.text)

    /** [rule] in the tunnel list, and out of the direct list. */
    fun withTunnelRule(rule: RoutingRule): RoutingSettings =
        copy(tunnelRules = tunnelRules - rule.text + rule.text, directRules = directRules - rule.text)

    fun withoutRule(text: String): RoutingSettings =
        copy(directRules = directRules - text, tunnelRules = tunnelRules - text)
}

/**
 * These settings with a provider's routing plan laid under them. The user's own
 * rules stay first and win: a plan's direct rule the user sends through the
 * tunnel is left out, and a plan's tunnel rule the user sends direct is left
 * out. The plan's mode replaces the user's only when it names one this platform
 * has ([offered]): a mode the platform cannot keep is not taken, and the user's
 * own stays. A null plan, or one the user switched off ([on] false), changes
 * nothing.
 *
 * [ready] is what this device keeps of the sets the plan names; without it they
 * are not part of the start. A plan under which only what it names is tunnelled
 * takes the place of the user's mode, as a mode of its own would.
 */
fun RoutingSettings.withProviderPlan(
    plan: ProviderRoutingPlan?,
    on: Boolean,
    offered: List<RoutingMode> = RoutingMode.entries,
    ready: ReadySets? = null
): RoutingSettings {
    if (plan == null || !on) return this
    val listed = plan.listed(ready)
    val ownDirect = directRules.toSet()
    val ownTunnel = tunnelRules.toSet()
    return copy(
        mode = if (listed?.onlyListed == true) RoutingMode.Global else plan.mode?.takeIf { it in offered } ?: mode,
        directRules = (directRules + plan.direct.filter { it !in ownTunnel }).distinct(),
        tunnelRules = (tunnelRules + plan.tunnel.filter { it !in ownDirect }).distinct(),
        listed = listed?.copy(ownRules = RoutingRule.parseAll(directRules + tunnelRules).mapTo(mutableSetOf()) { it.text })
    )
}

/**
 * The routing plan kept with the list this server came from; null for a server
 * added by hand and for a list whose provider sent none. A plan is a list's: an
 * entry with no list address has none in force, so that every plan in force has
 * a card in the routing screen with its switch.
 */
fun LocationEntry?.providerRoutingPlan(): ProviderRoutingPlan? =
    this?.takeUnless { it.subscriptionUrl.isNullOrBlank() }?.metadata?.subscription?.routing?.takeUnless { it.isEmpty() }

/**
 * The routing a tunnel to [entry] starts with: the user's own, with the plan of
 * the server's list laid under it unless the user switched that off for the
 * list. [ready] answers what this device keeps of a plan's sets. The one place the two are put together: the screens show and save
 * [LocationBundleV4.routing], the user's own, and never this.
 */
fun LocationBundleV4.tunnelRouting(
    entry: LocationEntry?,
    offered: List<RoutingMode> = RoutingMode.entries,
    ready: (ProviderSets?) -> ReadySets? = { null }
): RoutingSettings {
    val plan = entry.providerRoutingPlan()
    return routing.withProviderPlan(
        plan = plan,
        on = settings.providerRoutingOn(entry?.subscriptionUrl),
        offered = offered,
        ready = ready(plan?.sets)
    )
}

/**
 * What the plan of [entry]'s list did to the routing a tunnel started with
 * ([started], from [tunnelRouting]), for the log. Null when the list has no
 * plan: there is nothing to say of it.
 */
fun LocationBundleV4.providerRoutingLogLine(entry: LocationEntry?, started: RoutingSettings): String? {
    val plan = entry.providerRoutingPlan() ?: return null
    if (!settings.providerRoutingOn(entry?.subscriptionUrl)) return "The list's routing plan is switched off for this list"
    val planMode = plan.mode
    val mode = if (started.listed?.onlyListed == true) {
        "only what it names through the tunnel"
    } else if (planMode == null) {
        "no mode of its own"
    } else if (planMode == started.mode) {
        planMode.hubSummary()
    } else {
        "${planMode.hubSummary()} (not offered here, the mode stays)"
    }
    val direct = (started.directRules.size - routing.directRules.size).coerceAtLeast(0)
    val tunnel = (started.tunnelRules.size - routing.tunnelRules.size).coerceAtLeast(0)
    // Counts alone: which sets they are, and where they come from, is the list's business.
    val sets = plan.sets?.let { it.block.size + it.tunnel.size + it.direct.size } ?: 0
    val ready = started.listed?.ready
    return "The list's routing plan: $mode; $direct direct and $tunnel tunnel rules added" +
        (if (plan.block.isNotEmpty()) "; ${plan.block.size} rules block" else "") +
        when {
            sets == 0 -> ""
            ready == null -> "; its $sets sets are not downloaded yet and are left out of this start"
            else -> "; ${ready.carried} of its $sets sets in use"
        } +
        if (plan.dropped > 0) "; ${plan.dropped} of its items are not carried" else ""
}
