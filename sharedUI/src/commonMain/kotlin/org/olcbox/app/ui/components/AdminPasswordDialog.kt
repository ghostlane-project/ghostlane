package org.olcbox.app.ui.components

import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.action_cancel
import multiplatform_app.sharedui.generated.resources.admin_enter_code
import multiplatform_app.sharedui.generated.resources.admin_incorrect
import multiplatform_app.sharedui.generated.resources.admin_unlock
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.Modifier
import org.olcbox.app.ui.components.kit.PkDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation

/**
 * Admin unlock dialog. [onSubmit] returns true when the password is correct
 * (dialog dismisses); false shows an inline error without closing.
 */
@Composable
fun AdminPasswordDialog(
    onDismiss: () -> Unit,
    onSubmit: (String) -> Boolean,
) {
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.admin_enter_code)
    PkDialog(
        title = title,
        onDismiss = onDismiss,
        confirmLabel = stringResource(Res.string.admin_unlock),
        onConfirm = { if (onSubmit(pw)) onDismiss() else error = true },
        dismissLabel = stringResource(Res.string.action_cancel)
    ) {
        OutlinedTextField(
            value = pw,
            onValueChange = { pw = it; error = false },
            singleLine = true,
            isError = error,
            visualTransformation = PasswordVisualTransformation(),
            supportingText = if (error) ({ Text(stringResource(Res.string.admin_incorrect)) }) else null,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = title }
        )
    }
}
