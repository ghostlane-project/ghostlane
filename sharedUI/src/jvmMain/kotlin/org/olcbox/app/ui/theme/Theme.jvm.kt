package org.olcbox.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.desktop.desktopSystemIsDark
import org.jetbrains.skiko.SystemTheme
import org.jetbrains.skiko.currentSystemTheme

/**
 * Compose tells it on Windows and macOS. On Linux it cannot, and the desktop's
 * portal is asked, only when the choice is to follow the system.
 */
@Composable
internal actual fun systemIsDark(): Boolean {
    if (DesktopPaths.os == DesktopOs.Linux) return AppLook.choice != Look.System || desktopSystemIsDark()
    val dark = isSystemInDarkTheme()
    return dark || currentSystemTheme == SystemTheme.UNKNOWN
}

@Composable
internal actual fun PlatformLook(dark: Boolean, content: @Composable () -> Unit) = WithCarriedPictures(content)
