package org.olcbox.app.ui.components.kit

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

internal actual val pkIsComputer: Boolean = false

@Composable
actual fun PkTooltip(text: String, modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier) { content() }
}

@Composable
actual fun PkVerticalScrollbar(state: ScrollState, modifier: Modifier) = Unit
