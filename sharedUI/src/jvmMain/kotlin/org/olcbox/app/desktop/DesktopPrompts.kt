package org.olcbox.app.desktop

import androidx.compose.runtime.Composable
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.close_ask_body
import multiplatform_app.sharedui.generated.resources.close_ask_keep
import multiplatform_app.sharedui.generated.resources.close_ask_quit
import multiplatform_app.sharedui.generated.resources.close_ask_title
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.ui.components.kit.PkDialog
import org.olcbox.app.ui.components.kit.PkDialogText

/**
 * Asked when the window is closed with the VPN on and no tray to go into.
 * Closing the question itself changes nothing.
 */
@Composable
fun CloseQuestion(onQuit: () -> Unit, onKeep: () -> Unit, onDismiss: () -> Unit) {
    PkDialog(
        title = stringResource(Res.string.close_ask_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(Res.string.close_ask_keep),
        onConfirm = onKeep,
        dismissLabel = stringResource(Res.string.close_ask_quit),
        onOther = onQuit
    ) {
        PkDialogText(stringResource(Res.string.close_ask_body))
    }
}
