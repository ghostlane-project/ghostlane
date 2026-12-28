package org.olcbox.app.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The iPhone's own files around the shared screens. No test runs on an iPhone,
 * and a missing language or a missing key shows nowhere until a person meets it.
 */
class AppleShellTest {
    private val app = File("../iosApp/iosApp")
    private val plist = app.resolve("Info.plist").readText()
    private val project = File("../iosApp/iosApp.xcodeproj/project.pbxproj").readText()
    private val languages = listOf("en", "ru", "fa", "zh-Hans")

    private fun value(key: String): String? =
        Regex("<key>$key</key>\\s*<string>([^<]*)</string>").find(plist)?.groupValues?.get(1)

    private fun strings(language: String, file: String): Map<String, String> =
        Regex("""(?m)^"(.+?)" = "(.*)";$""").findAll(app.resolve("$language.lproj/$file").readText())
            .associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun theSystemIsToldTheAppIsDark() {
        assertEquals("Dark", value("UIUserInterfaceStyle"))
        assertEquals("LaunchBackground", value("UIColorName"))
        assertTrue(app.resolve("Assets.xcassets/LaunchBackground.colorset/Contents.json").exists())
    }

    @Test fun thePersonReadsTheAppsName() {
        assertEquals("Ghostlane", value("CFBundleName"))
        val names = Regex("""INFOPLIST_KEY_CFBundleDisplayName = (.+);""").findAll(project).map { it.groupValues[1] }.toList()
        // The two extensions, Debug and Release each.
        assertEquals(List(4) { "Ghostlane" }, names)
    }

    @Test fun everyPermissionQuestionIsInEveryLanguage() {
        val asked = Regex("<key>(\\w+UsageDescription)</key>").findAll(plist).map { it.groupValues[1] }.toSet()
        for (language in languages) {
            assertEquals(asked, strings(language, "InfoPlist.strings").keys, language)
        }
    }

    @Test fun everyLanguageHasTheSameKeys() {
        for (file in listOf("Localizable.strings", "AppShortcuts.strings")) {
            for (language in languages) {
                assertEquals(strings("en", file).keys, strings(language, file).keys, "$language/$file")
            }
        }
    }

    // A file the project does not list is not in the app, however complete it is.
    @Test fun theProjectBuildsEveryLanguageIn() {
        val regions = project.substringAfter("knownRegions = (").substringBefore(");")
            .split(',').map { it.trim().trim('"') }
        for (language in languages) {
            assertTrue(language in regions, "$language is not a known region")
            for (file in listOf("InfoPlist.strings", "Localizable.strings", "AppShortcuts.strings")) {
                assertTrue("$language.lproj/$file" in project, "$language.lproj/$file is not in the project")
            }
        }
    }

    // The bridge sends codes; a sentence written in Swift would be English for everyone.
    @Test fun theBridgeWritesNoWordsOfItsOwn() {
        val swift = app.resolve("SwiftPlatformBridge.swift").readText()
        val written = Regex("""(message: |\.text = |setTitle\(|title: )"""").findAll(swift).map { it.value }.toList()
        assertEquals(emptyList(), written)
    }
}
