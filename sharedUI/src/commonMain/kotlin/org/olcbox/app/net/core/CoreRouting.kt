package org.olcbox.app.net.core

import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.net.ListedSets
import org.olcbox.app.net.Routing
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.XrayConfig
import org.olcbox.app.net.XrayGeodata
import org.olcbox.app.net.cidrs
import org.olcbox.app.net.domains

/** What goes by the line and what goes straight out. */
object CoreRouting {
    /** The outbound that answers nothing. */
    internal const val BLOCK = "block"

    /**
     * [routing] as the core's config builds it. Global's policy with none of the user's direct
     * rules sends everything through the line, whatever its tunnel rules say: it is built as
     * Global, names no resolver of the network, and comes out as Global's config byte for byte.
     * Programs kept outside the line ([Routing.RuleBased.outsideApps]) are a direct rule of their
     * own, so a routing that names any stays as it is, and so does one with rules of the list in
     * use ([Routing.RuleBased.listed]).
     */
    fun effective(routing: Routing): Routing =
        if (routing is Routing.RuleBased && routing.policy == Routing.Policy.Tunnel &&
            routing.custom.direct.isEmpty() && routing.outsideApps.isEmpty() && routing.listed?.addsNothing != false
        ) {
            Routing.Global
        } else {
            routing
        }
}

/**
 * The user's own rules and the policy's lists, in Xray's inline spelling: `domain:` is the name
 * and every name under it, as sing-box's `domain_suffix` the Go path writes. Each entry is in
 * one of the user's lists only (CustomRules.of: the tunnel's wins). No `geosite:`/`geoip:`: the
 * region's lists are short enough to be written out.
 */
internal class RulePlan(rules: Routing.RuleBased, val lists: XrayGeodata.Lists?) {
    val policy = rules.policy
    val directNames = rules.custom.direct.domains.map { "domain:$it" }
    val directIps = rules.custom.direct.cidrs
    val tunnelNames = rules.custom.tunnel.domains.map { "domain:$it" }
    val tunnelIps = rules.custom.tunnel.cidrs

    /** What the list in use adds: its steps, and the file its sets are in. */
    val listed: ListedSets? = rules.listed

    /**
     * What no rule names goes straight out: "only blocked sites", and a list whose profile
     * tunnels only what it names.
     */
    val onlyNamed: Boolean = policy == Routing.Policy.BlockedOnly || listed?.onlyListed == true

    /** The programs that leave outside the line: the one rule that matches a flow by its program. */
    val outsideApps = rules.outsideApps

    /**
     * Nothing but programs outside the line: every other flow is routed as Global routes it, so
     * the rules that only a user's or a region's lists ask for (the local network straight out)
     * are not added. Under the tunnel policy the person's "Through tunnel" entries change no
     * route (the line is where everything goes), so only the direct lists decide it, and those
     * entries are not written either.
     */
    val onlyOutsideApps: Boolean =
        policy == Routing.Policy.Tunnel && outsideApps.isNotEmpty() && directNames.isEmpty() && directIps.isEmpty() &&
            listed?.addsNothing != false

    private fun isOwn(rule: String) = listed == null || rule.removePrefix("domain:") in listed.ownRules

    /** The user's own rules, which win over the region's lists and everything the list in use says. */
    fun own(): List<PlanRule> = buildList {
        add(PlanRule.DOMAIN, directNames.filter(::isOwn), PlanWay.Direct)
        add(PlanRule.IP, directIps.filter(::isOwn), PlanWay.Direct)
        if (!onlyOutsideApps) {
            add(PlanRule.DOMAIN, tunnelNames.filter(::isOwn), PlanWay.Line)
            add(PlanRule.IP, tunnelIps.filter(::isOwn), PlanWay.Line)
        }
    }

    /** What the mode and the list in use say, in the list's order, and where the mode sends the rest. */
    fun steps(): List<PlanRule> = buildList {
        for (step in listed?.order ?: RouteStep.DEFAULT_ORDER) {
            when (step) {
                RouteStep.Block -> if (listed != null) {
                    val rules = RoutingRule.parseAll(listed.block)
                    add(PlanRule.DOMAIN, rules.domains.map { "domain:$it" }, PlanWay.Block)
                    add(PlanRule.IP, rules.cidrs, PlanWay.Block)
                    sets(listed, step, PlanWay.Block)
                }
                RouteStep.Tunnel -> {
                    if (listed != null && !onlyOutsideApps) {
                        add(PlanRule.DOMAIN, tunnelNames.filterNot(::isOwn), PlanWay.Line)
                        add(PlanRule.IP, tunnelIps.filterNot(::isOwn), PlanWay.Line)
                        sets(listed, step, PlanWay.Line)
                    }
                    if (policy == Routing.Policy.BlockedOnly) {
                        add(PlanRule.DOMAIN, listOf(CoreBlockedOnly.NAMES), PlanWay.Line)
                        add(PlanRule.IP, listOf(CoreBlockedOnly.ADDRESSES), PlanWay.Line)
                    }
                }
                RouteStep.Direct -> {
                    if (listed != null) {
                        add(PlanRule.DOMAIN, directNames.filterNot(::isOwn), PlanWay.Direct)
                        add(PlanRule.IP, directIps.filterNot(::isOwn), PlanWay.Direct)
                        sets(listed, step, PlanWay.Direct)
                    }
                    lists?.let {
                        add(PlanRule.DOMAIN, it.domains, PlanWay.Direct)
                        add(PlanRule.IP, it.cidrs, PlanWay.Direct)
                    }
                }
            }
        }
        if (onlyNamed) {
            add(PlanRule.DOMAIN, CoreBlockedOnly.ASKED_NAMES, PlanWay.Line)
            add(PlanRule.IP, CoreBlockedOnly.ASKED_ADDRESSES, PlanWay.Line)
            add(PlanRule.IP, CoreBlockedOnly.EVERY_ADDRESS, PlanWay.Direct)
        }
    }

