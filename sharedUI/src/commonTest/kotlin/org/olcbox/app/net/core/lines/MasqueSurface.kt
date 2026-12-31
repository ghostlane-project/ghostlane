package org.olcbox.app.net.core.lines

import org.olcbox.app.net.CoreSurfaceFragment
import org.olcbox.app.net.SurfaceCheck
import org.olcbox.app.net.XrayRustSurface
import org.olcbox.app.net.core.CoreLine

/** What a MASQUE line's outbound holds: the `masque` protocol, `tlsSettings` and `masqueSettings`. */
object MasqueSurface : CoreSurfaceFragment {
    val MASQUE = setOf("address", "port", "remoteDNS")
    val MASQUE_SETTINGS = setOf("path", "host", "user", "pass", "headers", "warp", "xmux")

    override val line: CoreLine = Masque

    override val protocols: Map<String, SurfaceCheck> = mapOf("masque" to XrayRustSurface.fields(MASQUE))

    override val stream: Map<String, SurfaceCheck> = mapOf(
        "tlsSettings" to XrayRustSurface.TLS_SETTINGS,
        "masqueSettings" to XrayRustSurface.fields(MASQUE_SETTINGS),
    )
}
