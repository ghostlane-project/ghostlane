package org.olcbox.app.data.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.ListAddress
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.transportKind
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.serverName
import org.olcbox.app.ui.features.home.browsableLink

@Serializable
data class LocationConfig(
    val name: String = "",
    val id: String = "",
    val key: String = "",
    @SerialName("bypass_provider")
    val bypassProvider: String = DEFAULT_BYPASS_PROVIDER,
    val transport: String = DEFAULT_TRANSPORT,
    @SerialName("vp8_fps")
    val vp8Fps: Int = DEFAULT_VP8_FPS,
    @SerialName("vp8_batch")
    val vp8Batch: Int = DEFAULT_VP8_BATCH,
    @SerialName("kind")
    val kind: LocationKind = LocationKind.Olcrtc,
    @SerialName("raw_link")
    val rawLink: String? = null,
    /**
     * The other rooms that, with [id], form one failover group sharing this
     * location's key, carrier and transport: the `##rooms` header of a
     * subscription whose server moves its clients between short-lived rooms.
     * The engine hops to them when the room it is in ends.
     */
    @SerialName("failover_rooms")
    val failoverRoomIds: List<String> = emptyList(),
    /**
     * The server's public key as the location's link names it
     * ([org.olcbox.app.vpn.rooms.OlcrtcServerKey]); empty when it names none.
     * Nothing shows it: the core is handed it and a shared link carries it.
     */
    @SerialName("server_key")
    val serverKey: String = "",
    /**
     * The line a seller puts under the server's name (`serverDescription` in the
     * link); empty when there is none. Shown only: nothing is chosen, grouped or
     * pinned by it.
     */
    @SerialName("caption")
    val caption: String = ""
) {
    fun normalized(): LocationConfig {
        val provider = normalizeProvider(bypassProvider)
        val normalizedTransport = normalizeTransport(transport, provider)
        // Stored before the app read captions, a name may have its caption still behind it.
        val said = serverName(plainText(name))
        return copy(
            name = said.name.ifBlank { plainText(name) }.trim(),
            id = id.trim(),
            key = key.trim(),
            serverKey = serverKey.trim(),
            caption = plainText(caption).trim().ifEmpty { said.caption.orEmpty() },
            bypassProvider = provider,
            transport = normalizedTransport,
            vp8Fps = sanitizeVp8Fps(vp8Fps),
            vp8Batch = sanitizeVp8Batch(vp8Batch),
            failoverRoomIds = failoverRoomIds
                .map { it.trim() }
                .filter { it.isNotBlank() && it != id.trim() }
                .distinct()
        )
    }

    /**
     * Whether a tunnel made for this server is the one [other] asks for. What only the
     * screen shows of them is no difference, nor is Reality's `spx`, a path that some
     * panels write anew into every answer.
     */
    fun isSameLineAs(other: LocationConfig): Boolean = asDialled() == other.asDialled()

    private fun asDialled(): Pair<LocationConfig, OutboundSpec?> {
        val spec = when (val said = rawLink?.let(LinkParser::parse)) {
            is OutboundSpec.Vless -> said.copy(tag = "", spiderX = null)
            is OutboundSpec.Hysteria2 -> said.copy(tag = "")
            is OutboundSpec.Trojan -> said.copy(tag = "")
            is OutboundSpec.Shadowsocks -> said.copy(tag = "")
            is OutboundSpec.Vmess -> said.copy(tag = "")
            is OutboundSpec.Socks -> said.copy(tag = "")
            is OutboundSpec.Tuic -> said.copy(tag = "")
            is OutboundSpec.AnyTls -> said.copy(tag = "")
            is OutboundSpec.WireGuard -> said.copy(tag = "")
            is OutboundSpec.Masque -> said.copy(tag = "")
            null -> null
        }
        return copy(name = "", caption = "", rawLink = rawLink.takeIf { spec == null }) to spec
    }

    /** The rooms in the order the engine walks them: the primary, then the extras. */
    fun failoverRooms(): List<String> = (listOf(id) + failoverRoomIds)
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()

    fun isComplete(): Boolean = when (kind) {
        LocationKind.Olcrtc -> id.isNotBlank() && key.isNotBlank()
        LocationKind.Vless, LocationKind.Hysteria2, LocationKind.Trojan, LocationKind.Shadowsocks, LocationKind.Vmess,
        LocationKind.Socks, LocationKind.Tuic, LocationKind.AnyTls, LocationKind.WireGuard, LocationKind.Masque ->
            rawLink?.let { LinkParser.parse(it) != null } ?: false
    }

    /**
     * Whether a latency measurement is possible for this location at all.
     *
     * The prober joins an olcRTC room and times an HTTP request through it —
     * that is the only measurement the app has. Handing it a Reality, XHTTP or
     * Hysteria2 location means handing it a room id that is not a room, so it
     * cannot succeed by construction; the null it returns was then stored and
     * drawn as **Offline**, marking working exits dead. Measuring nothing is
     * the honest answer where nothing can be measured.
     */
    fun isPingable(): Boolean = kind == LocationKind.Olcrtc && isComplete()

    fun displayName(): String = name.ifBlank { id }

    fun providerName(): String = providerDisplayName(bypassProvider)

    fun transportName(): String = transportDisplayName(transport)

    /**
     * Protocol labels for the location list subtitle.
     *
     * [bypassProvider]/[transport] describe the olcRTC carrier (whiteboard stream,
     * VP8 channel…) and are meaningless for imported xray-side links — those kept
     * the defaults and rendered as "WB stream · VP8". Only olcRTC locations get the
     * carrier labels; vless/hysteria2 report what their link actually uses.
     */
    fun protocolLabels(): List<String> = when (kind) {
        LocationKind.Olcrtc -> listOf(providerName(), transportName())
        LocationKind.Vless -> {
            // Unparseable links report the protocol alone rather than guessing.
            val label = rawLink?.let { LinkParser.parse(it) }?.let { transportKind().label() }
            listOfNotNull("VLESS", label)
        }
        LocationKind.Hysteria2 -> {
            val spec = rawLink?.let { LinkParser.parse(it) } as? OutboundSpec.Hysteria2
            listOfNotNull(
                "Hysteria2",
                // A relay line is told by its relay: that is what sets it apart from its neighbours.
                if (spec?.relay != null) {
                    "Relay"
                } else {
                    (if (spec?.gecko == true) "Gecko" else "Salamander").takeIf { !spec?.obfsPassword.isNullOrBlank() }
                }
            )
        }
        LocationKind.Trojan -> {
            val spec = rawLink?.let { LinkParser.parse(it) } as? OutboundSpec.Trojan
            listOfNotNull("Trojan", spec?.transport?.label())
        }
        LocationKind.Shadowsocks -> {
            val spec = rawLink?.let { LinkParser.parse(it) } as? OutboundSpec.Shadowsocks
            listOfNotNull("Shadowsocks", "2022".takeIf { spec?.method?.startsWith("2022-") == true })
        }
        LocationKind.Vmess -> {
            val spec = rawLink?.let { LinkParser.parse(it) } as? OutboundSpec.Vmess
            listOfNotNull("VMess", spec?.transport?.label(), "TLS".takeIf { spec?.tls != null })
        }
        LocationKind.Socks -> listOf("SOCKS5")
        // What tells these apart is the protocol itself, or AmneziaWG from WireGuard.
        LocationKind.Tuic, LocationKind.AnyTls, LocationKind.WireGuard, LocationKind.Masque ->
            listOf(transportKind().label())
    }

    companion object {
        const val PROVIDER_TELEMOST = "telemost"
        const val PROVIDER_WB_STREAM = "wbstream"
        const val PROVIDER_JITSI = "jitsi"
        /**
         * The third carrier (Sber SaluteJazz, LiveKit-as-JSON over pion),
         * merged into the engine 2026-09-22. This value is forwarded verbatim
         * as the engine's `auth.provider` (see OlcRtcProvider.desktopProviderArg,
         * IosVpnManager.carrierName, OlcboxVpnService.setProvider), and the
         * engine answers to `salutejazz` alone. `jazz` is the same service
         * under upstream olcrtc's older name, gone from the engine since May
         * 2026 and kept by olcbox's picker: [normalizeProvider] maps it here.
         */
        const val PROVIDER_SALUTEJAZZ = "salutejazz"
        /**
         * The fifth carrier (VK Calls, joined as a guest), merged into the
         * engine 2026-09-29 (olcrtc#52). Forwarded verbatim like the others;
         * the room is the call's join link, `https://vk.ru/call/join/<id>`
         * (vk.com too), which the engine takes whole.
         */
        const val PROVIDER_VKCALLS = "vkcalls"
        /**
         * The sixth carrier (MTS Link, joined as a guest), in the engine since
         * 2026-10-11 (olcrtc#57). Forwarded verbatim like the others; the room
         * is a permanent meeting's join link,
         * `https://my.mts-link.ru/j/<owner>/<event>`, which the engine takes
         * whole. Its relay forwards VP9 and no VP8: the lane is still
         * `vp8channel`, and the engine dresses the frames itself.
         */
        const val PROVIDER_MTSLINK = "mtslink"
        /**
         * The seventh carrier (DION, joined as a guest), in the engine's
         * `feat/dion-engine` line. Forwarded verbatim like the others; the
         * room is the event: its link, `https://dion.vc/event/<slug>`, or the
         * bare slug a list carries (`dion://<slug>` also reads). The lane is
         * `vp8channel`, and the engine dresses the frames itself.
         */
        const val PROVIDER_DION = "dion"
        /**
         * The eighth carrier (Kontur Talk, joined as a guest), in the engine's
         * `feat/ktalk-engine` line. Forwarded verbatim like the others; the
         * room is the room's link, `https://<space>.ktalk.ru/<room>`, the
         * scheme optional. The lane is `datachannel`: the meeting's Jitsi
         * bridge carries data between guests.
         */
        const val PROVIDER_KTALK = "ktalk"
        /**
         * The ninth carrier (VK Teams, joined as a guest), in the engine's
         * `ghostlane` line (the engine also reads `myteam`, which
         * [normalizeProvider] maps here). Forwarded verbatim like the others;
         * the room is the call's join link,
         * `https://calls.myteam.mail.ru/join/<hash>`, which the engine takes
         * whole (the webim link and the bare hash read too). The lane is
         * `vp8channel`.
         */
        const val PROVIDER_VKTEAMS = "vkteams"
        /**
         * The tenth carrier (Bitrix24, joined as a guest), in the engine's
         * `ghostlane` line. Forwarded verbatim like the others; the room is
         * `<portal>/<alias>` or the conference's link,
         * `https://<portal>.bitrix24.ru/video/<alias>`, which the engine takes
         * whole. The lane is `datachannel`.
         */
        const val PROVIDER_BITRIX24 = "bitrix24"
        /**
         * The carrier a room with no carrier name (a blank one) lands on. A
         * live one: WB Stream is refused by the Rust core
         * (vpn/olc/RustCarriers), and so is a name the app does not know.
         */
        const val DEFAULT_BYPASS_PROVIDER = PROVIDER_SALUTEJAZZ

        const val TRANSPORT_DATACHANNEL = "datachannel"
        const val TRANSPORT_VP8CHANNEL = "vp8channel"
        const val TRANSPORT_SEICHANNEL = "seichannel"
        const val DEFAULT_TRANSPORT = TRANSPORT_VP8CHANNEL

        const val DEFAULT_VP8_FPS = 60
        const val DEFAULT_VP8_BATCH = 64

        /**
         * What the carrier picker offers. WB Stream is not here: it is still
         * read (an old list names it), and refused at connect.
         */
        val supportedBypassProviders = listOf(
            PROVIDER_JITSI,
            PROVIDER_SALUTEJAZZ,
            PROVIDER_VKCALLS,
            PROVIDER_MTSLINK,
            PROVIDER_DION,
            PROVIDER_KTALK,
            PROVIDER_VKTEAMS,
            PROVIDER_BITRIX24,
            PROVIDER_TELEMOST
        )

        val supportedTransports = listOf(
            TRANSPORT_DATACHANNEL,
            TRANSPORT_VP8CHANNEL,
            TRANSPORT_SEICHANNEL
        )

        fun supportedTransportsForProvider(provider: String): List<String> {
            return when (normalizeProvider(provider)) {
                // Telemost relays a guest's camera: vp8channel alone.
                PROVIDER_TELEMOST -> listOf(TRANSPORT_VP8CHANNEL)
                PROVIDER_JITSI -> listOf(TRANSPORT_DATACHANNEL)
                // SaluteJazz guests get data channels only, no media track.
                PROVIDER_SALUTEJAZZ -> listOf(TRANSPORT_DATACHANNEL)
                // The engine gates VK Calls on vp8channel alone: its SFU
                // forwards a guest's camera, and that is the lane.
                PROVIDER_VKCALLS -> listOf(TRANSPORT_VP8CHANNEL)
                // MTS Link relays a guest's camera and nothing else: no data
                // between guests, so vp8channel is the one lane.
                PROVIDER_MTSLINK -> listOf(TRANSPORT_VP8CHANNEL)
                // DION relays a guest's screen-share video: vp8channel alone.
                PROVIDER_DION -> listOf(TRANSPORT_VP8CHANNEL)
                // Kontur Talk's Jitsi bridge carries data channels: datachannel alone.
                PROVIDER_KTALK -> listOf(TRANSPORT_DATACHANNEL)
                // VK Teams relays a guest's camera: vp8channel alone.
                PROVIDER_VKTEAMS -> listOf(TRANSPORT_VP8CHANNEL)
                // Bitrix24 carries data channels between guests: datachannel alone.
                PROVIDER_BITRIX24 -> listOf(TRANSPORT_DATACHANNEL)
                else -> supportedTransports
            }
        }

        fun normalizeProvider(value: String): String {
            val name = value.trim().lowercase()
            return when (name) {
                PROVIDER_TELEMOST, "yandex", "yandex_telemost" -> PROVIDER_TELEMOST
                PROVIDER_WB_STREAM, "wbstream", "wb-stream", "wildberries" -> PROVIDER_WB_STREAM
                PROVIDER_JITSI, "jitsi-meet", "jitsi_meet", "meet" -> PROVIDER_JITSI
                PROVIDER_SALUTEJAZZ, "jazz", "sberjazz", "sber_jazz" -> PROVIDER_SALUTEJAZZ
                PROVIDER_VKCALLS, "vk", "vkcall", "vk_calls", "vk-calls" -> PROVIDER_VKCALLS
                PROVIDER_MTSLINK, "mts", "mts-link", "mts_link" -> PROVIDER_MTSLINK
                PROVIDER_DION -> PROVIDER_DION
                PROVIDER_KTALK -> PROVIDER_KTALK
                PROVIDER_VKTEAMS, "myteam" -> PROVIDER_VKTEAMS
                PROVIDER_BITRIX24 -> PROVIDER_BITRIX24
                // A name the app does not know stays itself: never another
                // carrier's room (RustCarriers.refusal says "update the app").
                "" -> DEFAULT_BYPASS_PROVIDER
                else -> name
            }
        }

        /** The transport [value] names, or null when it names none. */
        fun transportOrNull(value: String): String? {
            return when (value.trim().lowercase()) {
                TRANSPORT_DATACHANNEL, "data", "dc" -> TRANSPORT_DATACHANNEL
                TRANSPORT_VP8CHANNEL, "vp8", "video_vp8", "video-vp8" -> TRANSPORT_VP8CHANNEL
                TRANSPORT_SEICHANNEL, "sei", "sei_channel", "sei-channel", "h264_sei" -> TRANSPORT_SEICHANNEL
                else -> null
            }
        }

        /**
         * The transport the room will run over: what [value] names when the
         * provider carries it, else the provider's own. A link that asked for
         * the former is remembered by the import as [LocationMetadata.requestedTransport].
         * With no provider named the question is the lane a link asked for, which no
         * carrier narrows: not the default carrier's lanes.
         */
        fun normalizeTransport(value: String, provider: String = PROVIDER_WB_STREAM): String {
            val normalized = transportOrNull(value) ?: DEFAULT_TRANSPORT
            val supported = supportedTransportsForProvider(provider)
            return normalized.takeIf { it in supported }
                ?: supported.firstOrNull()
                ?: DEFAULT_TRANSPORT
        }

        fun providerDisplayName(provider: String): String {
            return when (normalizeProvider(provider)) {
                PROVIDER_TELEMOST -> "Telemost"
                PROVIDER_WB_STREAM -> "WB Stream"
                PROVIDER_JITSI -> "Jitsi"
                PROVIDER_SALUTEJAZZ -> "SaluteJazz"
                PROVIDER_VKCALLS -> "VK Calls"
                PROVIDER_MTSLINK -> "MTS Link"
                PROVIDER_DION -> "DION"
                PROVIDER_KTALK -> "Kontur Talk"
                PROVIDER_VKTEAMS -> "VK Teams"
                PROVIDER_BITRIX24 -> "Bitrix24"
                else -> provider.trim()
            }
        }

        fun transportDisplayName(transport: String): String {
            return when (normalizeTransport(transport)) {
                TRANSPORT_DATACHANNEL -> "DataChannel"
                TRANSPORT_VP8CHANNEL -> "VP8"
                TRANSPORT_SEICHANNEL -> "SEI"
                else -> "VP8"
            }
        }

        fun sanitizeVp8Fps(value: Int): Int = value.coerceIn(1, 120)

        fun sanitizeVp8Batch(value: Int): Int = value.coerceIn(1, 64)
    }
}

