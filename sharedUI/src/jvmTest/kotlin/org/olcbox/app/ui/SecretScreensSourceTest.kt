package org.olcbox.app.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Every place that puts a key, a list's address or a QR code on a phone's
 * screen says so (`PkSecretScreen`). What the flag does needs a phone; that it
 * is asked for is read from the source. Files are relative to `sharedUI/`.
 */
class SecretScreensSourceTest {
    private val ui = "kotlin/org/olcbox/app/ui"

    /** The file, and the function in it that shows the secret. */
    private val places = listOf(
        "src/commonMain/$ui/features/locations/LocationSettingsScreen.kt" to "fun LocationSettingsScreen",
        "src/commonMain/$ui/components/ApplicationSettingsSheet.kt" to "fun SharedSubscriptionsSettingsContent",
        "src/commonMain/$ui/components/ApplicationSettingsSheet.kt" to "if (revealLanPassword)",
        "src/commonMain/$ui/components/RouterExportSheet.kt" to "fun RouterExportSheet",
        "src/androidMain/$ui/activities/AndroidConfigShareSheet.kt" to "fun AndroidConfigShareSheet",
        "src/androidMain/$ui/tv/PhoneImportSheet.kt" to "fun PhoneImportSheet",
    )

    @Test
    fun whatShowsAKeyOrAListSAddressSaysSo() {
        for ((path, start) in places) {
            val text = File(path).readText()
            val from = text.indexOf(start)
            assertTrue(from >= 0, "$path has no $start")
            val next = text.indexOf("\n@Composable", from + start.length).takeIf { it >= 0 } ?: text.length
            assertTrue("PkSecretScreen()" in text.substring(from, next), "$path: $start")
        }
    }
}
