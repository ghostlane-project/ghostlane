package org.olcbox.app.net.core.lines

import org.olcbox.app.net.CoreSurfaceFragment
import org.olcbox.app.net.SurfaceCheck
import org.olcbox.app.net.XrayRustSurface
import org.olcbox.app.net.core.CoreLine

/**
 * What a SOCKS5 line's outbound holds: the `socks` protocol with one flattened
 * server, and no stream settings. The list is copied from the core's
 * `surface.rs` (SOCKS_OUTBOUND), at the commit [XrayRustSurface] names; the
 * writer uses four of its fields.
 */
object SocksSurface : CoreSurfaceFragment {
    val SOCKS = setOf("address", "port", "user", "pass", "level", "email", "servers")

    override val line: CoreLine = Socks

    override val protocols: Map<String, SurfaceCheck> = mapOf("socks" to XrayRustSurface.fields(SOCKS))

    override val stream: Map<String, SurfaceCheck> = emptyMap()
}
