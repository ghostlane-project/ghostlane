package org.olcbox.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable

/** The window's own style, so the host has to leave it to the system for "Like the system". */
@Composable
internal actual fun systemIsDark(): Boolean = isSystemInDarkTheme()

@Composable
internal actual fun PlatformLook(dark: Boolean, content: @Composable () -> Unit) = content()
