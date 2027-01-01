package org.olcbox.app.data.datasource

import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.ListGroupsLimits
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.repository.RefusedLines
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.ServerAddress
import org.olcbox.app.net.ServerConfigs
import org.olcbox.app.net.WgQuick
import org.olcbox.app.net.serverName
import org.olcbox.app.vpn.rooms.OlcrtcServerKey

/** The most servers one list brings in; a list may name more, and the rest are left out. */
internal const val MAX_LIST_SERVERS = 2_000

private val LINK_SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://")

internal data class ParsedImport(
    val bundle: LocationBundleV4,
    val mode: ImportMode,
    /** The list named more than [MAX_LIST_SERVERS] servers. */
    val leftOut: Boolean = false,
    /** Lines with a link that brought no server. */
    val refusedLines: RefusedLines = RefusedLines(),
    /** What a fetched Clash config says of its groups; null for anything else. */
    val groups: ListGroups? = null
)

internal enum class ImportMode {
    Additive,

    /** A saved bundle: it may replace entries, and keeps what each says of its list. */
    Restore
}

/** Storage ids already taken. A name shared by many servers is numbered without counting from 2 for each. */
internal class StorageIds(private val used: MutableSet<String> = mutableSetOf()) {
    private val next = HashMap<String, Int>()

    fun add(id: String): Boolean = used.add(id)

    fun take(base: String): String {
        val normalizedBase = base.storageSlug()
        var candidate = normalizedBase
        var suffix = next[normalizedBase] ?: 2
        while (!used.add(candidate)) {
            candidate = "${normalizedBase}_$suffix"
            suffix += 1
        }
        next[normalizedBase] = suffix
        return candidate
    }
}

private const val OLCRTC_URI_PREFIX = "olcrtc://"
private const val UTF8_BOM = "\uFEFF"

internal fun String.normalizedImportText(): String = trim().removePrefix(UTF8_BOM).trim()

internal fun LocationConfig.storageSlug(): String = displayName().ifBlank { id }.storageSlug()

internal fun String.storageSlug(): String =
    lowercase()
        .replace(Regex("[^a-z0-9_-]+"), "_")
        .trim('_')
        .take(32)
        .ifBlank { "location" }

private fun firstNotBlank(vararg values: String?): String = values.firstOrNull { !it.isNullOrBlank() } ?: ""

private fun SubscriptionMetadata?.withSubscriptionInterval(hours: Int?): SubscriptionMetadata? {
    if (hours == null) return this
    return (this ?: SubscriptionMetadata()).copy(updateIntervalHours = hours).normalized()
}

internal fun LocationMetadata?.withSubscriptionInterval(hours: Int?): LocationMetadata? {
    if (hours == null) return this
    val subscription = (this?.subscription ?: SubscriptionMetadata()).copy(updateIntervalHours = hours)
    return (this ?: LocationMetadata()).copy(subscription = subscription).normalized()
}

/**
 * Text that holds servers, read into entries: links, olcRTC lines, whole configs
 * of other clients and a saved bundle. Nothing is fetched and nothing stored, so
 * the question before an import reads the same servers the import would take.
 * Its time grows with the size of the text.
 */
