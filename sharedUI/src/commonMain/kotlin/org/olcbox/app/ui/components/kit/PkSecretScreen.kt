package org.olcbox.app.ui.components.kit

import androidx.compose.runtime.Composable

/**
 * Put inside whatever shows a server's key, a list's address or a QR code of
 * one. While it is on the screen the phone keeps a picture of it from anyone
 * else: on Android the window takes no screenshot and is blank in the recents,
 * on iPhone the app's card in the app switcher is covered.
 */
@Composable
expect fun PkSecretScreen()
