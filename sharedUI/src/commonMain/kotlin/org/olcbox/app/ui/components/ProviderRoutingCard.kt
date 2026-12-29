package org.olcbox.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.withProviderPlan
import org.olcbox.app.data.sets.ProviderSetsKeeper
import org.olcbox.app.net.ReadySets
import org.olcbox.app.ui.features.home.components.ListWords
import org.olcbox.app.ui.features.home.components.listTitle
import org.olcbox.app.ui.features.home.components.listWords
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
    val on: Boolean,
    /** Rules for what the list blocks. */
    val blocked: Int = 0,
    /** The sets the profile names, in numbers alone; null when it names none. */
    val sets: Sets? = null,
    /** Only what the profile names goes through the tunnel, at the next start. */
    val onlyListed: Boolean = false,
    /** The list, not the person's own routing, is what sends some traffic straight out. */
    val sendsDirect: Boolean = direct > 0
) {
    /** What the home screen says of traffic the list sends past the tunnel. */
    enum class Past { Part, AllButListed }

    /** Null when the list is switched off or sends nothing past the tunnel. */
    val past: Past?
        get() = when {
            !on -> null
            onlyListed -> Past.AllButListed
            sendsDirect -> Past.Part
            else -> null
        }

    /** How far the profile's sets are here. Which they are is the provider's business. */
    sealed interface Sets {
        /** [count] sets that are not downloaded yet: a start leaves them out. */
        data class Waiting(val count: Int) : Sets

        /** [carried] sets in use, and [missing] their files did not have or that were too large. */
        data class Ready(val carried: Int, val missing: Int) : Sets
    }

    /** What the card says while it is closed: what needs a person's eye first, then what the list does. */
    sealed interface Headline {
        data object ModeNotOffered : Headline
        data class Waiting(val sets: Int) : Headline
        data object OnlyListed : Headline
        data class Adds(val items: Int) : Headline
        /** The mode, said on the row above, is all it asks for. */
        data object ModeAlone : Headline
    }

    val headline: Headline
        get() {
            val waiting = (sets as? Sets.Waiting)?.count ?: 0
            val items = direct + tunnel + blocked + ((sets as? Sets.Ready)?.carried ?: 0)
            return when {
                modeNotOffered -> Headline.ModeNotOffered
                waiting > 0 -> Headline.Waiting(waiting)
                onlyListed -> Headline.OnlyListed
                items > 0 || mode == null -> Headline.Adds(items)
                else -> Headline.ModeAlone
            }
        }

    /** The numbers behind the headline. */
    enum class Count { Direct, Tunnel, Blocked, Sets, SetsMissing, Dropped }

    /** Each number that is not nothing, in the order they are read. */
    fun counts(): List<Pair<Count, Int>> {
        val ready = sets as? Sets.Ready
        return listOf(
            Count.Direct to direct,
            Count.Tunnel to tunnel,
            Count.Blocked to blocked,
            Count.Sets to (ready?.carried ?: 0),
            Count.SetsMissing to (ready?.missing ?: 0),
            Count.Dropped to dropped
        ).filter { it.second > 0 }
    }
}

/**
 * The mode in force while this list is in use: the list's, when its card is on
 * and names one, else the user's [own]. It is the word the screens show for
 * routing; what they edit and save stays [own].
 */
fun ProviderRoutingCard?.modeInForce(own: RoutingMode): RoutingMode = this?.takeIf { it.on }?.mode ?: own

/** The list in use tunnels only what its profile names: said where the screens would say the mode in force. */
fun ProviderRoutingCard?.tunnelsOnlyListed(): Boolean = this != null && on && onlyListed

/**
 * The card for the list [subscription] belongs to, or null when there is
 * nothing to show because the server has no list or its list kept no plan.
 */