@Serializable
data class Vp8TransportConfig(
    val fps: Int = LocationConfig.DEFAULT_VP8_FPS,
    val batch: Int = LocationConfig.DEFAULT_VP8_BATCH
) {
    fun normalized(): Vp8TransportConfig {
        return copy(
            fps = LocationConfig.sanitizeVp8Fps(fps),
            batch = LocationConfig.sanitizeVp8Batch(batch)
        )
    }

    companion object {
        fun from(config: LocationConfig): Vp8TransportConfig {
            return Vp8TransportConfig(config.vp8Fps, config.vp8Batch).normalized()
        }
    }
}

@Serializable(with = LocationTransportConfigSerializer::class)
data class LocationTransportConfig(
    val type: String = LocationConfig.DEFAULT_TRANSPORT,
    val vp8: Vp8TransportConfig? = null
) {
    fun normalized(provider: String): LocationTransportConfig {
        val normalizedType = LocationConfig.normalizeTransport(type, provider)
        return copy(
            type = normalizedType,
            vp8 = if (normalizedType == LocationConfig.TRANSPORT_VP8CHANNEL) {
                (vp8 ?: Vp8TransportConfig()).normalized()
            } else {
                null
            }
        )
    }

    companion object {
        fun from(config: LocationConfig): LocationTransportConfig {
            val normalized = config.normalized()
            return LocationTransportConfig(
                type = normalized.transport,
                vp8 = if (normalized.transport == LocationConfig.TRANSPORT_VP8CHANNEL) {
                    Vp8TransportConfig.from(normalized)
                } else {
                    null
                }
            )
        }
    }
}

