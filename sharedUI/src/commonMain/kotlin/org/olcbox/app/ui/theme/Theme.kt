package org.olcbox.app.ui.theme

import org.olcbox.app.ui.components.kit.pkHighlight
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/** The app's colours and type in the chosen look. See [AppLook]. */
@Composable
fun AppTheme(
    content: @Composable () -> Unit
) {
    val dark = lookIsDark()
    CompositionLocalProvider(LocalPkPalette provides lookPalette(dark)) {
        MaterialTheme(colorScheme = lookColorScheme(dark), typography = getAppTypography()) {
            ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                PlatformLook(dark) {
                    // What nobody gave a colour is drawn in this one, and Material's own
                    // answer is black until something stands between the theme and the
                    // text. On the dark ground that is a text, or a sign in front of a
                    // name, that is not there.
                    CompositionLocalProvider(
                        LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                        // And what shows where the mouse, the keyboard or a finger is.
                        LocalIndication provides pkHighlight()
                    ) {
                        PkBoundedTextScale(content)
                    }
                }
            }
        }
    }
}

/** Whether the system asks for dark, and again when it changes its mind. */
@Composable
internal expect fun systemIsDark(): Boolean

/** What a system adds around the theme: its bars, its letters. */
@Composable
internal expect fun PlatformLook(dark: Boolean, content: @Composable () -> Unit)

/**
 * The largest text setting the screens are laid out for, and tested at.
 *
 * Android stops at this. An iPhone's accessibility sizes go on to three times
 * the default, where a room's name is six letters to a line and the board is one
 * card to a screen — larger letters, and less that can be read. So the setting is
 * followed as far as twice, and no further.
 */
const val MAX_FONT_SCALE = 2f

/** [content] at the user's text size, held to [MAX_FONT_SCALE]. */
@Composable
fun PkBoundedTextScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    if (density.fontScale <= MAX_FONT_SCALE) {
        content()
    } else {
        CompositionLocalProvider(
            LocalDensity provides Density(density.density, MAX_FONT_SCALE),
            content = content
        )
    }
}