internal fun providerRoutingCardFor(
    subscription: SubscriptionMetadata?,
    subscriptionUrl: String?,
    originLink: String?,
    routing: RoutingSettings,
    settings: SubscriptionSettings,
    offered: List<RoutingMode>,
    words: ListWords = ListWords(),
    ready: (ProviderSets?) -> ReadySets? = { null }
): ProviderRoutingCard? {
    if (subscriptionUrl.isNullOrBlank()) return null
    val plan = subscription?.routing?.takeUnless { it.isEmpty() } ?: return null
    val kept = ready(plan.sets)
    val added = routing.withProviderPlan(plan, on = true, offered = offered, ready = kept)
    val planMode = plan.mode
    val named = plan.sets?.let { it.block.size + it.tunnel.size + it.direct.size } ?: 0
    return ProviderRoutingCard(
        // The title helper keeps an encrypted list's, or a hidden one's, address unsaid.
        listName = listTitle(subscription, subscriptionUrl, originLink, words),
        mode = planMode?.takeIf { it in offered },
        modeNotOffered = planMode != null && planMode !in offered,
        direct = (added.directRules.size - routing.directRules.size).coerceAtLeast(0),
        tunnel = (added.tunnelRules.size - routing.tunnelRules.size).coerceAtLeast(0),
        dropped = plan.dropped,
        on = settings.providerRoutingOn(subscriptionUrl),
        blocked = plan.block.size,
        sets = when {
            named == 0 -> null
            kept == null -> ProviderRoutingCard.Sets.Waiting(named)
            else -> ProviderRoutingCard.Sets.Ready(kept.carried, kept.missing)
        },
        onlyListed = added.listed?.onlyListed == true,
        sendsDirect = added.directRules.size > routing.directRules.size ||
            planMode != null && planMode in offered && planMode != RoutingMode.Global && planMode != routing.mode ||
            kept != null && !plan.sets?.direct.isNullOrEmpty()
    )
}

/** [providerRoutingCardFor] the server [entry] of this bundle: the user's own routing and switches are the bundle's. */
internal fun LocationBundleV4.providerRoutingCard(
    entry: LocationEntry?,
    offered: List<RoutingMode>,
    words: ListWords = ListWords(),
    ready: (ProviderSets?) -> ReadySets? = { null }
): ProviderRoutingCard? = providerRoutingCardFor(
    subscription = entry?.metadata?.subscription,
    subscriptionUrl = entry?.subscriptionUrl,
    originLink = entry?.subscriptionOriginLink,
    routing = routing,
    settings = settings,
    offered = offered,
    words = words,
    ready = ready
)

/** [providerRoutingCardFor] the server a screen holds as a row, with the routing and switches it already holds. */
internal fun LocationItem?.providerRoutingCard(
    routing: RoutingSettings,
    settings: SubscriptionSettings,
    offered: List<RoutingMode>,
    words: ListWords = ListWords(),
    ready: (ProviderSets?) -> ReadySets? = { null }
): ProviderRoutingCard? = providerRoutingCardFor(
    subscription = this?.metadata?.subscription,
    subscriptionUrl = this?.subscriptionUrl,
    originLink = this?.subscriptionOriginLink,
    routing = routing,
    settings = settings,
    offered = offered,
    words = words,
    ready = ready
)

/**
 * The selected server's card with a localized list name and the modes this platform offers.
 * [sets] is the keeper of what the profile names, whose files are read again when it has changed them.
 */
@Composable
fun selectedServerProviderRoutingCard(
    selected: LocationItem?,
    routing: RoutingSettings,
    settings: SubscriptionSettings,
    offered: List<RoutingMode>,
    sets: ProviderSetsKeeper? = null
): ProviderRoutingCard? {
    val words = listWords()
    val version = sets?.version?.collectAsState()?.value ?: 0L
    return remember(selected, routing, settings, offered, words, version) {
        selected.providerRoutingCard(
            routing = routing,
            settings = settings,
            offered = offered,
            words = words,
            ready = { sets?.ready(it) }
        )
    }
}