@Serializable
private data class LocationTransportConfigSurrogate(
    val type: String = LocationConfig.DEFAULT_TRANSPORT,
    val vp8: Vp8TransportConfig? = null
)

object LocationTransportConfigSerializer : KSerializer<LocationTransportConfig> {
    override val descriptor: SerialDescriptor = LocationTransportConfigSurrogate.serializer().descriptor

    override fun deserialize(decoder: Decoder): LocationTransportConfig {
        val jsonDecoder = decoder as? JsonDecoder ?: return LocationTransportConfig()
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> LocationTransportConfig(type = element.contentOrNull.orEmpty())
            is JsonObject -> {
                val surrogate = jsonDecoder.json.decodeFromJsonElement(
                    LocationTransportConfigSurrogate.serializer(),
                    element
                )
                LocationTransportConfig(
                    type = surrogate.type,
                    vp8 = surrogate.vp8
                )
            }
            else -> LocationTransportConfig()
        }
    }

    override fun serialize(encoder: Encoder, value: LocationTransportConfig) {
        val jsonEncoder = encoder as? JsonEncoder
        val surrogate = LocationTransportConfigSurrogate(
            type = value.type,
            vp8 = value.vp8
        )
        if (jsonEncoder != null) {
            jsonEncoder.encodeJsonElement(
                jsonEncoder.json.encodeToJsonElement(
                    LocationTransportConfigSurrogate.serializer(),
                    surrogate
                )
            )
        } else {
            encoder.encodeSerializableValue(LocationTransportConfigSurrogate.serializer(), surrogate)
        }
    }
}

