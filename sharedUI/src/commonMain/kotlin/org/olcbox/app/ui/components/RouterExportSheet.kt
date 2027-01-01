package org.olcbox.app.ui.components

import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_close
import multiplatform_app.sharedui.generated.resources.copied
import multiplatform_app.sharedui.generated.resources.router_copy_link
import multiplatform_app.sharedui.generated.resources.router_export_note
import multiplatform_app.sharedui.generated.resources.router_export_title
import multiplatform_app.sharedui.generated.resources.router_none
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.ui.components.kit.PkSecretScreen
import org.olcbox.app.ui.components.kit.pkTvFocus
import org.olcbox.app.data.share.SubscriptionShareItem
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.RouterExport
import org.olcbox.app.net.TransportSpec
import org.olcbox.app.ui.components.kit.PkBottomSheet
import org.olcbox.app.ui.components.kit.pkTied
import org.olcbox.app.ui.components.kit.pkSubscriptionIsSecret
import org.olcbox.app.ui.features.home.components.PkSheetButton
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.ui.theme.LocalPkPalette

/** One server a router can carry: its name, its share link, and what the link parses to. */
data class RouterEntry(val name: String, val link: String, val spec: OutboundSpec)

/**
 * Whether a server list offers "Router" at all. Not an encrypted one: its provider
 * chose that no one reads its servers out of it (owner's decision, 2026-09-25).
 */
fun offersRouterExport(item: SubscriptionShareItem): Boolean = !pkSubscriptionIsSecret(item.url, item.originLink, item.hidden)

/**
 * The servers of the list at [url] a router can carry. An olcRTC room and a
 * relay line need the app, so they have none.
 */
fun routerEntries(locations: List<LocationItem>, url: String): List<RouterEntry> =
    locations
        .filter { it.subscriptionUrl?.trim() == url.trim() }
        .mapNotNull { item ->
            val link = item.config?.rawLink?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val spec = LinkParser.parse(link)?.takeUnless(RouterExport::needsRelay) ?: return@mapNotNull null
            RouterEntry(item.fullName, link, spec)
        }

/**
 * A server list's servers in the forms a router takes (see [RouterExport]): the link
 * for Podkop's URL mode, a sing-box outbound for its outbound mode, an Xray outbound
 * for XKeen. Each copies to the clipboard through [onCopy].
 */
@Composable
fun RouterExportSheet(entries: List<RouterEntry>, onCopy: (String) -> Unit, onDismiss: () -> Unit) {
    val palette = LocalPkPalette.current
    var copied by remember { mutableStateOf<Pair<Int, String>?>(null) }
    PkBottomSheet(
        title = stringResource(Res.string.router_export_title),
        subtitle = null,
        onDismiss = onDismiss
    ) {
        PkSecretScreen()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // The note and the servers scroll together in what the button under
            // them leaves; the button closes the sheet and is always there.
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            Text(
                stringResource(Res.string.router_export_note),
                style = MaterialTheme.typography.bodySmall,
                color = palette.textDim
            )
            if (entries.isEmpty()) {
                Text(
                    stringResource(Res.string.router_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                entries.forEachIndexed { index, entry ->
                    Column {
                        Text(
                            pkTied(entry.name),
                            // No tracking, for the flag a server's name opens with.
                            style = LocalTextStyle.current.copy(letterSpacing = 0.sp),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(entry.spec.routerLabel(), fontSize = 12.sp, color = palette.textDim)
                        // Wraps: three buttons do not fit a narrow phone's line at
                        // a large text size, and the third was a column of letters.
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            val forms = listOfNotNull(
                                LINK to entry.link,
                                RouterExport.singBoxOutbound(entry.spec)?.let { outbound ->
                                    (RouterExport.singBoxMinimumVersion(entry.spec)?.let { "$SING_BOX $it+" } ?: SING_BOX) to outbound
                                },
                                RouterExport.xrayOutbound(entry.spec)?.let { outbound ->
                                    (RouterExport.xrayMinimumVersion(entry.spec)?.let { "$XRAY $it+" } ?: XRAY) to outbound
                                }
                            )
                            forms.forEach { (form, text) ->
                                TextButton(modifier = Modifier.pkTvFocus(), onClick = {
                                    onCopy(text)
                                    copied = index to form
                                }) {
                                    Text(
                                        if (copied == index to form) stringResource(Res.string.copied)
                                        else if (form == LINK) stringResource(Res.string.router_copy_link)
                                        else form
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
            PkSheetButton(label = stringResource(Res.string.action_close), onClick = onDismiss)
        }
    }
}

private const val LINK = "link"
private const val SING_BOX = "sing-box"
private const val XRAY = "Xray"

/** `VLESS · Reality · XHTTP`: what a router's own form will ask for, in its words. */
internal fun OutboundSpec.routerLabel(): String = when (this) {
    is OutboundSpec.Vless -> listOf("VLESS", if (publicKey.isNotBlank()) "Reality" else if (plain) "No TLS" else "TLS", transport.routerLabel())
    is OutboundSpec.Hysteria2 -> listOf("Hysteria2")
    is OutboundSpec.Trojan -> listOf("Trojan", transport.routerLabel())
    is OutboundSpec.Shadowsocks -> listOf("Shadowsocks", method)
    is OutboundSpec.Vmess -> listOf("VMess", transport.routerLabel())
    is OutboundSpec.Socks -> listOf("SOCKS5")
    is OutboundSpec.Tuic -> listOf("TUIC")
    is OutboundSpec.AnyTls -> listOf("AnyTLS", if (reality != null) "Reality" else "TLS")
    is OutboundSpec.WireGuard -> listOf(if (obfuscated) "AmneziaWG" else "WireGuard")
    is OutboundSpec.Masque -> listOf("MASQUE", if (overTcp) "HTTP/2" else "HTTP/3")
}.filter { it.isNotBlank() }.joinToString(" · ")

private fun TransportSpec.routerLabel(): String = when (this) {
    TransportSpec.Tcp -> "TCP"
    is TransportSpec.Grpc -> "gRPC"
    is TransportSpec.Ws -> "WebSocket"
    is TransportSpec.HttpUpgrade -> "HTTPUpgrade"
    is TransportSpec.Http -> "HTTP/2"
    is TransportSpec.Xhttp -> "XHTTP"
}
