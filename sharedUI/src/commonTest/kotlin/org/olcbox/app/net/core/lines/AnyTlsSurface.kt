package org.olcbox.app.net.core.lines

import org.olcbox.app.net.CoreSurfaceFragment
import org.olcbox.app.net.SurfaceCheck
import org.olcbox.app.net.XrayRustSurface
import org.olcbox.app.net.core.CoreLine

/** What an AnyTLS line's outbound holds: the `anytls` protocol, and `tlsSettings` or `realitySettings`. */
object AnyTlsSurface : CoreSurfaceFragment {
    val ANYTLS = setOf("address", "port", "password", "idleSessionCheckInterval", "idleSessionTimeout", "minIdleSession")

    override val line: CoreLine = AnyTls

    override val protocols: Map<String, SurfaceCheck> = mapOf("anytls" to XrayRustSurface.fields(ANYTLS))

    override val stream: Map<String, SurfaceCheck> = mapOf(
        "tlsSettings" to XrayRustSurface.TLS_SETTINGS,
        "realitySettings" to XrayRustSurface.REALITY_SETTINGS,
    )
}