@Serializable
data class LocationEndpointConfig(
    @SerialName("room_id")
    val roomId: String = "",
    val key: String = "",
    @SerialName("client_id")
    val legacyClientId: String? = null,
    @SerialName("server_key")
    val serverKey: String = ""
)

@Serializable
data class SubscriptionMetadata(
    val name: String? = null,
    val update: String? = null,
    val refresh: String? = null,
    val color: String? = null,
    val icon: String? = null,
    val used: String? = null,
    val available: String? = null,
    @SerialName("update_interval_hours")
    val updateIntervalHours: Int? = null,
    @SerialName("last_refresh_at_epoch_ms")
    val lastRefreshAtEpochMs: Long? = null,
    /** From `subscription-userinfo`; 0 or absent means it never expires. */
    @SerialName("expires_at_epoch_ms")
    val expiresAtEpochMs: Long? = null,
    /** `support-url`. A provider's own way of being reached — usually a bot. */
    @SerialName("support_url")
    val supportUrl: String? = null,
    /** `profile-web-page-url`. */
    @SerialName("web_page_url")
    val webPageUrl: String? = null,
    /**
     * `announce`: the provider's note to its users, at most
     * [ANNOUNCE_MAX_CHARS] characters. Kept until the provider sends `0`.
     */
    @SerialName("announce")
    val announce: String? = null,
    /**
     * `fallback-url`: where the list is asked for when its own address does
     * not answer, as a provider whose domain was blocked arranges in advance.
     */
    @SerialName("fallback_url")
    val fallbackUrl: String? = null,
    /**
     * `sub-info-text` and its colour (`red`, `blue`, `green`), button text and
     * `https://` button link: the seller's block under the list. Replaced whole
     * by an answer that sends a text, cleared by `0`, kept by one that says
     * nothing, never set from a plain-http answer.
     */
    @SerialName("info_text")
    val infoText: String? = null,
    @SerialName("info_color")
    val infoColor: String? = null,
    @SerialName("info_button_text")
    val infoButtonText: String? = null,
    @SerialName("info_button_link")
    val infoButtonLink: String? = null,
    /** `sub-expire` on, and the `https://` link of its Renew button. Null is off. */
    @SerialName("expire_notice")
    val expireNotice: Boolean? = null,
    @SerialName("expire_button_link")
    val expireButtonLink: String? = null,
    /** `notification-subs-expire` on. Null is off. A phone gives a notice in each of the last three days (`ExpiryNotice.kt`). */
    @SerialName("expire_notification")
    val expireNotification: Boolean? = null,
    /**
     * `hide-settings` on: the list is hidden from the screen as an encrypted
     * one is (see `settingsHidden`). Null is off.
     */
    @SerialName("hide_settings")
    val hideSettings: Boolean? = null,
    /**
     * What the seller's routing profile (the `routing` header) asks of the app,
     * read into the app's own terms. Null is none. Replaced whole by a new
     * profile, cleared by `off` or `routing-enable: 0`, kept by an answer that
     * says nothing, never set from a plain-http answer.
     */
    @SerialName("routing")
    val routing: ProviderRoutingPlan? = null
) {
    fun normalized(): SubscriptionMetadata {
        return copy(
            name = name.cleanMetadataValue(),
            update = update.cleanMetadataValue(),
            refresh = refresh.cleanMetadataValue(),
            color = color.cleanMetadataValue(),
            icon = icon.cleanMetadataValue(),
            used = used.cleanMetadataValue(),
            available = available.cleanMetadataValue(),
            updateIntervalHours = updateIntervalHours?.coerceIn(MIN_UPDATE_INTERVAL_HOURS, MAX_UPDATE_INTERVAL_HOURS),
            lastRefreshAtEpochMs = lastRefreshAtEpochMs?.takeIf { it > 0 },
            expiresAtEpochMs = expiresAtEpochMs?.takeIf { it > 0 },
            // Web addresses only, whoever wrote the bundle: these are opened by a tap.
            supportUrl = supportUrl?.let(::browsableLink),
            webPageUrl = webPageUrl?.let(::browsableLink),
            announce = announce.cleanMetadataValue()?.take(ANNOUNCE_MAX_CHARS),
            fallbackUrl = fallbackUrl.cleanMetadataValue(),
            // The seller's words were cut when read, by characters: not cut again here by units.
            infoText = infoText.cleanMetadataValue(),
            infoColor = infoColor.cleanMetadataValue()?.takeIf { it == "red" || it == "blue" || it == "green" },
            infoButtonText = infoButtonText.cleanMetadataValue(),
            infoButtonLink = infoButtonLink.cleanMetadataValue(),
            expireNotice = expireNotice?.takeIf { it },
            expireButtonLink = expireButtonLink.cleanMetadataValue(),
            expireNotification = expireNotification?.takeIf { it },
            hideSettings = hideSettings?.takeIf { it },
            routing = routing?.normalized()?.takeUnless { it.isEmpty() }
        )
    }

    fun isEmpty(): Boolean {
        return name.isNullOrBlank() &&
                update.isNullOrBlank() &&
                refresh.isNullOrBlank() &&
                color.isNullOrBlank() &&
                icon.isNullOrBlank() &&
                used.isNullOrBlank() &&
                available.isNullOrBlank() &&
                updateIntervalHours == null &&
                lastRefreshAtEpochMs == null &&
                expiresAtEpochMs == null &&
                supportUrl.isNullOrBlank() &&
                webPageUrl.isNullOrBlank() &&
                announce.isNullOrBlank() &&
                fallbackUrl.isNullOrBlank() &&
                infoText.isNullOrBlank() &&
                infoColor.isNullOrBlank() &&
                infoButtonText.isNullOrBlank() &&
                infoButtonLink.isNullOrBlank() &&
                expireNotice != true &&
                expireButtonLink.isNullOrBlank() &&
                expireNotification != true &&
                hideSettings != true &&
                (routing == null || routing.isEmpty())
    }

    companion object {
        const val DEFAULT_UPDATE_INTERVAL_HOURS = 24
        const val MIN_UPDATE_INTERVAL_HOURS = 1
        const val MAX_UPDATE_INTERVAL_HOURS = 720
        /** What Happ displays of an `announce`; providers write to that length. */
        const val ANNOUNCE_MAX_CHARS = 200
    }
}