    /** The rules of one step's sets, as far as they are on this device. */
    private fun MutableList<PlanRule>.sets(listed: ListedSets, step: RouteStep, to: PlanWay) {
        val ready = listed.ready ?: return
        if (step in ready.names) add(PlanRule.DOMAIN, listOf("ext:${ListedSets.FILE}:${ListedSets.nameCode(step)}"), to)
        if (step in ready.addresses) add(PlanRule.IP, listOf("ext:${ListedSets.FILE}:${ListedSets.addressCode(step)}"), to)
    }

    /** None for an empty list: the core refuses a rule with no condition, and the config with it. */
    private fun MutableList<PlanRule>.add(field: String, values: List<String>, to: PlanWay) {
        if (values.isNotEmpty()) add(PlanRule(field, values, to))
    }
}

/** Where a rule of a [RulePlan] sends; each session has an outbound or a group of its own for it. */
internal enum class PlanWay { Line, Direct, Block }

/** A rule on one [field]: Xray ANDs a rule's fields, so names and addresses are rules of their own. */
internal class PlanRule(val field: String, val values: List<String>, val to: PlanWay) {
    companion object {
        const val DOMAIN = "domain"
        const val IP = "ip"
    }
}

/**
 * In an order that matters, as sing-box's iOS route: the system's queries
 * to the `dns` outbound, TCP and UDP; then, under the bypass, dns-direct's
 * own queries there too, which it asks straight out whatever its rules say
 * (the core's own lookups), the local network, the region's names and its
 * addresses.
 * Everything else falls to the line. `AsIs`: no name is resolved just to try
 * the address rules against it.
 *
 * With rules of the list in use ([RulePlan.listed]) the user's own come first
 * and the rest stands in the list's steps, in the order it asks for: what it
 * blocks, what it tunnels (and what "only blocked sites" does), what it sends
 * direct (and the region's lists). A set is named by the entry of the file it
 * is in, which says a step and nothing of the set.
 *
 * Where only what is named rides the line ([RulePlan.onlyNamed]) the last rule
 * sends every address straight out, and a name no rule claims is resolved on
 * the network underneath and its address held to the rules (`IPIfNonMatch`).
 * Before it, and after everything a person or a list has said, stands what the
 * app itself asks the line ([CoreBlockedOnly.ASKED_NAMES]).
 *
 * Ahead of them all, whoever comes in with [lineLogin] goes by the line.
 * [servesTunnel]: the system's names come out of the tunnel the core serves.
 */
internal fun JsonObjectBuilder.putRouting(plan: RulePlan?, lineLogin: SocksLogin? = null, servesTunnel: Boolean = false) {
    putJsonObject("routing") {
        put("domainStrategy", if (plan?.onlyNamed == true) CoreBlockedOnly.DOMAIN_STRATEGY else "AsIs")
        putJsonArray("rules") {
            if (lineLogin != null) {
                addJsonObject {
                    put("type", "field")
                    putJsonArray("user") { add(lineLogin.username) }
                    put("outboundTag", CoreConfig.LINE)
                }
            }
            addJsonObject {
                put("type", "field")
                putJsonArray("inboundTag") {
                    add(CoreInbound.TAG)
                    if (servesTunnel) add(CoreInbound.TUN_TAG)
                }
                put("network", "tcp,udp"); put("port", 53)
                put("outboundTag", "dns-out")
            }
            if (plan != null) {
                addJsonObject {
                    put("type", "field")
                    putJsonArray("inboundTag") { add(CoreDns.DNS_DIRECT) }
                    put("outboundTag", "dns-out")
                }
                // The programs the person keeps outside the line, ahead of every rule that could
                // send one of their flows by it. A rule on its own: the core matches a program
                // alone, and ANDs a rule's fields.
                if (plan.outsideApps.isNotEmpty()) {
                    addJsonObject {
                        put("type", "field")
                        putJsonArray("process") { plan.outsideApps.forEach { add(it) } }
                        put("outboundTag", "direct")
                    }
                }
                if (!plan.onlyOutsideApps) route("ip", XrayConfig.PRIVATE_RANGES, "direct")
                for (rule in plan.own() + plan.steps()) {
                    val to = when (rule.to) {
                        PlanWay.Line -> CoreConfig.LINE
                        PlanWay.Direct -> "direct"
                        PlanWay.Block -> CoreRouting.BLOCK
                    }
                    route(rule.field, rule.values, to)
                }
            }
        }
    }
}

/** Where what a list blocks goes, and the network's own way out: the outbounds only a config with rules has. */
internal fun JsonArrayBuilder.addRuleOutbounds(plan: RulePlan?) {
    if (plan == null) return
    // No settings: a name handed here is resolved through `dns.servers`, which under the rules is
    // dns-direct alone.
    addJsonObject { put("tag", "direct"); put("protocol", "freedom") }
    val blocks = plan.listed?.let { it.block.isNotEmpty() || RouteStep.Block in it.ready?.names.orEmpty() || RouteStep.Block in it.ready?.addresses.orEmpty() }
    if (blocks == true) addJsonObject { put("tag", CoreRouting.BLOCK); put("protocol", "blackhole") }
}

/** A routing rule on one field; none for an empty list: the core refuses a rule with no condition, and the config with it. */
private fun JsonArrayBuilder.route(field: String, values: List<String>, outbound: String) {
    if (values.isEmpty()) return
    addJsonObject {
        put("type", "field")
        putJsonArray(field) { values.forEach { add(it) } }
        put("outboundTag", outbound)
    }
}
