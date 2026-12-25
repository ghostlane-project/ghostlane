package org.olcbox.app.ui.components.kit

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * What a computer with a mouse has and a phone does not: a name that shows when
 * the pointer rests on a button, and a bar that says how long a list is.
 */

/** Whether this build runs on a computer. */
internal expect val pkIsComputer: Boolean

/** [pkIsComputer], where a test draws a phone on a computer. */
val LocalPkComputer = staticCompositionLocalOf { pkIsComputer }

/**
 * [content], with [text] shown beside it while the mouse rests on it. Plain
 * content where there is no mouse. For a control that is only a picture.
 */
@Composable
expect fun PkTooltip(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit)

/** The bar beside a list scrolled by [state]; nothing where a finger scrolls. */
@Composable
expect fun PkVerticalScrollbar(state: ScrollState, modifier: Modifier = Modifier)
