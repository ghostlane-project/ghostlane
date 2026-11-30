package org.olcbox.app.ui.components

import androidx.compose.runtime.Composable
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.withProviderPlan
import org.olcbox.app.ui.features.home.components.ListWords
import org.olcbox.app.ui.features.home.components.listTitle
import org.olcbox.app.ui.features.home.components.listWords
import org.olcbox.app.ui.features.home.providerRoutingFollowed
import org.olcbox.app.ui.features.locations.LocationItem

/**
 * What the routing screen says of the routing profile a provider sent with a
 * server list. Pure, so that the screen only draws it and a test can read it.
 *
 * The counts are what a start takes on top of the user's own routing, worked
 * out by the same function the start uses ([withProviderPlan]) and not by a
 * second copy of its rule.
 */
data class ProviderRoutingCard(
    /** The list's name as the app shows it elsewhere; never its address. */
    val listName: String,
    /** The mode the plan names, only when this platform offers it. */
    val mode: RoutingMode?,
    /** The plan names a mode this platform does not have; the user's own stays. */
    val modeNotOffered: Boolean,
    /** Rules sent direct that a start adds: the plan's, less what the user's own rules already decide. */
    val direct: Int,
    /** Rules sent through the tunnel that a start adds. */
    val tunnel: Int,
    /** Items of the profile the app does not follow. */
    val dropped: Int,
    /** The user's own switch for this list. */
    val on: Boolean
)

/**
 * The mode in force while this list is in use: the list's, when its card is on
 * and names one, else the user's [own]. It is the word the screens show for
 * routing; what they edit and save stays [own].
 */
fun ProviderRoutingCard?.modeInForce(own: RoutingMode): RoutingMode = this?.takeIf { it.on }?.mode ?: own

/**
 * The card for the list [subscription] belongs to, or null when there is
 * nothing to show: the platform does not follow a provider's routing
 * ([followed] false, the iPhone), the server has no list, or its list kept no
 * plan.
 */
internal fun providerRoutingCardFor(
    subscription: SubscriptionMetadata?,
    subscriptionUrl: String?,
    originLink: String?,
    routing: RoutingSettings,
    settings: SubscriptionSettings,
    offered: List<RoutingMode>,
    followed: Boolean,
    words: ListWords = ListWords()
): ProviderRoutingCard? {
    if (!followed) return null
    if (subscriptionUrl.isNullOrBlank()) return null
    val plan = subscription?.routing?.takeUnless { it.isEmpty() } ?: return null
    val added = routing.withProviderPlan(plan, on = true, offered = offered)
    val planMode = plan.mode
    return ProviderRoutingCard(
        // The title helper keeps an encrypted list's, or a hidden one's, address unsaid.
        listName = listTitle(subscription, subscriptionUrl, originLink, words),
        mode = planMode?.takeIf { it in offered },
        modeNotOffered = planMode != null && planMode !in offered,
        direct = (added.directRules.size - routing.directRules.size).coerceAtLeast(0),
        tunnel = (added.tunnelRules.size - routing.tunnelRules.size).coerceAtLeast(0),
        dropped = plan.dropped,
        on = settings.providerRoutingOn(subscriptionUrl)
    )
}

/** [providerRoutingCardFor] the server [entry] of this bundle: the user's own routing and switches are the bundle's. */
internal fun LocationBundleV4.providerRoutingCard(
    entry: LocationEntry?,
    offered: List<RoutingMode>,
    followed: Boolean,
    words: ListWords = ListWords()
): ProviderRoutingCard? = providerRoutingCardFor(
    subscription = entry?.metadata?.subscription,
    subscriptionUrl = entry?.subscriptionUrl,
    originLink = entry?.subscriptionOriginLink,
    routing = routing,
    settings = settings,
    offered = offered,
    followed = followed,
    words = words
)

/** [providerRoutingCardFor] the server a screen holds as a row, with the routing and switches it already holds. */
internal fun LocationItem?.providerRoutingCard(
    routing: RoutingSettings,
    settings: SubscriptionSettings,
    offered: List<RoutingMode>,
    followed: Boolean,
    words: ListWords = ListWords()
): ProviderRoutingCard? = providerRoutingCardFor(
    subscription = this?.metadata?.subscription,
    subscriptionUrl = this?.subscriptionUrl,
    originLink = this?.subscriptionOriginLink,
    routing = routing,
    settings = settings,
    offered = offered,
    followed = followed,
    words = words
)

/**
 * The card for the server the home screen has selected, with the list's name in
 * the user's language and this platform's answer on whether it follows a
 * provider's routing. What the Android and desktop sheets pass to the routing
 * screen; the iPhone does not ask.
 */
@Composable
fun selectedServerProviderRoutingCard(
    selected: LocationItem?,
    routing: RoutingSettings,
    settings: SubscriptionSettings,
    offered: List<RoutingMode>
): ProviderRoutingCard? = selected.providerRoutingCard(
    routing = routing,
    settings = settings,
    offered = offered,
    followed = providerRoutingFollowed(),
    words = listWords()
)
