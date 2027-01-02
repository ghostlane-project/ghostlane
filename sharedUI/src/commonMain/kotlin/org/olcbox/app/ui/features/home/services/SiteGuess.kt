package org.olcbox.app.ui.features.home.services

import org.olcbox.app.data.model.Routed
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.services.Service
import org.olcbox.app.net.services.Services
import org.olcbox.app.ui.features.home.rules.isLocal
import org.olcbox.app.ui.features.home.rules.registrable

/** What a person most likely means by [host]: the service it is of, else the site somebody took the name of. */
internal fun routedOf(host: String): Routed? {
    val rule = RoutingRule.parse(host)?.takeUnless { isLocal(it.text) } ?: return null
    return Services.ofSite(rule.text)?.let { Routed.Service(it.id) } ?: Routed.Site(registrable(rule.text))
}

/** Whether [typed] is a beginning or a part of what this service is called, in any language. */
internal fun Service.isCalled(typed: String): Boolean =
    (names.values + saidNames).any { it.contains(typed, ignoreCase = true) }

/** How many letters may be wrong in a name that is still taken for a known one. */
private const val SLIPS = 2

/** The names typed most by hand: of each service those with nothing before them. */
private val KNOWN: List<String> by lazy {
    Services.all.flatMap { service ->
        service.sites.filter { it.startsWith(Service.UNDER) }.map { it.removePrefix(Service.UNDER) }.filter { it.count { c -> c == '.' } == 1 }
    }.distinct()
}

/** The known site [typed] is a slip of the finger away from; null where it is one itself, or near none. */
internal fun nearSite(typed: String): String? {
    val site = (RoutingRule.parse(typed) as? RoutingRule.Domain)?.name ?: return null
    if (site.length < 5 || Services.ofSite(site) != null) return null
    return KNOWN.filter { kotlin.math.abs(it.length - site.length) <= SLIPS }
        .map { it to slips(site, it) }.filter { it.second <= SLIPS }.minByOrNull { it.second }?.first
}

/** How many letters have to be changed, put in or taken out to make [b] of [a]. */
private fun slips(a: String, b: String): Int {
    val row = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        var corner = row[0]
        row[0] = i
        for (j in 1..b.length) {
            val above = row[j]
            row[j] = minOf(above + 1, row[j - 1] + 1, corner + if (a[i - 1] == b[j - 1]) 0 else 1)
            corner = above
        }
    }
    return row[b.length]
}
