package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64

/** The words by which links waive the check of a certificate, in lower case and without `-` and `_`. */
private val WAIVERS = setOf("allowinsecure", "insecure", "skipcertverify")

/** The links that have a certificate to check and say so in their query. */
private val CHECKED = listOf("vless://", "trojan://", "hysteria2://", "hy2://", "tuic://", "anytls://", "masque://")

/**
 * [link] with the check of its server's certificate [waived] or not, whatever it says itself. A
 * line under Reality has no certificate, and the core refuses one that asks to waive it: it only
 * loses the word. A link without a certificate stays as it is.
 */
internal fun withCertificateCheck(link: String, waived: Boolean): String {
    if (link.startsWith(VMESS)) return vmessWithCheck(link, waived)
    if (CHECKED.none { link.startsWith(it) }) return link
    val head = link.substringBefore('#')
    val said = head.substringAfter('?', "").split('&').filter { it.isNotEmpty() && !waives(it.substringBefore('=')) }
    val reality = said.any { it.startsWith("pbk=", ignoreCase = true) || it.equals("security=reality", ignoreCase = true) }
    val query = if (waived && !reality) said + "allowInsecure=1" else said
    return head.substringBefore('?') + (if (query.isEmpty()) "" else query.joinToString("&", "?")) + link.substring(head.length)
}

private fun vmessWithCheck(link: String, waived: Boolean): String {
    val text = LinkParser.decodeBase64(link.removePrefix(VMESS)) ?: return link
    val fields = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return link
    val kept = fields.filterKeys { !waives(it) }
    val said = JsonObject(if (waived) kept + ("allowInsecure" to JsonPrimitive("1")) else kept)
    return VMESS + Base64.Default.encode(said.toString().encodeToByteArray())
}

private const val VMESS = "vmess://"

private fun waives(name: String): Boolean = name.lowercase().filterNot { it == '-' || it == '_' } in WAIVERS
