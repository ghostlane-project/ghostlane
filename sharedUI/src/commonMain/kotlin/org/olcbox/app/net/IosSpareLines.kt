package org.olcbox.app.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.net.core.CoreConfig

/**
 * `lines.json`: the servers the iPhone's tunnel may go on with when the one it
 * is on stops answering (LineKeeper.swift), written beside `core.json`.
 *
 * Which they are and in what order is [SessionFailover]'s, as on Android: the
 * same list and the same country, never another. Rooms are left out: the
 * extension starts a room from another file and another engine.
 *
 * `core.json` is one document for every line but for the line's own outbound
 * and the head that names a server given by a hostname ([IosHostPin]), so a
 * line is kept as those two texts and the extension puts them in the place of
 * the active line's (SpareLines.swift).
 */
@Serializable
data class IosSpareLines(
    @SerialName("ask") val ask: Ask,
    @SerialName("active") val active: Line,
    @SerialName("others") val others: List<Line>
) {
    /**
     * The login the extension asks its server with. core.json knows it beside
     * the tunnel's own and sends whoever uses it by the line, so the answer is
     * the server's and never that of a site the routing sends straight out.
     */
    @Serializable
    data class Ask(@SerialName("user") val user: String, @SerialName("pass") val pass: String)

    /** [head] and [outbound] letter for letter as `core.json` has them. */
    @Serializable
    data class Line(
        @SerialName("id") val id: String,
        @SerialName("head") val head: String,
        @SerialName("outbound") val outbound: String
    )

    companion object {
        /** A look takes a few seconds for each, and ends after a minute and a half. */
        const val MAX_OTHERS = 12

        /**
         * What is written for a session that starts on [active] as [start], its
         * core.json built with [ask] as the login for the line, or
         * null when it stays on its own server: smart connect is off, the user
         * picked a SOCKS5 proxy, or the list has no other server of the country
         * the core takes.
         */
        fun of(active: LocationEntry, start: IosStart.Core, bundle: LocationBundleV4, ask: SocksLogin): String? {
            val settings = bundle.settings.normalized()
            if (!settings.smartConnect || active.location.kind == LocationKind.Socks) return null
            val others = SessionFailover.candidates(
                active,
                bundle.locations,
                settings.lastKnownGoodTransport[SmartConnect.groupKey(active)]
            )
                .filterIsInstance<SmartConnect.Step.Probe>()
                .mapNotNull { step ->
                    (IosCore.start(step.entry.location.normalized()) as? IosStart.Core)?.let { line(step.entry.storageId, it) }
                }
                .take(MAX_OTHERS)
            if (others.isEmpty()) return null
            return Json.encodeToString(IosSpareLines(Ask(ask.username, ask.password), line(active.storageId, start), others))
        }

        private fun line(id: String, start: IosStart.Core): Line = Line(
            id = id,
            head = start.hostPin?.head() ?: "{",
            outbound = CoreConfig.outbound(start.spec).toString()
        )
    }
}
