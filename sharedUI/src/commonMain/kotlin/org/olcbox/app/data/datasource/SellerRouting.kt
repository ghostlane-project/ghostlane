package org.olcbox.app.data.datasource

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.alwaysDirect
import org.olcbox.app.net.tooWide
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * What an answer says of a seller's routing profile (Happ's spelling: the
 * `routing` and `routing-enable` headers).
 */
internal sealed interface SellerRouting {
    /** The answer said nothing of it: what the list kept stays. */
    data object Silent : SellerRouting

    /** `routing-enable: 0`, the `off` link, or a profile that asks for nothing: nothing is kept. */
    data object TakenDown : SellerRouting

    data class Plan(val plan: ProviderRoutingPlan) : SellerRouting
}

/**
 * Longest link read; a longer one says nothing. Neither 3x-ui nor Remnawave
 * bounds the value a seller types (tried on 2026-12-01: both passed 16 KiB
 * through), so the bound is the app's: wide enough for a profile of a few
 * hundred names, and still a bound, since what is kept is capped anyway.
 */
internal const val SELLER_ROUTING_LINK_MAX = 32768

/** The apps whose routing links are read: the same profile under their two schemes. */
private val ROUTING_SCHEMES = listOf("happ", "incy")
private val ROUTING_OFF = ROUTING_SCHEMES.map { "$it://routing/off" }
private val ROUTING_PREFIXES = ROUTING_SCHEMES.flatMap { listOf("$it://routing/onadd/", "$it://routing/add/") }
private val ROUTING_LISTS = listOf("DirectSites", "DirectIp", "ProxySites", "ProxyIp", "BlockSites", "BlockIp")

/** Names of the sets that stand for one region, and the mode that region is. */
private val REGIONS: List<Pair<RoutingMode, Set<String>>> = listOf(
    RoutingMode.BypassRussia to setOf("geosite:category-ru", "geoip:ru"),
    RoutingMode.BypassIran to setOf("geosite:category-ir", "geoip:ir"),
    RoutingMode.BypassChina to setOf("geosite:cn", "geosite:geolocation-cn", "geoip:cn")
)

/**
 * Whole top-level names each region's own lists already send direct. A profile
 * that names one beside the region's sets (3x-ui's "Iran Bypass" has `domain:ir`)
 * asks for nothing the mode does not do, so it is no rule and nothing left out.
 * `scripts/p6-tests/region-top-level-names.sh` asks the bundled lists themselves.
 */
private val REGION_TOP_LEVEL: Map<RoutingMode, Set<String>> = mapOf(
    RoutingMode.BypassRussia to setOf("ru", "su", "xn--p1ai"),
    RoutingMode.BypassIran to setOf("ir", "xn--mgba3a4f16a"),
    RoutingMode.BypassChina to setOf("cn", "xn--fiqs8s", "xn--fiqz9s")
)
private val REFILTER = setOf("geosite:refilter", "geoip:refilter")
private val COVERED = setOf("geosite:private", "geoip:private")

/**
 * The core sends every private range direct once any rule or mode is in force,
 * and through the line when none is: the everything-through-the-tunnel mode
 * with no rule. So a profile that names the local network and leaves nothing
 * else (3x-ui's "Global Bypass Local Network") keeps it as these three rules.
 */
private val LOCAL_NETWORK = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")

/**
 * The routing profile in an answer's headers. [header] gives a header's value by
 * its name, trimmed, or null when the answer has none. Over plain http nothing
 * is read and nothing is taken down.
 *
 * The rule is `vectors/seller-routing.json`. Nothing is fetched here: the sets
 * the app has no list for are named in the plan, with the files they are in.
 */
internal fun sellerRouting(header: (String) -> String?, secure: Boolean): SellerRouting {
    if (!secure) return SellerRouting.Silent
    val enable = header("routing-enable")?.trim()?.lowercase()
    if (enable == "0" || enable == "false") return SellerRouting.TakenDown
    val link = header("routing") ?: return SellerRouting.Silent
    val token = link.trim().split(Regex("\\s+")).first()
    if (token.isEmpty() || token.length > SELLER_ROUTING_LINK_MAX) return SellerRouting.Silent
    if (ROUTING_OFF.any { token.equals(it, ignoreCase = true) }) return SellerRouting.TakenDown
    val profile = profileOf(token) ?: return SellerRouting.Silent
    val globalProxy = globalProxyOf(profile) ?: return SellerRouting.Silent
    val plan = routingPlan(profile, globalProxy) ?: return SellerRouting.TakenDown
    return SellerRouting.Plan(plan)
}

/**
 * The profile [token] carries: behind a routing link, or the base64 alone, as
 * INCY writes the header. Another app's routing under the same header is a JSON
 * object too, so a bare one has to have one of this profile's own words, or it
 * would read as a profile that asks for nothing and take the kept one down.
 */
private fun profileOf(token: String): JsonObject? {
    val prefix = ROUTING_PREFIXES.firstOrNull { token.startsWith(it, ignoreCase = true) }
    if (prefix != null) return routingProfile(token.substring(prefix.length))
    return routingProfile(token)?.takeIf { profile -> "GlobalProxy" in profile || ROUTING_LISTS.any { it in profile } }
}

