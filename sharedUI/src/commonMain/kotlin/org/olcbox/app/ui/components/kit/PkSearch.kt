package org.olcbox.app.ui.components.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette

/**
 * The round magnifier that opens the search: first in the chip row, the size of
 * a chip, so the row stays as tall as it was.
 */
@Composable
fun PkSearchButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalPkPalette.current
    PkTooltip(label, modifier) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                .clickable(
                    interactionSource = null,
                    indication = pkHighlight(CircleShape),
                    onClickLabel = label,
                    role = Role.Button,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = PkIcons.Search,
                contentDescription = label,
                tint = palette.textDim,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

/**
 * The search field over the room list: a magnifier, the text, and a clear
 * button once there is text. The border is the accent while the field is in use.
 *
 * [onEscape] is the Esc key of a hardware keyboard; where it leaves the field is
 * the caller's to say.
 */
@Composable
fun PkSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    label: String,
    placeholder: String,
    clearLabel: String,
    focusRequester: FocusRequester,
    onEscape: () -> Unit,
    modifier: Modifier = Modifier,
    autoFocus: Boolean = false,
    onFocusedChange: (Boolean) -> Unit = {},
    keyboard: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    /** The keyboard's own button; with none it closes the keyboard, since the list is searched by the letter. */
    onDone: (() -> Unit)? = null
) {
    val palette = LocalPkPalette.current
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    LaunchedEffect(autoFocus) {
        if (autoFocus) focusRequester.requestFocus()
    }
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .focusRequester(focusRequester)
            .onFocusChanged {
                focused = it.isFocused
                onFocusedChange(it.isFocused)
            }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onEscape()
                    true
                } else {
                    false
                }
            }
            .semantics { contentDescription = label },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(palette.accent),
        keyboardOptions = keyboard,
        keyboardActions = KeyboardActions { if (onDone != null) onDone() else focusManager.clearFocus() },
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(
                        1.dp,
                        if (focused || query.isNotEmpty()) palette.accent else MaterialTheme.colorScheme.outlineVariant,
                        shape
                    )
                    .padding(start = 11.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = PkIcons.Search,
                    contentDescription = null,
                    tint = palette.textDim,
                    modifier = Modifier.size(17.dp)
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    inner()
                }
                if (query.isNotEmpty()) {
                    PkTooltip(clearLabel) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = null,
                                    indication = pkHighlight(CircleShape),
                                    onClickLabel = clearLabel,
                                    role = Role.Button
                                ) {
                                    onQueryChange("")
                                    focusRequester.requestFocus()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = PkIcons.Close,
                                contentDescription = clearLabel,
                                tint = palette.textDim,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }
    )
}
