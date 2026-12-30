package org.olcbox.app.ui.components

import androidx.compose.runtime.Composable
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_continue
import multiplatform_app.sharedui.generated.resources.expiry_notice_ask
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.ui.components.kit.PkDialog
import org.olcbox.app.ui.components.kit.PkDialogText

/**
 * One line of our own before the iPhone asks whether the app may show notices:
 * who wants them, and how many there will be.
 *
 * One button and no way to wave it away, as the camera's message has it
 * ([CameraRationaleSheet]): App Review reads anything else as the system's
 * question being put off (guideline 5.1.1(iv)). The answer is given there.
 */
@Composable
fun ExpiryNoticeAskDialog(onContinue: () -> Unit) {
    PkDialog(
        title = null,
        onDismiss = {},
        confirmLabel = stringResource(Res.string.action_continue),
        onConfirm = onContinue
    ) {
        PkDialogText(stringResource(Res.string.expiry_notice_ask))
    }
}
