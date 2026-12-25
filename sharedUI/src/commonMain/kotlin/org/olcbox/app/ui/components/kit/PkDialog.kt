package org.olcbox.app.ui.components.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.olcbox.app.ui.features.home.components.PkSheetButton

/**
 * A question in the middle of the screen, dressed as the sheets are: the same
 * title, the same two buttons. Every "Remove?" and "Add?" is one of these, so
 * that where a person checks whether to trust what they see, it looks like the
 * app that was there a second before.
 *
 * The buttons stand still and what is above them scrolls: with large text a
 * question that pushed its own answer off the screen could not be answered.
 */
@Composable
fun PkDialog(
    title: String?,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    /** The other answer. Null where there is only one. */
    dismissLabel: String? = null,
    /** What the other answer does, where it is not the same as closing the question. */
    onOther: () -> Unit = onDismiss,
    /** False for a button that only closes, which is not an answer to draw the eye. */
    confirmPrimary: Boolean = true,
    content: (@Composable ColumnScope.() -> Unit)? = null
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = modifier.widthIn(max = 420.dp).fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (title != null) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = pkDisplaySp(20),
                                lineHeight = pkDisplaySp(26),
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.3).sp
                            ),
                            modifier = Modifier.semantics { heading() }
                        )
                    }
                    content?.invoke(this)
                }
                PkEvenRow(gap = 9.dp) {
                    if (dismissLabel != null) {
                        PkSheetButton(label = dismissLabel, onClick = onOther, modifier = Modifier.pkTvFocus())
                    }
                    PkSheetButton(
                        label = confirmLabel,
                        onClick = onConfirm,
                        primary = confirmPrimary,
                        modifier = Modifier.pkTvFocus()
                    )
                }
            }
        }
    }
}

/** The sentence of a question. */
@Composable
fun PkDialogText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
