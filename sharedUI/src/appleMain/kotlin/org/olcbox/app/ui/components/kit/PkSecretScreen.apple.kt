package org.olcbox.app.ui.components.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/**
 * Whether a key, a list's address or a QR code is on the screen. The iPhone's
 * host asks as the app leaves the foreground, and covers its window before the
 * system takes the picture for the app switcher. Main thread.
 */
object SecretScreens {
    private var count = 0

    val shown: Boolean get() = count > 0

    internal fun add(by: Int) {
        count += by
    }
}

@Composable
actual fun PkSecretScreen() {
    DisposableEffect(Unit) {
        SecretScreens.add(1)
        onDispose { SecretScreens.add(-1) }
    }
}
