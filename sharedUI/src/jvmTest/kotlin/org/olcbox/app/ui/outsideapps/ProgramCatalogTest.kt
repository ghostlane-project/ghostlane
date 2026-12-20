package org.olcbox.app.ui.outsideapps

import org.olcbox.app.vpn.OutsideApp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the picker offers and how a search narrows it. */
class ProgramCatalogTest {
    private val windows = listOf("C:\\Windows")

    @Test fun runningProgramsAreOneRowPerPathWithoutWhatWindowsRuns() {
        val rows = ProgramSources.runningPrograms(
            listOf(
                "C:\\Program Files\\Chrome\\chrome.exe",
                "c:/program files/chrome/CHROME.exe",
                "C:\\Windows\\System32\\svchost.exe",
                "C:\\WINDOWS\\explorer.exe",
                "C:\\Tools\\qbittorrent.exe",
                "not absolute.exe",
                "C:\\Tools\\data.bin"
            ),
            windows
        )
        assertEquals(listOf("C:\\Program Files\\Chrome\\chrome.exe", "C:\\Tools\\qbittorrent.exe"), rows.map { it.path })
        assertEquals(listOf("Chrome", "Qbittorrent"), rows.map { it.name })
    }

    @Test fun theAppsOwnFolderIsLeftOut() {
        val excluded = ProgramSources.excludedFolders(
            systemRoot = "C:\\Windows",
            appCommand = "C:\\Program Files\\Ghostlane\\Ghostlane.exe",
            appData = "C:\\Users\\me\\AppData\\Roaming\\Olcbox"
        )
        val rows = ProgramSources.runningPrograms(
            listOf(
                "C:\\Program Files\\Ghostlane\\Ghostlane.exe",
                "C:\\Program Files\\Ghostlane\\runtime\\bin\\java.exe",
                "C:\\Users\\me\\AppData\\Roaming\\Olcbox\\native\\hev.exe",
                "C:\\Program Files\\Other\\other.exe"
            ),
            excluded
        )
        assertEquals(listOf("C:\\Program Files\\Other\\other.exe"), rows.map { it.path })
    }

    @Test fun anUninstallerIsNotOffered() {
        val rows = ProgramSources.programsOf(
            listOf(
                "C:\\Apps\\Foo\\foo.exe" to "Foo",
                "C:\\Apps\\Foo\\unins000.exe" to "Uninstall Foo",
                "C:\\Apps\\Bar\\uninstall.exe" to "",
                "C:\\Apps\\Bar\\bar.exe" to "Удалить Bar"
            ),
            windows
        )
        assertEquals(listOf("Foo"), rows.map { it.name })
    }

    @Test fun theStartMenuAnswerBecomesRows() {
        val text = """[{"n":"Telegram","p":"C:\\Users\\me\\AppData\\Roaming\\Telegram Desktop\\Telegram.exe"},
            {"n":"Notepad","p":"C:\\Windows\\System32\\notepad.exe"},
            {"n":"Doc","p":"C:\\Docs\\readme.html"},
            {"n":"Игра","p":"D:\\Игры\\Foo\\foo.exe"},
            null]"""
        val rows = ProgramSources.parseInstalled(text, windows)
        assertEquals(listOf("Telegram", "Игра"), rows.map { it.name })
    }

    @Test fun oneShortcutAndNoShortcutAreBothLists() {
        assertEquals(1, ProgramSources.parseInstalled("""{"n":"A","p":"C:\\A\\a.exe"}""", windows).size)
        assertEquals(emptyList(), ProgramSources.parseInstalled("", windows))
        assertEquals(emptyList(), ProgramSources.parseInstalled("[]", windows))
        assertEquals(emptyList(), ProgramSources.parseInstalled("[null]", windows))
    }

    @Test fun aTextThatIsNoListIsAFailureNotAnEmptyList() {
        assertFailsWith<Exception> { ProgramSources.parseInstalled("Access is denied", windows) }
        assertFailsWith<Exception> { ProgramSources.parseInstalled("\"text\"", windows) }
    }

