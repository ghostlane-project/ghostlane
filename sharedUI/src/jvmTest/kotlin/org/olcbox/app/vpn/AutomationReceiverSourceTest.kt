package org.olcbox.app.vpn

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The receiver for automation apps, read from the source: it cannot be run in
 * a test (it needs a phone), and what must not drift is what is written down.
 * Files are read relative to `sharedUI/`, where the tests run.
 */
class AutomationReceiverSourceTest {
    private val manifestFile = File("../androidApp/src/main/AndroidManifest.xml")
    private val receiverFile = File("../androidApp/src/main/kotlin/org/olcbox/app/AutomationReceiver.kt")
    private val controlFile = File("src/androidMain/kotlin/org/olcbox/app/vpn/AutomationControl.kt")

    private fun manifest(): String =
        manifestFile.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")

    private fun startTags(text: String): List<String> =
        Regex("<(?:activity|activity-alias|service|receiver|provider)\\b[^>]*>", RegexOption.DOT_MATCHES_ALL)
            .findAll(text).map { it.value }.toList()

    private fun nameOf(tag: String): String =
        Regex("android:name=\"([^\"]+)\"").find(tag)!!.groupValues[1]

    @Test
    fun theFilesAreWhereTheTestLooksForThem() {
        assertTrue(manifestFile.isFile, "the main manifest is not at ${manifestFile.path}")
        assertTrue(receiverFile.isFile, "AutomationReceiver.kt is not at ${receiverFile.path}")
        assertTrue(controlFile.isFile, "AutomationControl.kt is not at ${controlFile.path}")
    }

    @Test
    fun theManifestDeclaresTheReceiverExportedWithExactlyTheThreeActions() {
        val text = manifest()
        val receivers = Regex("<receiver\\b.*?</receiver>", RegexOption.DOT_MATCHES_ALL)
            .findAll(text).map { it.value }.toList()
        assertEquals(1, receivers.size, "the main manifest should declare exactly one receiver")
        val receiver = receivers.single()
        assertEquals(".AutomationReceiver", nameOf(startTags(receiver).single()))
        assertTrue("android:exported=\"true\"" in receiver, "the receiver must be exported")
        assertFalse("android:permission" in receiver, "no permission: an automation app could not hold one of ours")
        val actions = Regex("<action\\s+android:name=\"([^\"]+)\"").findAll(receiver)
            .map { it.groupValues[1] }.toList()
        assertEquals(3, actions.size, "the filter names exactly three actions: $actions")
        assertEquals(AutomationRule.ACTIONS, actions.toSet(), "the manifest's actions are not the constants of AutomationRule")
    }

    /**
     * A new exported component fails this until somebody decides it: add it to
     * the list here only after asking what an app that is not ours can do with it.
     */
    @Test
    fun theExportedComponentsAreExactlyTheKnownOnes() {
        val exported = startTags(manifest())
            .filter { "android:exported=\"true\"" in it }
            .map { nameOf(it) }
            .toSet()
        assertEquals(
            setOf(".AppActivity", ".QuickSettingsTileService", ".AutomationReceiver"),
            exported,
            "the exported components of the main manifest changed"
        )
    }

    @Test
    fun theReceiverReadsTheSettingBeforeAnythingElse() {
        val source = receiverFile.readText()
        val start = source.indexOf("override fun onReceive")
        assertTrue(start >= 0, "onReceive is missing")
        val body = source.substring(start)
        val setting = body.indexOf(".isEnabled()")
        assertTrue(setting >= 0, "the receiver never reads the setting")
        for (other in listOf("AutomationControl.", "AutomationRule.", "openApp(", "intent?.action", "intent.action")) {
            val at = body.indexOf(other)
            assertTrue(at < 0 || at > setting, "the receiver touches `$other` before it reads the setting")
        }
        // With the setting off it returns before the rest: no result code is set either.
        val guard = body.indexOf("if (!enabled) return")
        assertTrue(guard > setting, "the receiver does not return right after reading the setting")
        assertFalse("setResult" in source || "resultCode" in source || "abortBroadcast" in source,
            "the receiver must give the sender no answer")
    }

    @Test
    fun theReceiverNamesNoServiceStartAndTheOneStartIsInTheControl() {
        val receiver = receiverFile.readText()
        for (word in listOf("startService", "startForegroundService", "startForeground", "ContextCompat")) {
            assertFalse(word in receiver, "AutomationReceiver.kt names $word; a start belongs to AutomationControl.startTunnel")
        }
        assertTrue("AutomationControl.startTunnel(" in receiver, "the receiver does not start through AutomationControl.startTunnel")
        val control = controlFile.readText()
        assertEquals(1, Regex("startForegroundService\\(").findAll(control).count(), "AutomationControl should start the service in one place")
        assertEquals(1, Regex("fun startTunnel\\(").findAll(control).count())
    }
}
