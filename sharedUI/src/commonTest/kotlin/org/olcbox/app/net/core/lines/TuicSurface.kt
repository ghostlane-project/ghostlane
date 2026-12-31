package org.olcbox.app.net.core.lines

import org.olcbox.app.net.CoreSurfaceFragment
import org.olcbox.app.net.SurfaceCheck
import org.olcbox.app.net.XrayRustSurface
import org.olcbox.app.net.core.CoreLine

/** What a TUIC line's outbound holds: the `tuic` protocol and `tlsSettings`. */
object TuicSurface : CoreSurfaceFragment {
    val TUIC = setOf("address", "port", "uuid", "password", "congestion", "udpRelayMode", "zeroRtt", "heartbeat")

    override val line: CoreLine = Tuic

    override val protocols: Map<String, SurfaceCheck> = mapOf("tuic" to XrayRustSurface.fields(TUIC))

    override val stream: Map<String, SurfaceCheck> = mapOf("tlsSettings" to XrayRustSurface.TLS_SETTINGS)
}
