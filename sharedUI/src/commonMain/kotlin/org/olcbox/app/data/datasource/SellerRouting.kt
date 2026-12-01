package org.olcbox.app.data.datasource

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.XrayConfig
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

private const val ROUTING_OFF = "happ://routing/off"
private val ROUTING_PREFIXES = listOf("happ://routing/onadd/", "happ://routing/add/")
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
 * The rule is `vectors/seller-routing.json`; the profile's geo files are never
 * fetched.
 */
internal fun sellerRouting(header: (String) -> String?, secure: Boolean): SellerRouting {
    if (!secure) return SellerRouting.Silent
    val enable = header("routing-enable")?.trim()?.lowercase()
    if (enable == "0" || enable == "false") return SellerRouting.TakenDown
    val link = header("routing") ?: return SellerRouting.Silent
    val token = link.trim().split(Regex("\\s+")).first()
    if (token.isEmpty() || token.length > SELLER_ROUTING_LINK_MAX) return SellerRouting.Silent
    if (token.equals(ROUTING_OFF, ignoreCase = true)) return SellerRouting.TakenDown
    val prefix = ROUTING_PREFIXES.firstOrNull { token.startsWith(it, ignoreCase = true) } ?: return SellerRouting.Silent
    val profile = routingProfile(token.substring(prefix.length)) ?: return SellerRouting.Silent
    val globalProxy = globalProxyOf(profile) ?: return SellerRouting.Silent
    val plan = routingPlan(profile, globalProxy) ?: return SellerRouting.TakenDown
    return SellerRouting.Plan(plan)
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

private val PRIVATE_CIDRS: List<RoutingRule.Cidr> =
    XrayConfig.PRIVATE_RANGES.mapNotNull { RoutingRule.parse(it) as? RoutingRule.Cidr }

private fun RoutingRule.Cidr.alwaysDirect(): Boolean = PRIVATE_CIDRS.any { isWithin(it) }

private fun RoutingRule.Cidr.tooWide(): Boolean = prefixLength < if (isIpv6) 16 else 8

/** The plan for a profile, or null when it asks for nothing and drops nothing. */
private fun routingPlan(profile: JsonObject, globalProxy: Boolean): ProviderRoutingPlan? {
    val directItems = itemsOf(profile, "DirectSites") + itemsOf(profile, "DirectIp")
    val proxyItems = itemsOf(profile, "ProxySites") + itemsOf(profile, "ProxyIp")
    var dropped = itemsOf(profile, "BlockSites").size + itemsOf(profile, "BlockIp").size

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
    for (name in directSets) {
        if (name in COVERED || name in consumed) continue
        dropped++
    }
    for (name in proxySets) {
        if (mode == RoutingMode.BlockedOnly && name in REFILTER) continue
        dropped++
    }

    val tunnel = ArrayList<String>()
    for (item in proxyItems) {
        if (setName(item) != null) continue
        val rule = plainRule(item)
        if (rule == null) dropped++ else if (rule.text !in tunnel) tunnel.add(rule.text)
    }
    val direct = ArrayList<String>()
    val ownTopLevel: Set<String> = mode?.let { REGION_TOP_LEVEL[it] } ?: emptySet()
    for (item in directItems) {
        if (setName(item) != null) continue
        if (item.lowercase().removePrefix("domain:") in ownTopLevel) continue
        val rule = plainRule(item)
        if (rule == null) {
            dropped++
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
        if (rule.text in tunnel || rule.text in direct) continue
        direct.add(rule.text)
    }
    if (mode == null && direct.isEmpty() && tunnel.isEmpty() && localNetwork) direct.addAll(LOCAL_NETWORK)
    val cap = ProviderRoutingPlan.MAX_RULES
    dropped += maxOf(0, direct.size - cap) + maxOf(0, tunnel.size - cap)
    if (mode == null && direct.isEmpty() && tunnel.isEmpty() && dropped == 0) return null
    return ProviderRoutingPlan(mode = mode, direct = direct.take(cap), tunnel = tunnel.take(cap), dropped = dropped)
}
