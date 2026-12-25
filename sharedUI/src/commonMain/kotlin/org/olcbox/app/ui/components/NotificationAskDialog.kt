package org.olcbox.app.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_continue
import multiplatform_app.sharedui.generated.resources.action_later
import multiplatform_app.sharedui.generated.resources.notification_ask
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.ui.components.kit.pkTvFocus

/** One line of our own before Android asks for the permission to notify: what it is for. */
@Composable
fun NotificationAskDialog(onContinue: () -> Unit, onLater: () -> Unit) {
    AlertDialog(
        onDismissRequest = onLater,
        text = { Text(stringResource(Res.string.notification_ask)) },
        confirmButton = {
            TextButton(onClick = onContinue, modifier = Modifier.pkTvFocus()) {
                Text(stringResource(Res.string.action_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = onLater, modifier = Modifier.pkTvFocus()) {
                Text(stringResource(Res.string.action_later))
            }
        }
    )
}
