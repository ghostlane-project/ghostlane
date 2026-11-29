package org.olcbox.app

data class AppInfo(
    val name: String,
    val version: String,
    /**
     * Which build this is: the short git SHA it came from, with `*` when the tree
     * had uncommitted edits, or "local" when there was no git to ask.
     *
     * The version cannot answer that question here. Our patch number is the CI run
     * number, so a nightly and a local Xcode archive both call themselves 1.0.273.
     */
    val build: String = ""
)

object CurrentAppInfo {
    val value: AppInfo = AppInfo(
        name = GeneratedAppInfo.NAME,
        version = GeneratedAppInfo.VERSION,
        build = GeneratedAppInfo.BUILD
    )

    /**
     * What the app calls itself to a host: `Ghostlane/<version> (olcbox)`.
     *
     * A provider reads this line in its panel's list of devices and in its
     * rules, so it carries the app's name. Until 1.0.507 it was
     * `olcbox/<version>`, the name the app had before; that word stays in the
     * comment for a host whose rule looks for it. The iPhone's tunnel sends
     * the same line on its own (iosApp/PacketTunnel/DeviceHeaders.swift).
     */
    val userAgent: String = userAgentOf(value.name, value.version)
}

/** The product a host sees first in the app's User-Agent. */
const val USER_AGENT_PRODUCT = "Ghostlane"

/** `Ghostlane/<version> (<former name>)`, or without the version when the build names none. */
fun userAgentOf(formerName: String, version: String): String {
    val product = if (version.isBlank()) USER_AGENT_PRODUCT else "$USER_AGENT_PRODUCT/${version.trim()}"
    return "$product ($formerName)"
}
