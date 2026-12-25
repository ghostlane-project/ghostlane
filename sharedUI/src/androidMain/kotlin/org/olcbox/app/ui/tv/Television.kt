package org.olcbox.app.ui.tv

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import org.olcbox.app.ui.components.kit.LocalTelevision

/** A television: the UI mode says so, or the device runs the TV launcher. */
fun Context.isTelevision(): Boolean =
    getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

/** Any camera at all, front or back: without one there is nothing to scan a code with. */
fun Context.hasCamera(): Boolean = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

/**
 * On a television every control is reached with a D-pad. The mark that shows
 * where the focus is belongs to the whole app (pkHighlight); what is left to say
 * here is that this is a television, for the few things that differ on one.
 */
@Composable
fun TelevisionAware(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val television = remember(context) { context.isTelevision() }
    CompositionLocalProvider(LocalTelevision provides television, content = content)
}