/** What is known of a list, with [spare] for its spare address where it names none. */
internal fun SubscriptionMetadata?.withSpare(spare: String?): SubscriptionMetadata? =
    if (spare == null || !this?.fallbackUrl.isNullOrBlank()) this else (this ?: SubscriptionMetadata()).copy(fallbackUrl = spare)

@Serializable
data class LocationMetadata(
    val name: String? = null,
    val color: String? = null,
    val icon: String? = null,
    val used: String? = null,
    val available: String? = null,
    val ip: String? = null,
    val comment: String? = null,
    val mimo: String? = null,
    val subscription: SubscriptionMetadata? = null,
    /**
     * The transport the link asked for when the provider cannot carry it -
     * vp8channel on a Jitsi room - and the room runs over another. Kept so the
     * board and the connect button can say so instead of silently rewriting.
     */
    val requestedTransport: String? = null
) {
    fun normalized(): LocationMetadata {
        val normalizedSubscription = subscription
            ?.normalized()
            ?.takeUnless { it.isEmpty() }
        return copy(
            name = name.cleanMetadataValue(),
            color = color.cleanMetadataValue(),
            icon = icon.cleanMetadataValue(),
            used = used.cleanMetadataValue(),
            available = available.cleanMetadataValue(),
            ip = ip.cleanMetadataValue(),
            comment = comment.cleanMetadataValue(),
            mimo = mimo.cleanMetadataValue(),
            subscription = normalizedSubscription,
            requestedTransport = requestedTransport.cleanMetadataValue()
        )
    }

    fun isEmpty(): Boolean {
        return name.isNullOrBlank() &&
                color.isNullOrBlank() &&
                icon.isNullOrBlank() &&
                used.isNullOrBlank() &&
                available.isNullOrBlank() &&
                ip.isNullOrBlank() &&
                comment.isNullOrBlank() &&
                mimo.isNullOrBlank() &&
                requestedTransport.isNullOrBlank() &&
                (subscription == null || subscription.isEmpty())
    }
}

