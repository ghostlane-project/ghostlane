package org.olcbox.app.ui.components.kit

import androidx.compose.runtime.Composable

/**
 * For the inside of a sheet or a dialog. On Android each is a window of its own,
 * with its own say on the colour of the clock and the navigation buttons.
 */
@Composable
expect fun PkWindowBars()
