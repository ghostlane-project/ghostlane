package org.olcbox.app.data.datasource

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.ServerConfigs
import org.olcbox.app.net.alwaysDirect

/**
 * What a list that is a Clash config says of routing: its `rules`, read into the
 * plan a seller's routing profile becomes ([routingPlan]). A list that is
 * anything else says nothing.
 *
 * Clash asks its rules one by one, the first that fits decides, and each sends
 * to a server, a group, DIRECT or REJECT. The app has three steps in place of
 * the one row (block, through the tunnel, straight out), so the rules are
 * gathered by where they send and the steps stand in the order that keeps the
 * most of the config's own ([clashOrder]). A group sends where its first member does, which is
 * what a group nobody has touched does in Clash.
 *
 * What the app has no form for (a rule by program, port or network, a
 * `RULE-SET`, a rule made of others) is counted as left out.
 */
internal fun clashRouting(text: String): SellerRouting {
    val config = ServerConfigs.clashConfig(text) ?: return SellerRouting.Silent
    if (config.word("mode").lowercase() in setOf("global", "direct")) return SellerRouting.TakenDown
    val groups = (config["proxy-groups"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().associateBy { it.word("name") }
    val rules = mutableListOf<ClashRule>()
    var rest: RouteStep? = null
    for (line in (config["rules"] as? JsonArray).orEmpty()) {
        val read = clashLine(scalar(line)) ?: continue
        val step = stepOf(read.target, groups)
        if (read.type == "MATCH" || read.type == "FINAL") {
            rest = step
            break
        }
        rules += ClashRule(step, itemOf(read.type, read.value))
    }
    if (rules.isEmpty()) return SellerRouting.TakenDown
    // Everything else blocked is no routing the app has: a rule left out, and the user's own mode.
    if (rest == RouteStep.Block) rules += ClashRule(RouteStep.Block, UNREAD)
    val files = config["geox-url"] as? JsonObject
    val profile = buildJsonObject {
        put("BlockSites", rules.itemsOf(RouteStep.Block))
        put("ProxySites", rules.itemsOf(RouteStep.Tunnel))
        put("DirectSites", rules.itemsOf(RouteStep.Direct))
        put("RouteOrder", clashOrder(rules).joinToString("-") { WORDS.getValue(it) })
        files?.word("geosite")?.takeIf { it.isNotEmpty() }?.let { put("Geositeurl", it) }
        files?.word("geoip")?.takeIf { it.isNotEmpty() }?.let { put("Geoipurl", it) }
    }
    // What no rule of a Clash config names goes straight out.
    val plan = routingPlan(profile, globalProxy = rest != null && rest != RouteStep.Direct) ?: return SellerRouting.TakenDown
    return SellerRouting.Plan(plan)
}

/** [item] is in the spelling of a seller's profile, or [UNREAD]. */
private class ClashRule(val step: RouteStep, val item: String) {
    /** The name it takes with everything under it, or the one name; null for a rule that is wider than a name. */
    val name: String? = item.takeIf { it.startsWith("domain:") || it.startsWith("full:") }?.substringAfter(':')
    val takesSubdomains: Boolean get() = item.startsWith("domain:")
}

/** An item the plan's reader has no form for, and counts. */
private const val UNREAD = "clash:"
private const val LOCAL_NETWORK = "geoip:private"
private const val GROUPS_DEEP = 16
private val WORDS = mapOf(RouteStep.Block to "block", RouteStep.Tunnel to "proxy", RouteStep.Direct to "direct")

private fun List<ClashRule>.itemsOf(step: RouteStep): JsonArray =
    buildJsonArray { for (rule in this@itemsOf) if (rule.step == step) add(JsonPrimitive(rule.item)) }

/** The longest a name can be; a rule that says more is not read. */
private const val VALUE_MAX = 253

private fun itemOf(type: String, value: String): String = if (value.length > VALUE_MAX) UNREAD else when (type) {
    "DOMAIN" -> "full:$value"
    "DOMAIN-SUFFIX" -> "domain:${value.removePrefix("+.").removePrefix(".").lowercase()}"
    "DOMAIN-KEYWORD" -> "keyword:$value"
    "DOMAIN-REGEX" -> "regexp:$value"
    "GEOSITE" -> "geosite:$value"
    "GEOIP" -> if (value.equals("LAN", ignoreCase = true)) LOCAL_NETWORK else "geoip:$value"
    "IP-CIDR", "IP-CIDR6" -> value
    else -> UNREAD
}

/** Where a rule's target sends: a group through its first member, whatever is left (a server) by the tunnel. */
private fun stepOf(target: String, groups: Map<String, JsonObject>): RouteStep {
    var at = target
    repeat(GROUPS_DEEP) {
        when (at.uppercase()) {
            "DIRECT" -> return RouteStep.Direct
            "REJECT", "REJECT-DROP" -> return RouteStep.Block
        }
        at = (groups[at]?.get("proxies") as? JsonArray)?.firstOrNull()?.let(::scalar) ?: return RouteStep.Tunnel
    }
    return RouteStep.Tunnel
}

/**
 * The order the steps are asked in. What goes straight out stands ahead of the
 * tunnel only where no rule of the tunnel could lose by it: what the config sends
 * through a server never leaves past it because the app has steps for rules.
 * Among the orders left it is the one under which the fewest rules are asked
 * before one the config puts ahead of them, certain cases first.
 *
 * Counted are the pairs where it can matter: a name under another, which both
 * take, and a set, a word or an address with anything, which both may.
 */
private fun clashOrder(all: List<ClashRule>): List<RouteStep> {
    val rules = all.filter { it.item != UNREAD && it.item != LOCAL_NETWORK && !alwaysDirect(it.item) }
    val steps = RouteStep.entries.size
    // [a][b]: how often a rule of step a stands before one of step b that takes the same, or may.
    val sure = Array(steps) { IntArray(steps) }
    val maybe = Array(steps) { IntArray(steps) }
    val seen = IntArray(steps)
    val seenWide = IntArray(steps)
    val first = HashMap<String, Int>()
    rules.forEachIndexed { index, rule -> if (rule.takesSubdomains) rule.name?.let { first.getOrPut(it) { index } } }
    rules.forEachIndexed { index, rule ->
        val step = rule.step.ordinal
        val name = rule.name
        val before = if (name == null) seen else seenWide
        for (other in 0 until steps) maybe[other][step] += before[other]
        seen[step]++
        if (name == null) seenWide[step]++
        var over = name
        while (!over.isNullOrEmpty()) {
            val at = first[over]
            if (at != null && at != index) {
                val other = rules[at].step.ordinal
                if (index < at) sure[step][other]++ else sure[other][step]++
            }
            over = over.substringAfter('.', "")
        }
    }
    fun broken(order: List<RouteStep>, ahead: Array<IntArray>): Int =
        order.indices.sumOf { late -> (0 until late).sumOf { early -> ahead[order[late].ordinal][order[early].ordinal] } }
    val tunnel = RouteStep.Tunnel.ordinal
    val direct = RouteStep.Direct.ordinal
    val tunnelFirst = sure[tunnel][direct] + maybe[tunnel][direct] > 0
    return ORDERS
        .filter { !tunnelFirst || it.indexOf(RouteStep.Tunnel) < it.indexOf(RouteStep.Direct) }
        .minWith(compareBy({ broken(it, sure) }, { broken(it, maybe) }))
}

private fun alwaysDirect(item: String): Boolean = (RoutingRule.parse(item) as? RoutingRule.Cidr)?.alwaysDirect() == true

/** All six, the usual one first: it is kept where nothing speaks for another. */
private val ORDERS: List<List<RouteStep>> = RouteStep.entries
    .flatMap { a -> RouteStep.entries.filter { it != a }.map { b -> listOf(a, b) + (RouteStep.entries - a - b) } }
    .sortedByDescending { it == RouteStep.DEFAULT_ORDER }

/**
 * A rule as Clash writes it, `TYPE,value,target` with parameters behind: the
 * type, what stands between (commas and all, as `AND` and a pattern have them),
 * and the target. Shared with the reading of groups ([clashGroups]).
 */
internal class ClashLine(val type: String, val value: String, val target: String, val params: Set<String>)

/** [line] read apart, or null when it is no rule. A line of a set names no target ([targeted] false). */
internal fun clashLine(line: String, targeted: Boolean = true): ClashLine? {
    var parts = line.split(',').map { it.trim() }
    val params = mutableSetOf<String>()
    while (parts.isNotEmpty() && parts.last().lowercase() in PARAMETERS) {
        params += parts.last().lowercase()
        parts = parts.subList(0, parts.size - 1)
    }
    if (parts.size < 2) return null
    val end = if (targeted) parts.size - 1 else parts.size
    return ClashLine(parts.first().uppercase(), parts.subList(1, end).joinToString(","), if (targeted) parts.last() else "", params)
}

private val PARAMETERS = setOf("no-resolve", "src")

internal fun scalar(value: JsonElement?): String = (value as? JsonPrimitive)?.takeUnless { it === JsonNull }?.content?.trim().orEmpty()

internal fun JsonObject.word(key: String): String = scalar(this[key])
