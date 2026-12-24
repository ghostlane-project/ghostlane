package org.olcbox.app.vpn.olc

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.LocationKind

/**
 * Which olcRTC carriers and lanes the Rust core can carry, asked before any
 * tunnel is made.
 *
 * Telemost and WB Stream have no path in the Rust client, and neither has the
 * SEI lane. A room on one of them used to fail late, when the engine was told
 * its provider. Here it is refused up front, with a sentence the caller can
 * show. Jitsi is carried (WebSocket and BOSH, over datachannel): it is named in
 * [carriedProviders] and is never in [retiredProviders]. A carrier the app
 * knows is in exactly one of the two, which a test holds.
 *
 * A carrier in neither is the build's external module's when one is installed
 * and accepts it ([ExternalModule], on the iPhone, on Android and on the desktop): such a line is
 * not refused here, and goes to the module whole ([external]).
 */
object RustCarriers {
    /** Carriers (canonical names) the Rust core carries. */
    val carriedProviders: Set<String> = setOf(
        LocationConfig.PROVIDER_SALUTEJAZZ,
        LocationConfig.PROVIDER_VKCALLS,
        LocationConfig.PROVIDER_MTSLINK,
        LocationConfig.PROVIDER_DION,
        LocationConfig.PROVIDER_KTALK,
        LocationConfig.PROVIDER_VKTEAMS,
        LocationConfig.PROVIDER_BITRIX24,
        LocationConfig.PROVIDER_JITSI
    )

    /** Carriers (canonical names) the Rust core does not carry. */
    val retiredProviders: Set<String> = setOf(
        LocationConfig.PROVIDER_TELEMOST,
        LocationConfig.PROVIDER_WB_STREAM
    )

    /** Lanes the Rust core does not carry, whatever the carrier. */
    val retiredTransports: Set<String> = setOf(LocationConfig.TRANSPORT_SEICHANNEL)

    /**
     * Why a room on [provider] over [transport] cannot be carried, or null.
     * Both are read the way the app reads a link: aliases and case count.
     * A name in neither set is a carrier a newer app may know: refused, never
     * read as another carrier.
     *
     * The sentence names the refused service and no other: it is read from
     * copies installed months ago, and a service named as the way out can
     * close in between (a test holds this).
     */
    fun refusal(provider: String, transport: String): String? {
        // The module's line is passed on unread: its transport is not judged here.
        if (external(provider)) return null
        unknownRefusal(provider)?.let { return it }
        val carrier = LocationConfig.normalizeProvider(provider)
        if (carrier in retiredProviders) {
            val name = LocationConfig.providerDisplayName(carrier)
            return "$name rooms are no longer carried. Use a room on another service."
        }
        if (LocationConfig.transportOrNull(transport) in retiredTransports) {
            return "The SEI lane is no longer carried. Use a room on another lane."
        }
        return null
    }

    /**
     * The sentence for a carrier in neither [carriedProviders] nor
     * [retiredProviders] (a name a newer app may know), or null. The one copy
     * of the sentence and of the rule; [refusal] asks it first.
     */
    fun unknownRefusal(provider: String): String? {
        val carrier = LocationConfig.normalizeProvider(provider)
        return if (carrier !in carriedProviders && carrier !in retiredProviders && !ExternalModule.accepts(carrier)) {
            "This version of the app does not carry \"$carrier\" rooms. Update the app."
        } else {
            null
        }
    }

    /**
     * Whether a room on [provider] is the external module's: a carrier the app
     * neither carries nor retired, which the installed module accepts. False
     * in every build without a module.
     */
    fun external(provider: String): Boolean {
        val carrier = LocationConfig.normalizeProvider(provider)
        return carrier !in carriedProviders && carrier !in retiredProviders && ExternalModule.accepts(carrier)
    }

    /** [external] for a location: only an olcRTC room has a carrier. */
    fun external(config: LocationConfig): Boolean =
        config.kind == LocationKind.Olcrtc && external(config.bypassProvider)

    /** [unknownRefusal] for a location: only an olcRTC room has a carrier. */
    fun unknownRefusal(config: LocationConfig): String? =
        if (config.kind != LocationKind.Olcrtc) null else unknownRefusal(config.bypassProvider)

    /**
     * The same question for a location. Only an olcRTC room has a carrier: a
     * core line (VLESS, Hysteria 2, Trojan, Shadowsocks, VMess) is stored with
     * the default carrier as a filler, and is never refused for it.
     */
    fun refusal(config: LocationConfig): String? =
        if (config.kind != LocationKind.Olcrtc) null else refusal(config.bypassProvider, config.transport)
}
