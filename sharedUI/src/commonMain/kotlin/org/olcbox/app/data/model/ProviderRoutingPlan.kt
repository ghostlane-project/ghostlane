package org.olcbox.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.olcbox.app.net.ListedSets
import org.olcbox.app.net.ReadySets

/**
 * What a provider's routing profile asks of this app, as far as the app can
 * follow it. A set the app has a list for is known by its name and becomes
 * part of the [mode]; the others are in [sets], to be downloaded from the
 * profile's files. What the app cannot carry is only counted in [dropped].
 *
 * It is kept with the list and combined with the user's own routing at the
 * start of the tunnel (see `withProviderPlan`). It never names Global: a null
 * [mode] means the user's own mode stays.
 */
@Serializable
data class ProviderRoutingPlan(
    @SerialName("mode")
    val mode: RoutingMode? = null,
    /** Rules to send direct, each in `RoutingRule.text`'s spelling, in the profile's order. */
    @SerialName("direct")
    val direct: List<String> = emptyList(),
    /** Rules to send through the tunnel, in the same spelling. */
    @SerialName("tunnel")
    val tunnel: List<String> = emptyList(),
    /** Rules for what is not to be reached at all, in the same spelling. */
    @SerialName("block")
    val block: List<String> = emptyList(),
    /** The sets the profile names beyond the app's own; null when it names none. */
    @SerialName("sets")
    val sets: ProviderSets? = null,
    /** The order the profile's three lists are asked in; null is [RouteStep.DEFAULT_ORDER]. */
    @SerialName("order")
    val order: List<RouteStep>? = null,
    /**
     * Only what the profile sends through the tunnel rides it, and everything it
     * does not name goes straight out (`GlobalProxy` off).
     */
    @SerialName("only_listed")
    val onlyListed: Boolean = false,
    /** How many items of the profile's six lists the plan does not carry. */
    @SerialName("dropped")
    val dropped: Int = 0
) {
    /** Bounded the way the reader bounds it, so that stored data cannot grow past it. */
    fun normalized(): ProviderRoutingPlan = copy(
        direct = direct.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_RULES),
        tunnel = tunnel.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_RULES),
        block = block.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_RULES),
        sets = sets?.normalized()?.takeUnless { it.isEmpty() },
        order = order?.takeIf { it.size == RouteStep.entries.size && it.toSet().size == it.size && it != RouteStep.DEFAULT_ORDER },
        dropped = dropped.coerceAtLeast(0)
    )

    /** Asks for nothing and drops nothing: not worth keeping. */
    fun isEmpty(): Boolean = mode == null && direct.isEmpty() && tunnel.isEmpty() && block.isEmpty() &&
        (sets == null || sets.isEmpty()) && dropped == 0

    /**
     * What a tunnel's rules take from this plan beside its mode and its plain
     * rules, with what is kept of its sets on this device ([ready]); null when
     * there is nothing, which plain rules of one step are: rules of two are
     * asked in the plan's order, and a name may stand under another. "Only what the profile names" holds only once every set
     * it sends through the tunnel is here: without one of them it would send
     * straight out what the provider meant to be tunnelled.
     */
    fun listed(ready: ReadySets?): ListedSets? {
        val only = onlyListed && if (sets?.tunnel.isNullOrEmpty()) tunnel.isNotEmpty() else ready?.wholeTunnel == true
        val listed = ListedSets(order = order ?: RouteStep.DEFAULT_ORDER, block = block, ready = ready, onlyListed = only)
        return listed.takeIf { only || block.isNotEmpty() || it.fileKey != null || direct.isNotEmpty() && tunnel.isNotEmpty() }
    }

    companion object {
        /** The most rules of each kind a plan carries. */
        const val MAX_RULES = 100
    }
}
