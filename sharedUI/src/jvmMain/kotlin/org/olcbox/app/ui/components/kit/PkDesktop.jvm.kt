package org.olcbox.app.ui.components.kit

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

internal actual val pkIsComputer: Boolean = true

@OptIn(ExperimentalFoundationApi::class)
@Composable
actual fun PkTooltip(text: String, modifier: Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    TooltipArea(
        tooltip = {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, shape)
                    .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            )
        },
        modifier = modifier,
        // Under the control, so that the pointer does not cover what it says.
        tooltipPlacement = TooltipPlacement.ComponentRect(
            anchor = Alignment.BottomCenter,
            alignment = Alignment.BottomCenter,
            offset = DpOffset(0.dp, 4.dp)
        )
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
actual fun PkVerticalScrollbar(state: ScrollState, modifier: Modifier) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(state),
        modifier = modifier.padding(vertical = 4.dp, horizontal = 3.dp),
        style = ScrollbarStyle(
            minimalHeight = 40.dp,
            thickness = 7.dp,
            shape = CircleShape,
            hoverDurationMillis = 200,
            unhoverColor = MaterialTheme.colorScheme.outline,
            hoverColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    )
}
