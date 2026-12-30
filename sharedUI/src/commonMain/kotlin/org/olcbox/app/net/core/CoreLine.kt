package org.olcbox.app.net.core

import kotlinx.serialization.json.JsonObjectBuilder
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.TransportSpec
import org.olcbox.app.net.XhttpExtra
import org.olcbox.app.net.XrayConfig
import org.olcbox.app.net.core.index.coreLineIndex

/**
 * A kind of line the Rust core runs. Each kind is one file under
 * `net/core/lines`, and everything that is the kind's own is in that file:
 * which links are its, why the core would refuse one of them, how a server
 * named by a hostname is pinned to an address, and the outbound it writes.
 * The shared files of `net/core` know no kind; they reach one through this
 * interface and [CoreLines].
 *
 * A kind is added as files and nothing else, so that several can be added at
 * a time: `lines/<Kind>.kt` here, declaring `object <Kind> : CoreLine`;
 * beside the tests `lines/<Kind>Fixture.kt` (its links) and
 * `lines/<Kind>Surface.kt` (what its outbound may hold); and a reference
 * config for each of the fixture's cases. No list names the kinds by hand:
 * the build makes it from the directory (`GenerateCoreIndexTask` in this
 * module's build file), and the tests fail for a kind that came without one
 * of its files (`CoreRegistry`).
 */
interface CoreLine {
    /**
     * The shapes this kind writes, each by its slug: the name its fixture and
     * its reference configs go by.
     */
    val shapes: List<String>

    /**
     * The slug of [spec]'s shape when the link is this kind's, null when it
     * is not. By the link's shape alone: a link the kind refuses
     * ([refusal]) still has its shape.
     */
    fun shape(spec: OutboundSpec): String?

    /**
     * Why the core would refuse [spec], a link of this kind, or null when it
     * takes it. Never a secret: words about the link's shape.
     */
    fun refusal(spec: OutboundSpec): String?

    /**
     * [spec], a link of this kind whose server is named by a hostname, written
     * with [address] for the server. Each place the name was also the wire's
     * (a TLS server name, a Host header) is given the name, so the address
     * replaces only where the connection goes.
     */
    fun pinHost(spec: OutboundSpec, address: String): OutboundSpec

    /**
     * The outbound for [spec], a link of this kind that it does not refuse:
     * `protocol`, `settings` and `streamSettings`. The tag is the caller's.
     */
    fun JsonObjectBuilder.putOutbound(spec: OutboundSpec)
}

/** The kinds of line the Rust core runs, and which of them a link belongs to. */
object CoreLines {
    /** Every kind under `net/core/lines`, by the name of its file: the list the build makes. */
    val all: List<CoreLine> get() = coreLineIndex

    /** The kind [spec] belongs to among [lines], by its shape alone; null when it is no kind's. */
    fun of(spec: OutboundSpec, lines: List<CoreLine> = all): CoreLine? = lines.firstOrNull { it.shape(spec) != null }

    /**
     * [spec] written with [address] for its server, for a line named by a hostname
     * that the caller resolved on the network underneath ([CoreLine.pinHost]). A spec
     * whose host is already an address, or that is no kind's, comes back as it is.
     */
    fun pinHost(spec: OutboundSpec, address: String): OutboundSpec {
        if (XrayConfig.isIpLiteral(spec.host)) return spec
        return of(spec)?.pinHost(spec, address) ?: spec
    }

    /** The address [spec]'s answers come from where that is a second server's (XHTTP's `downloadSettings`), or null. */
    fun downloadServer(spec: OutboundSpec): String? = XhttpExtra.downloadServer(extraOf(spec))

    /** The port that second server is dialled at; null for none. */
    fun downloadPort(spec: OutboundSpec): Int? = XhttpExtra.downloadPort(extraOf(spec))

    private fun extraOf(spec: OutboundSpec): String? =
        ((spec as? OutboundSpec.Vless)?.transport as? TransportSpec.Xhttp)?.extra

    /** The hostnames somebody has to look up before [spec] is dialled: its server's, and its second server's. */
    fun hostnames(spec: OutboundSpec): List<String> =
        listOfNotNull(spec.host.takeIf { it.isNotBlank() && !XrayConfig.isIpLiteral(it) }, downloadName(spec)).distinct()

    /** That second server while it is a hostname, which the caller resolves as it does the first ([pinDownload]); null for none. */
    fun downloadName(spec: OutboundSpec): String? = downloadServer(spec)?.takeIf { !XrayConfig.isIpLiteral(it) }

    /** [spec] with [address] for the second server that [downloadName] named. */
    fun pinDownload(spec: OutboundSpec, address: String): OutboundSpec =
        withExtra(spec) { XhttpExtra.pinDownload(it, address) }

    /** [spec] without its second server. Its own answers too: a session of XHTTP is read wherever it was begun. */
    fun withoutDownload(spec: OutboundSpec): OutboundSpec = withExtra(spec) { XhttpExtra.withoutDownload(it) }

    private fun withExtra(spec: OutboundSpec, change: (String) -> String?): OutboundSpec {
        val xhttp = (spec as? OutboundSpec.Vless)?.transport as? TransportSpec.Xhttp ?: return spec
        return spec.copy(transport = xhttp.copy(extra = xhttp.extra?.let(change)))
    }

    /** [spec] whose relay, when it goes through one, asks [resolvers] for the names on the way to it ([Relay.resolvers]). */
    fun relayResolvers(spec: OutboundSpec, resolvers: List<String>): OutboundSpec {
        val relay = (spec as? OutboundSpec.Hysteria2)?.relay ?: return spec
        return spec.copy(relay = relay.copy(resolvers = resolvers))
    }
}
