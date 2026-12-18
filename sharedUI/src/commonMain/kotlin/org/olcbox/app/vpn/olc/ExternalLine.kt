package org.olcbox.app.vpn.olc

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What the app says to the external module slot (iosApp/Tests/ExtModule/glext.h),
 * the parts that need no library: the start config, the login of the loopback
 * port, the answers of the protect callback and the events. The iPhone's twin
 * is `ExtModule.configJSON` and `ExtModule.freshLogin` in ExtModule.swift.
 *
 * ai-generated: the whole file.
 */
object ExternalLine {
    /** Answers of the slot's calls. */
    const val OK = 0
    const val REFUSED = 1
    const val BAD_CALL = 2

    /** Kinds of `glext_set_events`. */
    const val EVENT_READY = 1
    const val EVENT_REFUSED = 2
    const val EVENT_ENDED = 3

    /** As long as the olcRTC client is given: the app waits 45 s for the tunnel. */
    const val READY_TIMEOUT_MS = 35_000L

    /** How long a stop may take before the line is abandoned to the process. */
    const val STOP_TIMEOUT_MS = 5_000L

    /** The module's directory, inside the app's own files. */
    const val STATE_DIRECTORY = "ext-module"

    /** Why a start fails when the module gave no sentence of its own. */
    const val COULD_NOT_START = "the external module could not start the line"

    /**
     * What the protect callback returns for the service's answer: 0 lets the
     * module use the socket, anything else refuses it.
     */
    fun protectAnswer(protected: Boolean): Int = if (protected) 0 else 1

    /** The sentence a log level of the slot (0 error .. 3 debug) is written with. */
    fun levelName(level: Int): String = when (level) {
        0 -> "error"
        1 -> "warn"
        2 -> "info"
        else -> "debug"
    }

    /**
     * The name servers to pass on: the IPv4 and IPv6 literals among [servers],
     * trimmed, without a zone, each once, in order. Empty when none is a literal.
     */
    fun dnsServers(servers: List<String>): List<String> =
        servers.map { it.trim().substringBefore('%') }
            .filter { it.isNotEmpty() && (isIpv4(it) || isIpv6(it)) }
            .distinct()

    /**
     * The config of `glext_start`: the link's four fields as the app parsed
     * them, passed on unread, the loopback port with its login, the module's
     * own directory and, when any is known, the name servers.
     */
    fun configJson(
        provider: String,
        transport: String,
        room: String,
        key: String,
        socksPort: Int,
        socksUser: String,
        socksPass: String,
        stateDir: String,
        dns: List<String> = emptyList()
    ): String {
        val servers = dnsServers(dns)
        val fields = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        if (servers.isNotEmpty()) fields["dns"] = JsonArray(servers.map { JsonPrimitive(it) })
        fields["line"] = JsonObject(
            linkedMapOf(
                "key" to JsonPrimitive(key),
                "provider" to JsonPrimitive(provider),
                "room" to JsonPrimitive(room),
                "transport" to JsonPrimitive(transport)
            )
        )
        fields["socks_pass"] = JsonPrimitive(socksPass)
        fields["socks_port"] = JsonPrimitive(socksPort)
        fields["socks_user"] = JsonPrimitive(socksUser)
        fields["state_dir"] = JsonPrimitive(stateDir)
        return JsonObject(fields).toString()
    }

    /**
     * A login for the loopback port, made up for one start: 32 hex characters
     * each, inside the slot's 1 to 255 bytes. [nextByte] is a secure source.
     */
    fun freshLogin(nextByte: () -> Int): Pair<String, String> {
        fun hex(): String = buildString {
            repeat(16) {
                val byte = nextByte() and 0xff
                append("0123456789abcdef"[byte shr 4]).append("0123456789abcdef"[byte and 0xf])
            }
        }
        return hex() to hex()
    }

    private fun isIpv4(text: String): Boolean {
        val parts = text.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' } && part.toInt() <= 255
        }
    }

    private fun isIpv6(text: String): Boolean {
        if (':' !in text || text.length > 45) return false
        if (!text.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) return false
        val doubles = text.windowed(2).count { it == "::" }
        if (doubles > 1 || ":::" in text) return false
        val groups = text.split(':')
        val tail = groups.last()
        val tailIsV4 = '.' in tail
        if (tailIsV4 && !isIpv4(tail)) return false
        val body = if (tailIsV4) groups.dropLast(1) else groups
        val words = body.filter { it.isNotEmpty() }
        if (words.any { it.length > 4 || '.' in it }) return false
        val count = words.size + if (tailIsV4) 2 else 0
        return if (doubles == 1) count < 8 else count == 8 && body.none { it.isEmpty() }
    }
}
