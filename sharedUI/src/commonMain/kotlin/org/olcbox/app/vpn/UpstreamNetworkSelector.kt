package org.olcbox.app.vpn

internal enum class UpstreamTransport {
    Wifi,
    Cellular,
    Other
}

internal data class UpstreamCandidate(
    val isActive: Boolean,
    val isValidated: Boolean,
    val transport: UpstreamTransport
)

/** How long a network has to stay before a session is moved to it. */
internal object UpstreamSettling {
    /** A phone that leaves a Wi-Fi names several networks in a second: the session is moved once. */
    const val USUAL_MS = 1_500L

    /** For mobile data in the place of a Wi-Fi that is gone: there is nothing to choose between any more. */
    const val AFTER_LOST_WIFI_MS = 400L

    /** The wait for [next]; [previousIsGone] when the system has let go of the network before it. */
    fun waitMs(previous: UpstreamTransport?, previousIsGone: Boolean, next: UpstreamTransport?): Long =
        if (replacesLostWifi(previous, previousIsGone, next)) AFTER_LOST_WIFI_MS else USUAL_MS

    /** Whether mobile data takes the place of a Wi-Fi that is gone, and not of one that is only weaker. */
    fun replacesLostWifi(previous: UpstreamTransport?, previousIsGone: Boolean, next: UpstreamTransport?): Boolean =
        previousIsGone && previous == UpstreamTransport.Wifi && next == UpstreamTransport.Cellular
}

internal object UpstreamNetworkSelector {
    fun selectIndex(candidates: List<UpstreamCandidate>): Int? {
        return candidates.indices.maxByOrNull { priority(candidates[it]) }
    }

    private fun priority(candidate: UpstreamCandidate): Int {
        var score = 0
        if (candidate.isActive) score += 100
        if (candidate.isValidated) score += 50
        score += when (candidate.transport) {
            UpstreamTransport.Wifi -> 20
            UpstreamTransport.Cellular -> 10
            UpstreamTransport.Other -> 0
        }
        return score
    }
}