    @Test fun theScriptAsksBothStartMenusInOneCall() {
        val script = ProgramSources.INSTALLED_SCRIPT
        assertTrue("CommonPrograms" in script && "'Programs'" in script)
        assertTrue("New-Object -ComObject WScript.Shell" in script)
        assertTrue("\$_.BaseName" in script, "PowerShell's own variables are in the script")
        assertEquals(1, Regex("ConvertTo-Json").findAll(script).count())
    }

    @Test fun aRunningProgramIsNotOfferedAgainAndTakesItsShortcutsName() {
        val catalog = ProgramCatalog.of(
            running = listOf(Program("C:\\Apps\\tg\\telegram.exe", "Telegram"), Program("C:\\Tools\\chrome.exe", "Chrome")),
            installed = listOf(
                Program("c:\\apps\\TG\\Telegram.exe", "Telegram Desktop"),
                Program("C:\\Apps\\zed.exe", "Zed")
            )
        )
        assertEquals(listOf("Chrome", "Telegram Desktop"), catalog.running.map { it.name })
        assertEquals(listOf("Zed"), catalog.installed.map { it.name })
    }

    private val programs = listOf(
        Program("C:\\Program Files\\qBittorrent\\qbittorrent.exe", "qBittorrent"),
        Program("C:\\Games\\Steam\\steam.exe", "Steam"),
        Program("D:\\Игры\\Танки\\tanks.exe", "Мир танков")
    )

    @Test fun everyWordOfTheSearchMustBeInTheNameOrThePath() {
        assertEquals(programs, ProgramPicker.filter(programs, ""))
        assertEquals(programs, ProgramPicker.filter(programs, "   "))
        assertEquals(listOf("qBittorrent"), ProgramPicker.filter(programs, "BIT").map { it.name })
        assertEquals(listOf("Steam"), ProgramPicker.filter(programs, "games steam").map { it.name })
        assertEquals(listOf("Steam"), ProgramPicker.filter(programs, "c:/games").map { it.name })
        assertEquals(listOf("Мир танков"), ProgramPicker.filter(programs, "ТАНК").map { it.name })
        assertEquals(emptyList(), ProgramPicker.filter(programs, "steam nonsense"))
    }

    @Test fun theSearchNarrowsTheChosenOnesToo() {
        val chosen = listOf(OutsideApp("C:\\Apps\\a.exe", label = "Alpha"), OutsideApp("C:\\Games\\", folder = true))
        assertEquals(chosen, ProgramPicker.filterChosen(chosen, ""))
        assertEquals(listOf("Alpha"), ProgramPicker.filterChosen(chosen, "alp").map { it.displayName })
        assertEquals(listOf("C:\\Games\\"), ProgramPicker.filterChosen(chosen, "games").map { it.path })
        assertEquals(emptyList(), ProgramPicker.filterChosen(chosen, "zzz"))
    }

    @Test fun aRowIsChosenWhenItsFileIsInTheListInAnyCase() {
        val chosen = listOf(OutsideApp("C:\\Games\\Steam\\STEAM.exe"), OutsideApp("D:\\Игры\\", folder = true))
        assertTrue(ProgramPicker.isChosen(chosen, programs[1]))
        assertFalse(ProgramPicker.isChosen(chosen, programs[0]))
        // A folder that holds a program is not that program's own entry.
        assertFalse(ProgramPicker.isChosen(chosen, programs[2]))
    }

    @Test fun aLongPathLosesItsMiddleAndKeepsItsEnds() {
        val path = "C:\\Program Files (x86)\\Some Company\\Some Product\\bin\\x64\\product.exe"
        val measure = { text: String -> text.length }
        assertEquals(path, fitMiddle(path, 200, measure))
        for (width in listOf(60, 40, 24, 12)) {
            val shown = fitMiddle(path, width, measure)
            assertTrue(shown.length <= width, "$width: $shown")
            assertTrue("\u2026" in shown, shown)
            assertTrue(shown.endsWith("product.exe") || width < 24, shown)
            assertTrue(shown.startsWith("C:\\") || width < 24, shown)
        }
        assertEquals(path, fitMiddle(path, 0, measure), "no room is no cut")
    }
}
