package org.olcbox.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import org.jetbrains.skiko.SystemTheme
import org.jetbrains.skiko.currentSystemTheme

/**
 * Windows and macOS say which they are in. Where Compose cannot tell (Linux),
 * the answer is dark: the look the app has had there all along.
 */
@Composable
internal actual fun systemIsDark(): Boolean {
    val dark = isSystemInDarkTheme()
    return dark || currentSystemTheme == SystemTheme.UNKNOWN
}

@Composable
internal actual fun PlatformLook(dark: Boolean, content: @Composable () -> Unit) = WithCarriedPictures(content)
