package org.olcbox.app.net.core.lines

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreRefusal

/**
 * WireGuard with one peer, as the core's `wireguard` outbound takes it, and
 * AmneziaWG: the same with an `amnezia` object. Nothing of `streamSettings`:
 * WireGuard has a transport of its own.
 */
internal object WireGuard : CoreLine {
    const val PLAIN = "wireguard"
    const val AMNEZIA = "amneziawg"

    override val shapes: List<String> = listOf(PLAIN, AMNEZIA)

    override fun shape(spec: OutboundSpec): String? = when {
        spec !is OutboundSpec.WireGuard -> null
        spec.obfuscated -> AMNEZIA
        else -> PLAIN
    }

    /** What the server's values refuse is in the spec already ([OutboundSpec.WireGuard.unsupported]). */
    override fun refusal(spec: OutboundSpec): String? {
        spec as OutboundSpec.WireGuard
        return CoreRefusal.BROKEN_PORT.takeIf { spec.port !in 1..65535 }
    }

    /** The name is nowhere on the wire: WireGuard knows its peer by the key. */
    override fun pinHost(spec: OutboundSpec, address: String): OutboundSpec =
        (spec as OutboundSpec.WireGuard).copy(host = address)

    override fun JsonObjectBuilder.putOutbound(spec: OutboundSpec) {
        spec as OutboundSpec.WireGuard
        put("protocol", "wireguard")
        putJsonObject("settings") {
            put("secretKey", spec.secretKey)
            if (spec.address.isNotEmpty()) putJsonArray("address") { spec.address.forEach { add(it) } }
            putJsonArray("peers") {
                addJsonObject {
                    put("publicKey", spec.publicKey)
                    spec.preSharedKey?.let { put("preSharedKey", it) }
                    put("endpoint", if (':' in spec.host) "[${spec.host}]:${spec.port}" else "${spec.host}:${spec.port}")
                    spec.keepAlive?.let { if (it.first == it.last) put("keepAlive", it.first) else put("keepAlive", "${it.first}-${it.last}") }
                    if (spec.allowedIps.isNotEmpty()) putJsonArray("allowedIPs") { spec.allowedIps.forEach { add(it) } }
                }
            }
            spec.mtu?.let { put("mtu", it) }
            if (spec.reserved.isNotEmpty()) putJsonArray("reserved") { spec.reserved.forEach { add(it) } }
            if (spec.dns.isNotEmpty()) putJsonArray("remoteDNS") { spec.dns.forEach { add(it) } }
            val amnezia = spec.amnezia?.takeIf { spec.obfuscated }
            if (amnezia != null) {
                putJsonObject("amnezia") {
                    amnezia.numbers.forEach { (name, number) -> if (number != null) put(name, number) }
                    (amnezia.types + amnezia.packets + amnezia.later).forEach { (name, text) -> if (text != null) put(name, text) }
                    amnezia.switches.forEach { (name, on) -> if (on) put(name, true) }
                }
            }
        }
    }
}