@Serializable
data class LocationEntry(
    @SerialName("storage_id")
    val storageId: String,
    val name: String = "",
    @SerialName("subscription_url")
    val subscriptionUrl: String? = null,
    /**
     * The encrypted link this subscription arrived as — `olcrtc://crypt1/…`, a
     * provider's `ghostlane://crypt2/…` or a partner's `happ://crypt5/…` — when it did.
     *
     * Its presence is what makes a subscription secret: the link exists so the
     * endpoint is not readable, and [subscriptionUrl] holds exactly the endpoint it
     * was hiding. Also what QR/share hands out, so moving a subscription to a second
     * device does not decrypt it on the way.
     */
    @SerialName("subscription_origin_link")
    val subscriptionOriginLink: String? = null,
    val endpoint: LocationEndpointConfig? = null,
    /**
     * The other rooms of this location's failover group, from the
     * subscription's `##rooms` header. Persisted: a list that lived only in
     * the parse was dropped on the first save, and the one room the client
     * then knew was the one the server was about to retire.
     */
    @SerialName("failover_rooms")
    val failoverRooms: List<String> = emptyList(),
    @SerialName("auth_provider")
    val authProvider: String? = null,
    @SerialName("carrier")
    val legacyCarrier: String? = null,
    val transport: LocationTransportConfig? = null,
    val metadata: LocationMetadata? = null,
    @SerialName("subscriptionUrl")
    val legacySubscriptionUrl: String? = null,
    @SerialName("id")
    val legacyId: String? = null,
    @SerialName("room_id")
    val legacyRoomId: String? = null,
    @SerialName("server")
    val legacyServer: String? = null,
    @SerialName("client_id")
    val legacyClientId: String? = null,
    @SerialName("clientId")
    val legacyClientIdCamel: String? = null,
    @SerialName("key")
    val legacyKey: String? = null,
    @SerialName("password")
    val legacyPassword: String? = null,
    @SerialName("bypass_provider")
    val legacyBypassProvider: String? = null,
    @SerialName("bypassProvider")
    val legacyBypassProviderCamel: String? = null,
    @SerialName("provider")
    val legacyProvider: String? = null,
    @SerialName("vp8_fps")
    val legacyVp8Fps: Int? = null,
    @SerialName("vp8Fps")
    val legacyVp8FpsCamel: Int? = null,
    @SerialName("vp8_batch")
    val legacyVp8Batch: Int? = null,
    @SerialName("vp8Batch")
    val legacyVp8BatchCamel: Int? = null,
    @SerialName("kind")
    val kind: LocationKind = LocationKind.Olcrtc,
    @SerialName("raw_link")
    val rawLink: String? = null,
    /** [LocationConfig.caption]; left out of what is stored where there is none. */
    @SerialName("caption")
    val caption: String? = null,
    /**
     * What the Clash config the server came in calls it: the config's groups
     * name their members so ([ListGroups]). Null for any other list. Not shown,
     * and no part of the line a tunnel is built from.
     */
    @SerialName("list_name")
    val listName: String? = null,
    /**
     * Which of the lists inside that config (its `proxy-providers`) the server came in, as a
     * short hash of that list's name and address: the servers of one that does not answer are
     * found by it and stay. Null for a server of the config's own and for any other list.
     */
    @SerialName("nested_list")
    val nestedList: String? = null,
    /** What the nested list calls the server, where [listName] had to be another: a name is one server's here. */
    @SerialName("nested_name")
    val nestedName: String? = null
) {
    val location: LocationConfig
        get() {
            val provider = firstNotBlank(
                authProvider,
                legacyCarrier,
                legacyBypassProvider,
                legacyBypassProviderCamel,
                legacyProvider
            )
            val transportConfig = transport ?: LocationTransportConfig()
            val vp8Options = transportConfig.vp8
            return LocationConfig(
                name = name,
                id = firstNotBlank(endpoint?.roomId, legacyId, legacyRoomId, legacyServer),
                key = firstNotBlank(endpoint?.key, legacyKey, legacyPassword),
                bypassProvider = provider,
                transport = transportConfig.type,
                vp8Fps = vp8Options?.fps
                    ?: legacyVp8Fps
                    ?: legacyVp8FpsCamel
                    ?: LocationConfig.DEFAULT_VP8_FPS,
                vp8Batch = vp8Options?.batch
                    ?: legacyVp8Batch
                    ?: legacyVp8BatchCamel
                    ?: LocationConfig.DEFAULT_VP8_BATCH,
                kind = kind,
                rawLink = rawLink,
                failoverRoomIds = failoverRooms,
                serverKey = endpoint?.serverKey.orEmpty(),
                caption = caption.orEmpty()
            ).normalized()
        }

    val bypassProvider: String
        get() = location.bypassProvider

    fun normalized(): LocationEntry {
        val config = location
        // Stored before the app read a spare address, a list's may have it still behind its `#`.
        val list = ListAddress.of(firstNotBlank(subscriptionUrl, legacySubscriptionUrl))
        return LocationEntry(
            storageId = storageId.trim(),
            name = config.name,
            subscriptionUrl = list.address.ifBlank { null },
            subscriptionOriginLink = subscriptionOriginLink?.trim()?.ifBlank { null },
            endpoint = LocationEndpointConfig(
                roomId = config.id,
                key = config.key,
                serverKey = config.serverKey
            ),
            failoverRooms = config.failoverRoomIds,
            authProvider = config.bypassProvider,
            transport = LocationTransportConfig.from(config),
            metadata = metadata.withSpare(list.spare)
                ?.normalized()
                ?.takeUnless { it.isEmpty() },
            kind = config.kind,
            rawLink = config.rawLink,
            caption = config.caption.ifEmpty { null },
            listName = listName,
            nestedList = nestedList,
            nestedName = nestedName
        )
    }

    private fun LocationMetadata?.withSpare(spare: String?): LocationMetadata? =
        if (spare == null) this else (this ?: LocationMetadata()).copy(subscription = this?.subscription.withSpare(spare))

    companion object {
        fun from(
            storageId: String,
            location: LocationConfig,
            subscriptionUrl: String? = null,
            subscriptionOriginLink: String? = null,
            metadata: LocationMetadata? = null
        ): LocationEntry {
            val config = location.normalized()
            return LocationEntry(
                storageId = storageId,
                name = config.name,
                subscriptionUrl = subscriptionUrl,
                subscriptionOriginLink = subscriptionOriginLink,
                endpoint = LocationEndpointConfig(
                    roomId = config.id,
                    key = config.key,
                    serverKey = config.serverKey
                ),
                failoverRooms = config.failoverRoomIds,
                authProvider = config.bypassProvider,
                transport = LocationTransportConfig.from(config),
                metadata = metadata,
                kind = config.kind,
                rawLink = config.rawLink,
                caption = config.caption.ifEmpty { null }
            ).normalized()
        }

        private fun firstNotBlank(vararg values: String?): String {
            return values.firstOrNull { !it.isNullOrBlank() } ?: ""
        }
    }
}

