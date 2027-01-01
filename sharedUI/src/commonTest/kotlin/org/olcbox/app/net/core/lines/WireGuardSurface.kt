package org.olcbox.app.net.core.lines

import kotlinx.serialization.json.JsonObject
import org.olcbox.app.net.CoreSurfaceFragment
import org.olcbox.app.net.SurfaceCheck
import org.olcbox.app.net.core.CoreLine

/**
 * What a WireGuard line's outbound holds: the `wireguard` protocol with its
 * peers and AmneziaWG's parameters, and no `streamSettings`.
 */
object WireGuardSurface : CoreSurfaceFragment {
    val WIREGUARD = setOf("secretKey", "address", "peers", "mtu", "reserved", "remoteDNS", "amnezia")
    val PEER = setOf("publicKey", "preSharedKey", "endpoint", "keepAlive", "allowedIPs")
    val AMNEZIA = setOf(
        "jc", "jmin", "jmax", "s1", "s2", "s3", "s4", "h1", "h2", "h3", "h4", "i1", "i2", "i3", "i4", "i5",
        "headerProtectionKey", "contentPaddingAddition", "randomTrailers", "disableCookies",
        "rekeyAfterTime", "rekeyTimeout", "rejectAfterTime", "keepaliveTimeout", "maxHandshakeAttempts",
    )

    private val OUTBOUND: SurfaceCheck = { settings, path ->
        if (settings != null) {
            check(settings, path, WIREGUARD)
            val written = settings as? JsonObject
            written?.get("peers").each("$path.peers") { peer, at -> check(peer, at, PEER) }
            written?.get("amnezia")?.let { check(it, "$path.amnezia", AMNEZIA) }
        }
    }

    override val line: CoreLine = WireGuard

    override val protocols: Map<String, SurfaceCheck> = mapOf("wireguard" to OUTBOUND)

    override val stream: Map<String, SurfaceCheck> = emptyMap()
}