internal object ListReader {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
        explicitNulls = false
    }

    private data class ParsedOlcRtcUri(
        val location: LocationConfig,
        val mimo: String? = null,
        /** What the link asked for, when the room will run over something else. */
        val requestedTransport: String? = null
    )

    /**
     * [text] as entries, at most [MAX_LIST_SERVERS] of them. [subscriptionUrl] is
     * the address it was fetched from. A server on the device itself is taken only
     * from a single line a person brought, and from their own saved copy when
     * they [restore] it: never from a list. [fragment] is what the list asks
     * for each link that says nothing of its own ([withFragment]).
     */
    fun read(
        text: String,
        subscriptionUrl: String? = null,
        updateIntervalHours: Int? = null,
        restore: Boolean = false,
        fragment: String? = null
    ): ParsedImport? {
        val parsed = parse(text, subscriptionUrl, updateIntervalHours, fragment) ?: return null
        if (restore && parsed.mode == ImportMode.Restore) return parsed.limited()
        val all = parsed.bundle.locations
        if (subscriptionUrl == null && all.size == 1) return parsed
        val kept = all.filterNot { ServerAddress.isThisDevice(it.location) }
        if (kept.isEmpty()) return null
        return parsed.copy(
            bundle = parsed.bundle.copy(activeLocationId = kept.first().storageId, locations = kept),
            refusedLines = parsed.refusedLines.copy(thisDevice = all.size - kept.size)
        ).limited()
    }

    private fun ParsedImport.limited(): ParsedImport {
        if (bundle.locations.size <= MAX_LIST_SERVERS) return this
        return copy(bundle = bundle.copy(locations = bundle.locations.take(MAX_LIST_SERVERS)), leftOut = true)
    }

    /** olcRTC and link lines of [text] together, under ids of their own. */
    private fun lines(
        text: String,
        subscriptionUrl: String?,
        updateIntervalHours: Int?,
        fragment: String?
    ): LocationBundleV4? {
        val ids = StorageIds()
        val olc = parseOlcRtcText(text, ids, subscriptionUrl, updateIntervalHours)
        val sb = parseSingBoxText(text, ids, subscriptionUrl, fragment)
        return when {
            olc != null && sb != null -> olc.copy(locations = olc.locations + sb.locations)
            olc != null -> olc
            else -> sb
        }
    }

    private fun parse(
        text: String,
        subscriptionUrl: String?,
        updateIntervalHours: Int?,
        fragment: String?
    ): ParsedImport? {
        // Scheme dispatch: a subscription body may mix olcrtc:// lines with
        // xray-side vless://+hysteria2:// lines. Parse each family and merge so a
        // single import yields all locations (olcrtc entries first).
        lines(text, subscriptionUrl, updateIntervalHours, fragment)?.let { return fromLines(it, text) }

        // Standard subscription format (Happ / v2rayNG): the whole body is base64
        // of the scheme-line list. Only reached when direct parsing found nothing,
        // and the codec only accepts decodes that contain scheme links.
        SubscriptionBodyCodec.decodeBase64(text)?.let { decoded ->
            lines(decoded, subscriptionUrl, updateIntervalHours, fragment)?.let { return fromLines(it, decoded) }
        }

        // A list that is whole configs of another client (Xray's JSON, sing-box's):
        // its servers as links.
        val names = HashMap<String, String>()
        ServerConfigs.linksOf(text, names)?.let { links ->
            val joined = links.joinToString("\n")
            return parseSingBoxText(joined, StorageIds(), subscriptionUrl, fragment, names)?.let { fromLines(it, joined) }
        }

        if (!text.startsWith("{") || !text.endsWith("}")) return null

        val root = runCatching {
            json.parseToJsonElement(text).jsonObject
        }.getOrNull() ?: return null

        parseBundle(root, subscriptionUrl, updateIntervalHours)?.let {
            return ParsedImport(it, ImportMode.Restore)
        }

        return parseSingleLocation(root, null, subscriptionUrl)?.let {
            ParsedImport(
                LocationBundleV4(
                    activeLocationId = it.storageId,
                    locations = listOf(
                        it.copy(
                            metadata = it.metadata.withSubscriptionInterval(updateIntervalHours)
                        ).normalized()
                    )
                ),
                ImportMode.Additive
            )
        }
    }

    private fun fromLines(bundle: LocationBundleV4, text: String) =
        ParsedImport(bundle, ImportMode.Additive, refusedLines = refusedIn(text))

    /**
     * The lines of [text] that are links and are no server: of a kind nothing
     * here reads, or of one it reads and cannot. Words around the links, the
     * list's own `#` lines and web addresses are not counted, and neither is
     * the placeholder a panel writes in place of a list.
     */
    private fun refusedIn(text: String): RefusedLines {
        var notSupported = 0
        var damaged = 0
        val left = WgQuick.Left()
        text.lineSequence().map { it.normalizedImportText() }.forEach { line ->
            val scheme = LINK_SCHEME.find(line)?.groupValues?.get(1)?.lowercase() ?: return@forEach
            when {
                scheme == "http" || scheme == "https" -> Unit
                // A routing profile on a line of its own is the list's header, not a server.
                isRoutingLine(line) -> Unit
                // An encrypted line is one this build does not open, not a broken one.
                line.startsWith(OLCRTC_URI_PREFIX) -> if (parseOlcRtcUri(line) == null) {
                    if (line.startsWith("${OLCRTC_URI_PREFIX}crypt1/")) notSupported++ else damaged++
                }
                !LinkParser.supports(line) -> notSupported++
                line.startsWith("socks") && isPlaceholderLine(line) -> Unit
                line.startsWith(WgQuick.VPN_SCHEME) -> {
                    val held = WgQuick.linksOfKey(line, left)
                    // One past what a list may hold is left out, and is not a broken one.
                    if (held == null || held.isNotEmpty() && LinkParser.parse(held.first()) == null) damaged++
                }
                LinkParser.parse(line) == null -> damaged++
            }
        }
        return RefusedLines(notSupported = notSupported, damaged = damaged)
    }

    private fun outboundToLocation(spec: OutboundSpec, rawLine: String): LocationConfig {
        val kind = when (spec) {
            is OutboundSpec.Vless -> LocationKind.Vless
            is OutboundSpec.Hysteria2 -> LocationKind.Hysteria2
            is OutboundSpec.Trojan -> LocationKind.Trojan
            is OutboundSpec.Shadowsocks -> LocationKind.Shadowsocks
            is OutboundSpec.Vmess -> LocationKind.Vmess
            is OutboundSpec.Socks -> LocationKind.Socks
            is OutboundSpec.Tuic -> LocationKind.Tuic
            is OutboundSpec.AnyTls -> LocationKind.AnyTls
            is OutboundSpec.WireGuard -> LocationKind.WireGuard
            is OutboundSpec.Masque -> LocationKind.Masque
        }
        // A list made for another client may write a caption behind the name; a
        // link that says the caption and no name is named by its host.
        val said = serverName(spec.tag)
        return LocationConfig(
            name = said.name.ifBlank { spec.host },
            id = "${spec.host}:${spec.port}", // stable-ish identity for the storage slug
            key = "",
            kind = kind,
            rawLink = rawLine.trim(),
            caption = said.caption.orEmpty()
        )
    }

    private fun parseSingBoxText(
        text: String,
        ids: StorageIds,
        subscriptionUrl: String? = null,
        fragment: String? = null,
        /** What a Clash config calls the server of a link ([LocationEntry.listName]). */
        listNames: Map<String, String> = emptyMap()
    ): LocationBundleV4? {
        // The WireGuard servers already read, so that one written in two forms is one row.
        val servers = HashSet<Any>()
        val left = WgQuick.Left()
        val entries = text.lineSequence()
            .map { it.normalizedImportText() }
            .filter { line -> LinkParser.supports(line) }
            // A `vpn://` key holds a file, which may name several servers, and so does a
            // WireGuard link that is one in base64. One that holds none stays a line, to be
            // counted as one that brought no server.
            .flatMap { line -> WgQuick.linksOfKey(line, left)?.asSequence() ?: sequenceOf(line) }
            // A panel that turns a device away writes its reason as a socks line
            // at an address no server has (PlaceholderRefusal). Where the answer
            // is no refusal by its headers, the line is no server either.
            .filterNot { line -> line.startsWith("socks") && isPlaceholderLine(line) }
            // The name goes with the line as the config made it, before the list's fragment changes it.
            .map { line ->
                val called = listNames[line]?.takeIf { it.length <= ListGroupsLimits.NAME }
                (if (fragment == null) line else withFragment(line, fragment)) to called
            }
            .mapNotNull { (line, listName) ->
                val spec = LinkParser.parse(line) ?: return@mapNotNull null
                val server = (spec as? OutboundSpec.WireGuard)?.sameServerAs()
                if (server != null && !servers.add(server)) return@mapNotNull null
                val location = outboundToLocation(spec, line).normalized()
                val base = location.storageSlug().ifBlank { location.name }
                val storageId = ids.take("imported_$base")
                LocationEntry.from(
                    storageId = storageId,
                    location = location,
                    subscriptionUrl = subscriptionUrl,
                    metadata = null
                ).copy(listName = listName)
            }
            // One past the limit, to know that there was more.
            .take(MAX_LIST_SERVERS + 1)
            .toList()
        if (entries.isEmpty()) return null
        return LocationBundleV4(
            activeLocationId = entries.firstOrNull()?.storageId,
            locations = entries
        )
    }


    private fun parseBundle(
        root: JsonObject,
        subscriptionUrl: String? = null,
        updateIntervalHours: Int? = null
    ): LocationBundleV4? {
        val locationsElement = root["locations"] ?: return null

        val locations = runCatching {
            locationsElement.jsonArray
        }.getOrNull()?.asSequence()?.take(MAX_LIST_SERVERS + 1)?.mapNotNull { element ->
            val item = element.jsonObjectOrNull() ?: return@mapNotNull null

            decodeLocationEntry(item, subscriptionUrl)?.let {
                return@mapNotNull it.copy(
                    metadata = it.metadata.withSubscriptionInterval(updateIntervalHours)
                ).normalized()
            }

            val storageId = item.string("storage_id")
                ?: item.string("storageId")
                ?: item.string("id")?.let { "imported_${it.storageSlug()}" }

            parseSingleLocation(item, storageId, subscriptionUrl)?.let { entry ->
                entry.copy(
                    metadata = entry.metadata.withSubscriptionInterval(updateIntervalHours)
                ).normalized()
            }
        }?.toList() ?: return null

        val version = (root["version"] as? JsonPrimitive)?.intOrNull ?: 3
        if (version < 3 && locations.isEmpty()) return null

        return LocationBundleV4(
            activeLocationId = root.string("active_location_id")
                ?: root.string("activeLocationId"),
            locations = locations
        )
    }

    fun parseSingleLocation(
        text: String,
        fallbackStorageId: String?,
        subscriptionUrl: String? = null
    ): LocationEntry? {
        val root = runCatching {
            json.parseToJsonElement(text).jsonObject
        }.getOrNull() ?: return null

        parseBundle(root, subscriptionUrl)?.let { bundle ->
            return bundle.normalized().locations.firstOrNull()
        }

        return parseSingleLocation(root, fallbackStorageId, subscriptionUrl)
    }

    private fun parseSingleLocation(
        root: JsonObject,
        fallbackStorageId: String?,
        subscriptionUrl: String? = null
    ): LocationEntry? {
        decodeLocationEntry(root, subscriptionUrl)?.let { return it }

        val source = root["location"]?.jsonObjectOrNull()
            ?: root["hysteria"]?.jsonObjectOrNull()
            ?: root

        val provider = firstNotBlank(
            source.string("auth_provider"),
            source.string("authProvider"),
            source.string("bypass_provider"),
            source.string("bypassProvider"),
            source.string("provider"),
            root["turn"]?.jsonObjectOrNull()?.string("type"),
            root.string("auth_provider"),
            root.string("authProvider"),
            root.string("bypass_provider"),
            root.string("bypassProvider"),
            root.string("provider")
        )

        val transportArgs = firstNotBlank(
            source.string("transport_args"),
            source.string("transportArgs"),
            source.string("args"),
            root.string("transport_args"),
            root.string("transportArgs"),
            root.string("args")
        )

        val vp8Fps = firstInt(
            source.int("vp8_fps"),
            source.int("vp8Fps"),
            root.int("vp8_fps"),
            root.int("vp8Fps"),
            transportArgInt(transportArgs, "-vp8-fps")
        ) ?: LocationConfig.DEFAULT_VP8_FPS

        val vp8Batch = firstInt(
            source.int("vp8_batch"),
            source.int("vp8Batch"),
            root.int("vp8_batch"),
            root.int("vp8Batch"),
            transportArgInt(transportArgs, "-vp8-batch")
        ) ?: LocationConfig.DEFAULT_VP8_BATCH

        val location = LocationConfig(
            name = firstNotBlank(source.string("name"), root.string("name")),
            id = firstNotBlank(
                source.string("id"),
                source.string("room_id"),
                source.string("server"),
                root.string("id")
            ),
            key = firstNotBlank(
                source.string("key"),
                source.string("encryption_key"),
                source.string("password"),
                root.string("key")
            ),
            bypassProvider = provider,
            transport = firstNotBlank(
                source.string("transport"),
                root.string("transport"),
                if (transportArgs.isNotBlank()) LocationConfig.TRANSPORT_VP8CHANNEL else null
            ),
            vp8Fps = vp8Fps,
            vp8Batch = vp8Batch,
            serverKey = firstNotBlank(source.string("server_key"), root.string("server_key"))
        ).normalized()

        if (!location.isComplete()) return null

        val storageId = firstNotBlank(
            fallbackStorageId,
            root.string("storage_id"),
            root.string("storageId"),
            source.string("storage_id"),
            source.string("storageId"),
            "imported_${location.storageSlug()}"
        )

        return LocationEntry.from(storageId, location, subscriptionUrl = subscriptionUrl)
    }

    private fun parseOlcRtcText(
        text: String,
        ids: StorageIds,
        subscriptionUrl: String? = null,
        updateIntervalHours: Int? = null
    ): LocationBundleV4? {
        if (!text.contains(OLCRTC_URI_PREFIX)) return null

        val subscriptionFields = linkedMapOf<String, String>()
        val locations = mutableListOf<Pair<ParsedOlcRtcUri, MutableMap<String, String>>>()
        var localFields: MutableMap<String, String>? = null

        text.lineSequence()
            .map { it.normalizedImportText() }
            .filter { it.isNotBlank() }
            .forEach { line ->
                when {
                    line.startsWith(OLCRTC_URI_PREFIX) -> {
                        if (locations.size > MAX_LIST_SERVERS) {
                            localFields = null
                        } else parseOlcRtcUri(line)?.let { parsed ->
                            val fields = linkedMapOf<String, String>()
                            locations += parsed to fields
                            localFields = fields
                        }
                    }

                    line.startsWith("##") && locations.isNotEmpty() -> {
                        val (key, value) = parseSubscriptionField(
                            line.removePrefix("##")
                        ) ?: return@forEach

                        localFields?.set(key, value)
                    }

                    line.startsWith("#") -> {
                        val (key, value) = parseSubscriptionField(
                            line.removePrefix("#")
                        ) ?: return@forEach

                        subscriptionFields[key] = value
                    }
                }
            }

        if (locations.isEmpty()) return null

        val subscriptionMetadata = buildSubscriptionMetadata(subscriptionFields)
            .withSubscriptionInterval(updateIntervalHours)

        val entries = locations.mapIndexed { index, (parsed, fields) ->
            val metadata = buildLocationMetadata(
                fields = fields,
                mimo = parsed.mimo,
                subscription = subscriptionMetadata,
                requestedTransport = parsed.requestedTransport
            )
            val location = parsed.location.copy(
                name = firstNotBlank(
                    metadata?.name,
                    parsed.mimo,
                    parsed.location.name
                ),
                failoverRoomIds = parseFailoverRooms(fields["rooms"])
            ).normalized()
            val base = location.storageSlug().ifBlank { "location_${index + 1}" }
            val storageId = ids.take("imported_$base")
            LocationEntry.from(
                storageId = storageId,
                location = location,
                subscriptionUrl = subscriptionUrl,
                metadata = metadata
            )
        }

        return LocationBundleV4(
            activeLocationId = entries.firstOrNull()?.storageId,
            locations = entries
        )
    }

    private fun parseOlcRtcUri(line: String): ParsedOlcRtcUri? {
        val payload = line.removePrefix(OLCRTC_URI_PREFIX)

        val transportMarker = payload.indexOf('?')
        val roomMarker = payload.indexOf('@', startIndex = transportMarker + 1)
        val keyMarker = payload.indexOf('#', startIndex = roomMarker + 1)

        if (transportMarker <= 0 || roomMarker <= transportMarker || keyMarker <= roomMarker) {
            return null
        }

        val clientMarker = payload
            .indexOf('%', startIndex = keyMarker + 1)
            .takeIf { it >= 0 }

        val mimoMarker = payload
            .indexOf('$', startIndex = keyMarker + 1)
            .takeIf { it >= 0 }

        val keyEnd = listOfNotNull(clientMarker, mimoMarker).minOrNull() ?: payload.length

        val provider = payload.substring(0, transportMarker).trim()
        val transportToken = payload.substring(transportMarker + 1, roomMarker).trim()
        val (transport, transportOptions) = parseTransportToken(transportToken)
        val serverKey = OlcrtcServerKey.afterKey(payload.substring(keyMarker + 1))
            ?: transportOptions[OlcrtcServerKey.NAME].orEmpty()
        val roomId = payload.substring(roomMarker + 1, keyMarker).trim()
        val key = payload.substring(keyMarker + 1, keyEnd).trim()

        val mimo = mimoMarker
            ?.let { payload.substring(it + 1) }
            .orEmpty()
            .trim()

        val location = LocationConfig(
            name = mimo.ifBlank { roomId },
            id = roomId,
            key = key,
            serverKey = serverKey,
            bypassProvider = provider,
            transport = transport,
            vp8Fps = transportOptions["vp8-fps"]?.toIntOrNull()
                ?: transportOptions["fps"]?.toIntOrNull()
                ?: LocationConfig.DEFAULT_VP8_FPS,
            vp8Batch = transportOptions["vp8-batch"]?.toIntOrNull()
                ?: transportOptions["batch"]?.toIntOrNull()
                ?: LocationConfig.DEFAULT_VP8_BATCH
        ).normalized()

        // A provider that cannot carry what the link asked for runs the room
        // over what it can; the request is kept so the app can say so, rather
        // than showing DataChannel for a link that plainly said vp8channel and
        // leaving the server to wait for a peer that never comes (olcbox#15).
        val requestedTransport = LocationConfig.transportOrNull(transport)
            ?.takeIf { it != location.transport }

        return location
            .takeIf { it.isComplete() }
            ?.let { ParsedOlcRtcUri(it, mimo.takeIf { value -> value.isNotBlank() }, requestedTransport) }
    }

    private fun buildSubscriptionMetadata(fields: Map<String, String>): SubscriptionMetadata? {
        return SubscriptionMetadata(
            name = fields["name"],
            update = fields["update"],
            refresh = fields["refresh"],
            color = fields["color"],
            icon = fields["icon"],
            used = fields["used"],
            available = fields["available"]
        ).normalized().takeUnless { it.isEmpty() }
    }

    private fun buildLocationMetadata(
        fields: Map<String, String>,
        mimo: String?,
        subscription: SubscriptionMetadata?,
        requestedTransport: String? = null
    ): LocationMetadata? {
        return LocationMetadata(
            name = fields["name"],
            color = fields["color"],
            icon = fields["icon"],
            used = fields["used"],
            available = fields["available"],
            ip = fields["ip"],
            comment = fields["comment"],
            mimo = mimo,
            subscription = subscription,
            requestedTransport = requestedTransport
        ).normalized().takeUnless { it.isEmpty() }
    }

    /** `transport<k=v&k=v>`, as the app writes it, or `transport&k=v&k=v`, as the console reads it. */
    private fun parseTransportToken(token: String): Pair<String, Map<String, String>> {
        val optionsStart = token.indexOf('<')
        val optionsEnd = token.lastIndexOf('>')
        val (transport, listed) = if (optionsStart >= 0 && optionsEnd > optionsStart) {
            token.substring(0, optionsStart).trim() to token.substring(optionsStart + 1, optionsEnd)
        } else if ('&' in token) {
            token.substringBefore('&').trim() to token.substringAfter('&')
        } else {
            return token to emptyMap()
        }

        val options = listed
            .split('&')
            .mapNotNull { part ->
                val separator = part.indexOf('=')
                if (separator <= 0) return@mapNotNull null
                val key = part.substring(0, separator).trim().lowercase()
                key to part.substring(separator + 1).trim()
            }
            .toMap()

        return transport to options
    }

    /**
     * The `##rooms:` header under a location line: extra room ids, comma or
     * whitespace separated, that share the line's key, carrier and transport.
     * A client that does not know the header ignores it and keeps the primary.
     */
    private fun parseFailoverRooms(value: String?): List<String> {
        if (value.isNullOrBlank()) return emptyList()
        return value.split(',', ' ', '\t')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun parseSubscriptionField(value: String): Pair<String, String>? {
        val separator = value.indexOf(':')
        if (separator <= 0) return null

        val key = value.substring(0, separator).trim().lowercase()
        val fieldValue = value.substring(separator + 1).trim()

        return key to fieldValue
    }


    private fun decodeLocationEntry(root: JsonObject, subscriptionUrl: String? = null): LocationEntry? {
        return runCatching {
            json.decodeFromJsonElement(LocationEntry.serializer(), root)
                .let { entry ->
                    if (entry.subscriptionUrl.isNullOrBlank() && !subscriptionUrl.isNullOrBlank()) {
                        entry.copy(subscriptionUrl = subscriptionUrl)
                    } else {
                        entry
                    }
                }
                .normalized()
                .takeIf { it.location.isComplete() }
        }.getOrNull()
    }



    private fun JsonObject.string(name: String): String? {
        return (this[name] as? JsonPrimitive)?.contentOrNull
    }

    private fun JsonObject.int(name: String): Int? {
        return (this[name] as? JsonPrimitive)?.intOrNull
    }

    private fun JsonElement.jsonObjectOrNull(): JsonObject? {
        return runCatching { jsonObject }.getOrNull()
    }


    private fun firstInt(vararg values: Int?): Int? {
        return values.firstOrNull { it != null }
    }

    private fun transportArgInt(args: String, name: String): Int? {
        if (args.isBlank()) return null

        val parts = args.split(Regex("\\s+")).filter { it.isNotBlank() }
        val index = parts.indexOf(name)

        return parts.getOrNull(index + 1)?.toIntOrNull()
    }
}
