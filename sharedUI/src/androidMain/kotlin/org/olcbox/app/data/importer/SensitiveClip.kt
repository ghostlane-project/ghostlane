package org.olcbox.app.data.importer

import android.content.ClipData
import android.content.ClipDescription
import android.os.Build
import android.os.PersistableBundle

/**
 * A clip of text the person copies from the app: a list link, a key or a server
 * link. On Android 13 and later it is marked sensitive, so the clipboard preview
 * and keyboards do not show it.
 */
fun sensitiveClip(label: String, text: String): ClipData {
    val clip = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    return clip
}
