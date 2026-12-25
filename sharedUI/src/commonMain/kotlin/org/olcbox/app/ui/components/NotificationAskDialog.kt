package org.olcbox.app.ui.components

import androidx.compose.runtime.Composable
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_continue
import multiplatform_app.sharedui.generated.resources.action_later
import multiplatform_app.sharedui.generated.resources.notification_ask
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.ui.components.kit.PkDialog
import org.olcbox.app.ui.components.kit.PkDialogText

/** One line of our own before Android asks for the permission to notify: what it is for. */
@Composable
fun NotificationAskDialog(onContinue: () -> Unit, onLater: () -> Unit) {
    PkDialog(
        title = null,
        onDismiss = onLater,
        confirmLabel = stringResource(Res.string.action_continue),
        onConfirm = onContinue,
        dismissLabel = stringResource(Res.string.action_later)
    ) {
        PkDialogText(stringResource(Res.string.notification_ask))
    }
}
