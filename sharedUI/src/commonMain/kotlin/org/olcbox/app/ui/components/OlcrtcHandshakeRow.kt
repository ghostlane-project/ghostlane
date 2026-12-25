package org.olcbox.app.ui.components

import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.olcrtc_chrome_dtls
import multiplatform_app.sharedui.generated.resources.olcrtc_chrome_dtls_note
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import org.olcbox.app.ui.components.kit.pkTvFocus
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.olcbox.app.ui.components.kit.PkSwitch
import org.olcbox.app.ui.theme.LocalPkPalette

/**
 * The experimental switch for olcRTC's Chrome-shaped DTLS handshake
 * ([org.olcbox.app.data.model.RoutingSettings.olcrtcChromeDtls]), drawn as a
 * card like the connection screen's other rows. One composable for the
 * Android connection screen and the shared one desktop and iOS use.
 */
@Composable
fun OlcrtcHandshakeRow(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    ConnectionSwitchRow(
        title = stringResource(Res.string.olcrtc_chrome_dtls),
        note = stringResource(Res.string.olcrtc_chrome_dtls_note),
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange
    )
}

/**
 * A switch of the connection screen: its name, under it what turning it on
 * costs or does, and the switch. The handshake row above is one; the Linux
 * desktop's kill switch is the other.
 */
@Composable
fun ConnectionSwitchRow(
    title: String,
    note: String?,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .pkTvFocus()
            .clip(RoundedCornerShape(16.dp))
            // One stop for a screen reader and a remote: the row is the switch.
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 60.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                if (note != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalPkPalette.current.textDim
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            PkSwitch(checked = checked, enabled = enabled)
        }
    }
}
