package org.olcbox.app.vpn

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the Android build says about backup, the declared activities and the
 * clipboard, read from the source: none of it can run in a test. Files are read
 * relative to `sharedUI/`, where the tests run.
 */
class AndroidBackupSourceTest {
    private val manifestFile = File("../androidApp/src/main/AndroidManifest.xml")
    private val rulesFile = File("../androidApp/src/main/res/xml/data_extraction_rules.xml")
    private val oldRulesFile = File("../androidApp/src/main/res/xml/backup_rules.xml")

    private fun manifest(): String =
        manifestFile.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")

    @Test
    fun backupIsOnButKeepsTheStoredDataOutOfTheCloud() {
        val text = manifest()
        assertFalse("android:allowBackup=\"false\"" in text, "device-to-device transfer must keep working")
        assertTrue("android:dataExtractionRules=\"@xml/data_extraction_rules\"" in text)
        assertTrue("android:fullBackupContent=\"@xml/backup_rules\"" in text)
        val cloud = Regex("<cloud-backup>.*?</cloud-backup>", RegexOption.DOT_MATCHES_ALL)
            .find(rulesFile.readText())!!.value
        for (domain in listOf("file", "database", "sharedpref")) {
            assertTrue("<exclude domain=\"$domain\"" in cloud, "cloud backup must exclude $domain")
        }
        val transfer = Regex("<device-transfer>.*?</device-transfer>", RegexOption.DOT_MATCHES_ALL)
            .find(rulesFile.readText())!!.value
        assertFalse("<exclude" in transfer, "a phone-to-phone transfer keeps the data")
        val old = oldRulesFile.readText()
        for (domain in listOf("file", "database", "sharedpref")) {
            assertTrue("<exclude domain=\"$domain\"" in old, "the old backup must exclude $domain")
        }
    }

    @Test
    fun everyActivityTheManifestDeclaresHasAClassBehindIt() {
        val roots = listOf(File("../androidApp/src"), File("src"))
        val sources = roots.flatMap { root ->
            root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()
        }
        val names = Regex("<activity\\b[^>]*android:name=\"([^\"]+)\"").findAll(manifest()).map { it.groupValues[1] }
        for (name in names) {
            val simple = name.substringAfterLast('.')
            val found = sources.any { file ->
                Regex("\\bclass\\s+$simple\\b").containsMatchIn(file.readText())
            }
            assertTrue(found, "the manifest declares $name but no class $simple exists")
        }
    }

    @Test
    fun copiedLinksAndKeysAreMarkedSensitive() {
        val helper = File("src/androidMain/kotlin/org/olcbox/app/data/importer/SensitiveClip.kt").readText()
        assertTrue("EXTRA_IS_SENSITIVE" in helper)
        for (path in listOf(
            "src/androidMain/kotlin/org/olcbox/app/data/importer/AndroidConfigImporter.kt",
            "src/androidMain/kotlin/org/olcbox/app/ui/activities/AndroidConfigShareSheet.kt"
        )) {
            val text = File(path).readText()
            assertTrue("sensitiveClip(" in text, "$path copies without marking the clip")
            assertFalse("ClipData.newPlainText" in text, "$path builds a plain clip")
        }
    }
}