/** The JSON object [data] holds (base64, either alphabet, padding optional) with its lists checked; null when it is none. */
@OptIn(ExperimentalEncodingApi::class)
private fun routingProfile(data: String): JsonObject? {
    val body = data.trimEnd('=')
    if (body.isEmpty() || body.any { !(it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' || it == '-' || it == '_') }) return null
    val standard = body.replace('-', '+').replace('_', '/')
    if (standard.length % 4 == 1) return null
    val text = runCatching {
        Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(standard).decodeToString(throwOnInvalidSequence = true)
    }.getOrNull() ?: return null
    val profile = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
    for (name in ROUTING_LISTS) {
        val list = profile[name] ?: continue
        if (list !is JsonArray || list.any { it !is JsonPrimitive || !it.isString }) return null
    }
    return profile
}

/** `GlobalProxy`: absent is true; a boolean or the text `true` or `false` in any case; null for anything else. */
private fun globalProxyOf(profile: JsonObject): Boolean? {
    val value = profile["GlobalProxy"] ?: return true
    if (value !is JsonPrimitive) return null
    if (!value.isString) return value.booleanOrNull
    return when (value.content.trim().lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

private fun itemsOf(profile: JsonObject, name: String): List<String> =
    (profile[name] as? JsonArray)?.map { (it as JsonPrimitive).content.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

private fun setName(item: String): String? =
    item.lowercase().takeIf { it.startsWith("geosite:") || it.startsWith("geoip:") }

/** The text or number under [name], trimmed; null when there is none or it is something else. */
private fun textOf(profile: JsonObject, name: String): String? =
    (profile[name] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

/**
 * Where the profile's sets of one kind are: the address it gives, [default]
 * when it gives none, and null when what it gives is no address the app asks.
 * Another file's sets under the same names are not the ones it means.
 */
private fun fileOf(profile: JsonObject, name: String, default: String): String? {
    val given = profile[name] ?: return default
    if (given !is JsonPrimitive || (!given.isString && given.content != "null")) return null
    return textOf(profile, name)?.let(ProviderSets::fileUrl) ?: default.takeIf { textOf(profile, name) == null }
}

/** `RouteOrder`: the order the lists are asked in, null for the usual one or one that is none. */
private fun orderOf(profile: JsonObject): List<RouteStep>? {
    val steps = textOf(profile, "RouteOrder")?.lowercase()?.split('-')?.map {
        when (it) {
            "block" -> RouteStep.Block
            "proxy" -> RouteStep.Tunnel
            "direct" -> RouteStep.Direct
            else -> return null
        }
    } ?: return null
    return steps.takeIf { it.size == RouteStep.entries.size && it.toSet().size == it.size && it != RouteStep.DEFAULT_ORDER }
}

/** The rule of a plain item; null when it names none the app can carry. */
private fun plainRule(item: String): RoutingRule? {
    val low = item.trim().lowercase()
    if (low.startsWith("full:") || low.startsWith("keyword:") || low.startsWith("regexp:")) return null
    if (low.startsWith("domain:")) return sellersRule(low.removePrefix("domain:")) as? RoutingRule.Domain
    return sellersRule(low)
}

/** [RoutingRule.parse] is lenient for what a person pastes; a seller's name is no address with a path, port or login. */
private fun sellersRule(raw: String): RoutingRule? {
    val rule = RoutingRule.parse(raw) ?: return null
    if (rule is RoutingRule.Domain && raw.any { it in "/:@?#" || it.isWhitespace() }) return null
    return rule
}

/** The plan for a profile, or null when it asks for nothing and drops nothing. */
internal fun routingPlan(profile: JsonObject, globalProxy: Boolean): ProviderRoutingPlan? {
    val directItems = itemsOf(profile, "DirectSites") + itemsOf(profile, "DirectIp")
    val proxyItems = itemsOf(profile, "ProxySites") + itemsOf(profile, "ProxyIp")
    val blockItems = itemsOf(profile, "BlockSites") + itemsOf(profile, "BlockIp")
    val namesUrl = fileOf(profile, "Geositeurl", ProviderSets.DEFAULT_NAMES_URL)
    val addressesUrl = fileOf(profile, "Geoipurl", ProviderSets.DEFAULT_ADDRESSES_URL)
    var dropped = 0

    val directSetItems = ArrayList<String>()
    val tunnelSetItems = ArrayList<String>()
    val blockSetItems = ArrayList<String>()
    /** [item] into the sets asked of the profile's files, or counted as left out. */
    fun carry(item: String, into: MutableList<String>) {
        val kept = ProviderSets.itemOf(item)
        val fileKnown = when {
            kept == null -> false
            kept.startsWith("geosite:") -> namesUrl != null
            kept.startsWith("geoip:") -> addressesUrl != null
            else -> true
        }
        if (kept == null || !fileKnown || (kept !in into && into.size >= ProviderSets.MAX_ITEMS)) dropped++
        else if (kept !in into) into.add(kept)
    }

    val directSets = directItems.mapNotNull(::setName)
    val proxySets = proxyItems.mapNotNull(::setName)
    var mode: RoutingMode? = null
    var consumed: Set<String> = emptySet()
    if (globalProxy) {
        val named = REGIONS.filter { (_, names) -> directSets.any { it in names } }
        if (named.size == 1) {
            mode = named[0].first
            consumed = named[0].second
        }
    } else if (proxySets.isNotEmpty() && proxySets.all { it in REFILTER }) {
        mode = RoutingMode.BlockedOnly
    }

    var localNetwork = directSets.any { it in COVERED }
    /** Whether the profile gives a file of its own for [set]: what it calls a region need not be what the mode does. */
    fun fromOwnFile(set: String): Boolean =
        if (set.startsWith("geoip:")) addressesUrl != null && addressesUrl != ProviderSets.DEFAULT_ADDRESSES_URL
        else namesUrl != null && namesUrl != ProviderSets.DEFAULT_NAMES_URL
    for (name in directSets) {
        if (name in COVERED || (name in consumed && !fromOwnFile(name))) continue
        carry(name, directSetItems)
    }
    // The local network is always direct, whatever a profile says of it.
    dropped += proxySets.count { it in COVERED }
    val droppedBefore = dropped
    for (name in proxySets) {
        if (name in COVERED || (mode == RoutingMode.BlockedOnly && name in REFILTER)) continue
        carry(name, tunnelSetItems)
    }

    val tunnel = LinkedHashSet<String>()
    for (item in proxyItems) {
        if (setName(item) != null) continue
        val rule = plainRule(item)
        if (rule == null) carry(item, tunnelSetItems) else tunnel.add(rule.text)
    }
    val tunnelLeftOut = dropped - droppedBefore
    val block = LinkedHashSet<String>()
    for (item in blockItems) {
        val set = setName(item)
        if (set != null) {
            if (set in COVERED) dropped++ else carry(set, blockSetItems)
            continue
        }
        val rule = plainRule(item)
        when {
            rule == null -> carry(item, blockSetItems)
            rule is RoutingRule.Cidr && (rule.alwaysDirect() || rule.tooWide()) -> dropped++
            else -> block.add(rule.text)
        }
    }
    val direct = LinkedHashSet<String>()
    val ownTopLevel: Set<String> = mode?.let { REGION_TOP_LEVEL[it] } ?: emptySet()
    for (item in directItems) {
        if (setName(item) != null) continue
        if (item.lowercase().removePrefix("domain:") in ownTopLevel) continue
        val rule = plainRule(item)
        if (rule == null) {
            carry(item, directSetItems)
            continue
        }
        if (rule is RoutingRule.Cidr) {
            if (rule.alwaysDirect()) {
                localNetwork = true
                continue
            }
            if (rule.tooWide()) {
                dropped++
                continue
            }
        }
        direct.add(rule.text)
    }
    // One rule in two lists belongs to the one asked first, and the other gives it up here: an
    // olcRTC room takes the direct ones alone, and a screen counts each once.
    val order = orderOf(profile)
    val lists = mapOf(RouteStep.Block to block, RouteStep.Tunnel to tunnel, RouteStep.Direct to direct)
    val claimed = mutableSetOf<String>()
    for (step in order ?: RouteStep.DEFAULT_ORDER) lists.getValue(step).run {
        removeAll(claimed)
        claimed.addAll(this)
    }
    val cap = ProviderRoutingPlan.MAX_RULES
    if (mode == null && direct.isEmpty() && tunnel.isEmpty() && localNetwork) direct.addAll(LOCAL_NETWORK)
    dropped += maxOf(0, direct.size - cap) + maxOf(0, tunnel.size - cap) + maxOf(0, block.size - cap)
    val sets = ProviderSets(
        namesUrl = namesUrl ?: ProviderSets.DEFAULT_NAMES_URL,
        addressesUrl = addressesUrl ?: ProviderSets.DEFAULT_ADDRESSES_URL,
        updated = textOf(profile, "LastUpdated")?.toLongOrNull()?.takeIf { it > 0 },
        block = blockSetItems,
        tunnel = tunnelSetItems,
        direct = directSetItems
    ).takeUnless { it.isEmpty() }
    val plan = ProviderRoutingPlan(
        mode = mode,
        direct = direct.take(cap),
        tunnel = tunnel.take(cap),
        block = block.take(cap),
        sets = sets,
        order = order.takeIf { sets != null || block.isNotEmpty() || direct.isNotEmpty() && tunnel.isNotEmpty() },
        // With nothing named for the tunnel there would be nothing left of it, and with an item of it
        // left out that item would go straight out: the app's own mode stays.
        onlyListed = !globalProxy && mode == null && (tunnel.isNotEmpty() || tunnelSetItems.isNotEmpty()) &&
            tunnelLeftOut == 0 && tunnel.size <= cap,
        dropped = dropped
    )
    return plan.takeUnless { it.isEmpty() }
}