private fun String?.cleanMetadataValue(): String? {
    return this?.let(::plainText)?.trim()?.takeIf { it.isNotEmpty() }
}

@Serializable
data class LocationBundleV4(
    val version: Int = 5,
    @SerialName("active_location_id")
    val activeLocationId: String? = null,
    val locations: List<LocationEntry> = emptyList(),
    /**
     * How subscriptions behave. Kept here because this bundle is the one thing
     * already persisted identically on every platform — a settings store of its
     * own would be three implementations and three chances to disagree.
     */
    val settings: SubscriptionSettings = SubscriptionSettings(),
    /** What leaves through the tunnel. See [RoutingSettings]; kept here for the reason stated on [settings]. */
    @SerialName("routing")
    val routing: RoutingSettings = RoutingSettings(),
    /**
     * When the user accepted the VPN disclosure, in epoch millis; null until they
     * have. A timestamp rather than a flag because the question Play asks is when
     * consent was given, and a boolean cannot answer it afterwards.
     *
     * Kept beside [settings] for the reason stated there: this bundle is the one
     * thing already persisted identically on every platform.
     */
    @SerialName("vpn_disclosure_accepted_at")
    val vpnDisclosureAcceptedAt: Long? = null,
    /**
     * When the first-run walkthrough was last completed or skipped, in epoch
     * millis; null until it has been, and null again after "replay first run".
     *
     * Nullable rather than a boolean because unlike the disclosure above this one
     * is meant to be resettable — consent is a fact about the past, an
     * introduction is a thing a user may want again.
     *
     * Kept beside [settings] for the reason stated there: this bundle is the one
     * thing already persisted identically on every platform.
     */
    @SerialName("onboarding_seen_at")
    val onboardingSeenAt: Long? = null,
    /** See [RatingRecord]; kept here for the reason stated on [settings]. */
    @SerialName("rating")
    val rating: RatingRecord = RatingRecord(),
    /**
     * The server lists whose host refused this device, with no servers: see
     * [RefusedList]. Read back as none from a bundle written before it.
     */
    @SerialName("refused_lists")
    val refusedLists: List<RefusedList> = emptyList(),
    /**
     * Nothing is selected, on purpose, while locations exist: the list the
     * selected server came from refused this device and took that server away,
     * and no other is put in its place until the person chooses one.
     *
     * Without it [normalized] selects the first location, as it does after a
     * list is removed. Here that would carry a running session onto a server
     * nobody chose, at the platform's next start of it (a network change on a
     * phone, a reconnect, a new line on the desktop), while the screen named it
     * as the one in use; with nothing selected that start has no location to
     * start, and says so. Any selection of a location ends it.
     */
    @SerialName("selection_withdrawn")
    val selectionWithdrawn: Boolean = false
) {
    fun normalized(): LocationBundleV4 {
        val normalizedLocations = locations
            .map { it.normalized() }
            .filter { it.storageId.isNotBlank() && it.location.isComplete() }
            .distinctBy { it.storageId }

        val chosen = activeLocationId?.takeIf { id -> normalizedLocations.any { it.storageId == id } }
        val withdrawn = selectionWithdrawn && chosen == null && normalizedLocations.isNotEmpty()
        val active = chosen ?: if (withdrawn) null else normalizedLocations.firstOrNull()?.storageId

        // A list with servers is not refused, whatever was written about it
        // before: an answer that served it, or a backup that brought its
        // servers back, has the last word. One record to an address, the last.
        val servedUrls = normalizedLocations
            .mapNotNull { entry -> entry.subscriptionUrl?.trim()?.takeIf { it.isNotEmpty() } }
            .toSet()
        val refused = refusedLists
            .map { it.normalized() }
            .filter { it.subscriptionUrl.isNotEmpty() && it.subscriptionUrl !in servedUrls }
            .associateBy { it.subscriptionUrl }
            .values
            .toList()

        return copy(
            version = CURRENT_VERSION,
            activeLocationId = active,
            locations = normalizedLocations,
            settings = settings.normalized(),
            refusedLists = refused,
            selectionWithdrawn = withdrawn
        )
    }

    companion object {
        const val CURRENT_VERSION = 5
    }
}

/** A transport's name on a row, when it is not plain TCP. */
private fun org.olcbox.app.net.TransportSpec.label(): String? = when (this) {
    org.olcbox.app.net.TransportSpec.Tcp -> null
    is org.olcbox.app.net.TransportSpec.Grpc -> "gRPC"
    is org.olcbox.app.net.TransportSpec.Xhttp -> "XHTTP"
    is org.olcbox.app.net.TransportSpec.Ws -> "WS"
    is org.olcbox.app.net.TransportSpec.HttpUpgrade -> "HTTPUpgrade"
    is org.olcbox.app.net.TransportSpec.Http -> "HTTP/2"
}
