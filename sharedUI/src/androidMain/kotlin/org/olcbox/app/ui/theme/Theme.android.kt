package org.olcbox.app.ui.theme

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun systemIsDark(): Boolean = isSystemInDarkTheme()

/**
 * The activity's bars and window follow the look, again each time it changes,
 * and after every new configuration: `enableEdgeToEdge` listens for one with the
 * style of its first call only, so a turn of the phone would put back the bars
 * of the look the activity was created in.
 */
@Composable
internal actual fun PlatformLook(dark: Boolean, content: @Composable () -> Unit) {
    val activity = LocalContext.current.activity()
    LaunchedEffect(activity, dark, LocalConfiguration.current) { activity?.dress(dark) }
    content()
}

/**
 * Before the first frame: the bars and the window's ground in the chosen look,
 * so that a start in the light one does not blink dark.
 */
fun ComponentActivity.dressForLook() {
    val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
    dress(AppLook.choice.isDark(systemDark = night == Configuration.UI_MODE_NIGHT_YES))
}

private fun ComponentActivity.dress(dark: Boolean) {
    // Said outright rather than left to the phone's theme: the icons follow the
    // app's look. The scrim is for Androids that cannot draw dark icons.
    val bars = if (dark) {
        SystemBarStyle.dark(Color.TRANSPARENT)
    } else {
        SystemBarStyle.light(Color.TRANSPARENT, Color.argb(0x80, 0x1B, 0x1B, 0x1B))
    }
    enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    window.setBackgroundDrawable(ColorDrawable(lookColorScheme(dark).background.toArgb()))
}

private tailrec fun Context.activity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
