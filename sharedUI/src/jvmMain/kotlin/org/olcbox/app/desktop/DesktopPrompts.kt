package org.olcbox.app.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.close_ask_body
import multiplatform_app.sharedui.generated.resources.close_ask_keep
import multiplatform_app.sharedui.generated.resources.close_ask_quit
import multiplatform_app.sharedui.generated.resources.close_ask_title
import org.jetbrains.compose.resources.stringResource

/** A passing word at the foot of the window; a press sends it away sooner. */
@Composable
fun DesktopNotice(text: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        modifier = modifier
            .padding(horizontal = 20.dp)
            .widthIn(max = 420.dp)
            .clip(shape)
            .clickable(onClick = onClose),
        shape = shape,
        color = MaterialTheme.colorScheme.inverseSurface,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            color = MaterialTheme.colorScheme.inverseOnSurface,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * Asked when the window is closed with the VPN on and no tray to go into.
 * Closing the question itself changes nothing.
 */
@Composable
fun CloseQuestion(onQuit: () -> Unit, onKeep: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.close_ask_title)) },
        text = { Text(stringResource(Res.string.close_ask_body)) },
        confirmButton = { TextButton(onClick = onKeep) { Text(stringResource(Res.string.close_ask_keep)) } },
        dismissButton = { TextButton(onClick = onQuit) { Text(stringResource(Res.string.close_ask_quit)) } }
    )
}
