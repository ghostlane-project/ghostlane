package org.olcbox.app.ui.components.kit

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import java.util.WeakHashMap

/** `FLAG_SECURE` on the window of the sheet, or else of the screen, while shown. */
@Composable
actual fun PkSecretScreen() {
    val view = LocalView.current
    val context = LocalContext.current
    val window = (view.parent as? DialogWindowProvider)?.window ?: context.activity()?.window ?: return
    DisposableEffect(window) {
        SecretWindows.hold(window)
        onDispose { SecretWindows.release(window) }
    }
}

private tailrec fun Context.activity(): Activity? =
    this as? Activity ?: (this as? ContextWrapper)?.baseContext?.activity()

/** Two secret things can share a window: the flag goes with the last of them. Main thread. */
private object SecretWindows {
    private val held = WeakHashMap<Window, Int>()

    fun hold(window: Window) {
        val count = held[window] ?: 0
        if (count == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        held[window] = count + 1
    }

    fun release(window: Window) {
        val count = (held[window] ?: return) - 1
        if (count > 0) {
            held[window] = count
        } else {
            held.remove(window)
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
