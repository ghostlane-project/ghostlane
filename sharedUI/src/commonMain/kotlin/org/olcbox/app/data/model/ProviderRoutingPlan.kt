package org.olcbox.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What a provider's routing profile asks of this app, as far as the app can
 * follow it. The profile's own sets are never fetched: a set is known by its
 * name, and what the app has no list for is only counted in [dropped].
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
    /** How many items of the profile's six lists the plan does not carry. */
    @SerialName("dropped")
    val dropped: Int = 0
) {
    /** Bounded the way the reader bounds it, so that stored data cannot grow past it. */
    fun normalized(): ProviderRoutingPlan = copy(
        direct = direct.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_RULES),
        tunnel = tunnel.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_RULES),
        dropped = dropped.coerceAtLeast(0)
    )

    /** Asks for nothing and drops nothing: not worth keeping. */
    fun isEmpty(): Boolean = mode == null && direct.isEmpty() && tunnel.isEmpty() && dropped == 0

    companion object {
        /** The most rules of each kind a plan carries. */
        const val MAX_RULES = 100
    }
}
