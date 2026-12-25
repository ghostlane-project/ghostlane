package org.olcbox.app.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_close
import multiplatform_app.sharedui.generated.resources.update_replaced
import multiplatform_app.sharedui.generated.resources.update_replaced_title
import multiplatform_app.sharedui.generated.resources.update_saved
import multiplatform_app.sharedui.generated.resources.update_saved_title
import org.jetbrains.compose.resources.stringResource

/**
 * What to do once an update is downloaded and the app cannot finish it by
 * itself. It stays until closed: it is an instruction, and the person may be
 * reading it next to the folder that just opened.
 *
 * [savedFile] is where the new program waits, or null when it has already taken
 * the old one's place.
 */
@Composable
fun ApplicationUpdateDoneDialog(savedFile: String?, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Text(stringResource(if (savedFile == null) Res.string.update_replaced_title else Res.string.update_saved_title))
        },
        text = {
            Text(
                if (savedFile == null) stringResource(Res.string.update_replaced)
                // Isolated, so that a path keeps its own direction inside a right-to-left sentence.
                else stringResource(Res.string.update_saved, "\u2066$savedFile\u2069")
            )
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(Res.string.action_close)) } }
    )
}
