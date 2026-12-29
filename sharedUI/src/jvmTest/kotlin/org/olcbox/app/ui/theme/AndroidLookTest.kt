package org.olcbox.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Android's own files around the look. What the system draws before any code of
 * the app runs comes from these, and no test runs on a phone.
 */
class AndroidLookTest {
    private val main = File("../androidApp/src/main")

    private fun colour(name: String): Int {
        val text = main.resolve("res/values/themes.xml").readText()
        val hex = Regex("""<color name="$name">#([0-9A-Fa-f]{6})</color>""").find(text)!!.groupValues[1]
        return Color(0xFF000000 or hex.toLong(16)).toArgb()
    }

    /** The colour each style of a file starts an app on. */
    private fun splashes(folder: String): Map<String, String> =
        Regex("""<style name="([\w.]+)"[^>]*>(.*?)</style>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(main.resolve("res/$folder/themes.xml").readText())
            .associate { style ->
                style.groupValues[1] to
                    Regex("""windowSplashScreenBackground">@color/(\w+)<""").find(style.groupValues[2])!!.groupValues[1]
            }

    @Test fun theSplashOfEachChoiceIsItsGround() {
        val light = lookColorScheme(dark = false).background.toArgb()
        val dark = lookColorScheme(dark = true).background.toArgb()
        val day = splashes("values-v31")
        val night = splashes("values-night-v31")
        assertEquals(dark, colour(day.getValue("Theme.Ghostlane")))
        assertEquals(light, colour(day.getValue("Theme.Ghostlane.Light")))
        assertEquals(light, colour(day.getValue("Theme.Ghostlane.System")))
        assertEquals(dark, colour(night.getValue("Theme.Ghostlane.System")))
    }

    /** The dot is the only accent on it, and lime is not seen on the pale ground. */
    @Test fun theLightSplashsMarkIsInTheLightLooksAccent() {
        val accent = "#%06X".format(lookPalette(dark = false).accent.toArgb() and 0xFFFFFF)
        assertTrue("\"$accent\"" in main.resolve("res/drawable/ic_splash_light.xml").readText())
        assertTrue("\"$accent\"" in File("../tools/render-appicons.py").readText())
    }

    private fun shared(path: String): String = File("src/$path").readText()

    @Test fun theBarsFollowTheLookAlsoInASheetsOwnWindow() {
        val theme = shared("androidMain/kotlin/org/olcbox/app/ui/theme/Theme.android.kt")
        assertTrue("SystemBarStyle.dark(" in theme && "SystemBarStyle.light(" in theme)
        for (sheet in listOf(
            "commonMain/kotlin/org/olcbox/app/ui/components/kit/PkSheet.kt",
            "commonMain/kotlin/org/olcbox/app/ui/components/kit/PkDialog.kt",
            "androidMain/kotlin/org/olcbox/app/ui/activities/AndroidConfigShareSheet.kt"
        )) {
            assertTrue("PkWindowBars()" in shared(sheet), "$sheet leaves its bars as they were")
        }
    }

    // The activity keeps itself over a turn of the phone, and androidx then puts
    // back the bars it was first told of.
    @Test fun theBarsAreDressedAgainAfterANewConfiguration() {
        val manifest = main.resolve("AndroidManifest.xml").readText()
        assertTrue("orientation" in Regex("""AppActivity"\s+android:configChanges="([^"]*)"""").find(manifest)!!.groupValues[1])
        val theme = shared("androidMain/kotlin/org/olcbox/app/ui/theme/Theme.android.kt")
        val keys = Regex("""LaunchedEffect\((.*?)\) \{ activity\?\.dress\(dark\) }""").find(theme)?.groupValues?.get(1).orEmpty()
        assertTrue("LocalConfiguration.current" in keys, "dressed again only for: $keys")
    }

    @Test fun theNextStartsSplashIsToldOfTheChoice() {
        val activity = main.resolve("kotlin/org/olcbox/app/AppActivity.kt").readText()
        assertTrue("setSplashScreenTheme(" in activity)
        for (look in Look.entries) assertTrue("Look.${look.name} -> R.style.Theme_Ghostlane" in activity, look.name)
    }

    @Test fun theChosenLookIsHandedInAndPutOnBeforeAnythingIsDrawn() {
        val app = main.resolve("kotlin/org/olcbox/app/App.kt").readText()
        assertTrue("AppLook.use(AndroidLookStore(this))" in app)
        val activities = listOf(
            main.resolve("kotlin/org/olcbox/app/AppActivity.kt"),
            File("src/androidMain/kotlin/org/olcbox/app/ui/activities/QrScannerActivity.kt")
        )
        for (activity in activities) {
            val text = activity.readText()
            assertTrue(text.indexOf("dressForLook()") in 0 until text.indexOf("setContent {"), "${activity.name} starts undressed")
            assertTrue("SystemBarStyle" !in text, "${activity.name} says the bars' colour itself")
        }
    }
}
