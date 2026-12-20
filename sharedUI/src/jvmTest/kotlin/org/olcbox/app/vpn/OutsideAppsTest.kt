package org.olcbox.app.vpn

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The list of "Apps outside the VPN": its paths, its bounds, and the file it is kept in. */
class OutsideAppsTest {
    private fun file(path: String) = OutsideAppPath.normalize(path, folder = false)
    private fun folder(path: String) = OutsideAppPath.normalize(path, folder = true)

    @Test fun aPathIsWrittenOneWay() {
        assertEquals("C:\\Program Files\\Foo\\foo.EXE", file("c:/Program Files//Foo/foo.EXE"))
        assertEquals("C:\\Program Files\\Foo\\foo.exe", file("\"C:\\Program Files\\Foo\\foo.exe\""))
        assertEquals("C:\\a\\c\\x.exe", file("C:\\a\\b\\..\\c\\.\\x.exe"))
        assertEquals("\\\\srv\\share\\dir\\x.exe", file("//srv/share/dir/x.exe"))
        assertEquals("D:\\Игры\\Foo\\", folder("d:/Игры/Foo"))
        assertEquals("D:\\Игры\\Foo\\", folder("D:\\Игры\\Foo\\\\"))
    }

    @Test fun whatCannotBeAnEntryIsRefused() {
        assertNull(file("foo.exe"), "not absolute")
        assertNull(file("\\Users\\me\\foo.exe"), "no drive")
        assertNull(file("C:foo.exe"), "no separator after the drive")
        assertNull(file("C:\\Games\\readme.txt"), "a file is an .exe")
        assertNull(file("C:\\Games\\"), "a file has a name")
        assertNull(folder("C:\\"), "a whole drive is every program on it")
        assertNull(folder("\\\\srv\\share"), "so is a whole share")
        assertNull(file("\\\\?\\C:\\foo.exe"), "a device path")
        assertNull(file("C:\\..\\foo.exe"), "above the root")
        assertNull(file("C:\\a\\fo?o.exe"), "a character no path holds")
        assertNull(file("C:\\a\\fo\u0001o.exe"), "a control character")
        assertNull(file("C:\\" + "a".repeat(OutsideAppPath.MAX_PATH) + "\\x.exe"), "longer than the bound")
        assertNull(file(""))
        assertNull(file("   "))
    }

    @Test fun aPathAtTheBoundIsKept() {
        val name = "\\x.exe"
        val longest = "C:" + "\\" + "a".repeat(OutsideAppPath.MAX_PATH - 2 - 1 - name.length) + name
        assertEquals(OutsideAppPath.MAX_PATH, longest.length)
        assertEquals(longest, file(longest))
        assertNull(file(longest.replace("\\x.exe", "\\xx.exe")))
    }

    @Test fun twoEntriesThatDifferOnlyInCaseOrSeparatorsAreOne() {
        val first = OutsideApps.add(emptyList(), "C:\\Games\\Foo.exe", folder = false)
        val list = assertIs<OutsideApps.Added.Done>(first).list
        assertEquals(OutsideApps.Added.Already, OutsideApps.add(list, "c:/games/foo.EXE", folder = false))
        // A folder and a file of the same name are not one.
        assertIs<OutsideApps.Added.Done>(OutsideApps.add(list, "C:\\Games\\Foo.exe\\", folder = true))
        assertEquals(OutsideApps.Added.BadPath, OutsideApps.add(list, "Foo.exe", folder = false))
    }

    @Test fun theListHoldsAtMostTwoHundredEntries() {
        var list = emptyList<OutsideApp>()
        repeat(OutsideAppPath.MAX_ENTRIES) { n ->
            list = assertIs<OutsideApps.Added.Done>(OutsideApps.add(list, "C:\\Apps\\p$n.exe", folder = false)).list
        }
        assertEquals(OutsideAppPath.MAX_ENTRIES, list.size)
        assertEquals(OutsideApps.Added.Full, OutsideApps.add(list, "C:\\Apps\\one-more.exe", folder = false))
        // One that is there already is still "already", not "full".
        assertEquals(OutsideApps.Added.Already, OutsideApps.add(list, "C:\\Apps\\p7.exe", folder = false))
    }

    @Test fun theListGoesToTheEngineAsItsEnabledPathsWithAFoldersSeparator() {
        var list = emptyList<OutsideApp>()
        list = assertIs<OutsideApps.Added.Done>(OutsideApps.add(list, "C:\\Apps\\a.exe", folder = false)).list
        list = assertIs<OutsideApps.Added.Done>(OutsideApps.add(list, "C:\\Games\\Foo", folder = true)).list
        list = assertIs<OutsideApps.Added.Done>(OutsideApps.add(list, "C:\\Apps\\off.exe", folder = false)).list
        list = OutsideApps.setEnabled(list, "c:/apps/OFF.exe", enabled = false)
        assertEquals(listOf("C:\\Apps\\a.exe", "C:\\Games\\Foo\\"), OutsideApps.enabledPaths(list))
        assertEquals(OutsideApps.enabledPaths(list), OutsideApps.pathsFor(list, windowsTunnel = true))
        // Outside the Windows tunnel nothing is handed over, whatever is listed.
        assertEquals(emptyList(), OutsideApps.pathsFor(list, windowsTunnel = false))
        // All off, or none: nothing, and so nothing is written anywhere.
        assertEquals(emptyList(), OutsideApps.enabledPaths(OutsideApps.setEnabled(OutsideApps.setEnabled(list, "C:\\Apps\\a.exe", false), "C:\\Games\\Foo\\", false)))
        assertEquals(emptyList(), OutsideApps.enabledPaths(emptyList()))
    }

    @Test fun removingAnEntryTakesItInAnyCase() {
        var list = assertIs<OutsideApps.Added.Done>(OutsideApps.add(emptyList(), "C:\\Apps\\a.exe", folder = false)).list
        list = OutsideApps.remove(list, "c:/apps/A.EXE")
        assertEquals(emptyList(), list)
    }

    @Test fun theListComesBackAsItWasKept() {
        val list = listOf(
            OutsideApp("C:\\Program Files\\qBittorrent\\qbittorrent.exe", folder = false, enabled = true, label = "qBittorrent"),
            OutsideApp("D:\\Игры\\Foo\\", folder = true, enabled = false, label = "Игры"),
            OutsideApp("C:\\Tools\\plain.exe")
        )
        assertEquals(list, OutsideApps.decode(OutsideApps.encode(list)))
    }

    @Test fun aTextThatIsNoListIsAnEmptyList() {
        for (text in listOf("", "   ", "not json", "{", "[1,2]", "{\"apps\": 5}", "{\"apps\": [1]}", "null", "\u0000\u0000")) {
            assertEquals(emptyList(), OutsideApps.decode(text), text)
        }
    }

    @Test fun anEntryThatIsNoLongerAPathIsLeftOutAndRepeatsAreOne() {
        val text = """
            {"apps": [
              {"path": "C:/Apps/A.exe"},
              {"path": "c:\\apps\\a.EXE", "enabled": false},
              {"path": "relative.exe"},
              {"path": "C:\\Apps\\notexe.txt"},
              {"path": "C:\\Apps\\b.exe", "label": "B", "unknown": 1}
            ]}
        """.trimIndent()
        assertEquals(
            listOf(OutsideApp("C:\\Apps\\A.exe"), OutsideApp("C:\\Apps\\b.exe", label = "B")),
            OutsideApps.decode(text)
        )
    }

    @Test fun aFileLongerThanTheBoundIsCutAtIt() {
        val entries = (0 until OutsideAppPath.MAX_ENTRIES + 50).joinToString(",") { "{\"path\":\"C:\\\\Apps\\\\p$it.exe\"}" }
        assertEquals(OutsideAppPath.MAX_ENTRIES, OutsideApps.decode("{\"apps\":[$entries]}").size)
    }

    @Test fun theStoreKeepsTheListInAFileAndSurvivesABadOne() {
        val dir = Files.createTempDirectory("outside-apps")
        val file = dir.resolve("outside_apps.json")
        val store = OutsideAppsStore(file)
        assertEquals(emptyList(), store.load(), "no file yet")

        val list = listOf(OutsideApp("C:\\Apps\\a.exe", label = "A"), OutsideApp("C:\\Games\\", folder = true, enabled = false))
        assertTrue(store.save(list))
        assertEquals(list, OutsideAppsStore(file).load())

        Files.writeString(file, "{ this is not what was written")
        assertEquals(emptyList(), store.load(), "a corrupt file reads as an empty list")
        Files.write(file, byteArrayOf(0x00, 0x7f, 0x1b, 0x5b))
        assertEquals(emptyList(), store.load())
        // And a list can be saved over it.
        assertTrue(store.save(list))
        assertEquals(list, store.load())
    }

    @Test fun aWriteThatCannotBeMadeSaysSoAndLeavesTheFileAlone() {
        val dir = Files.createTempDirectory("outside-apps")
        val blocker = dir.resolve("not-a-directory")
        Files.writeString(blocker, "x")
        assertFalse(OutsideAppsStore(blocker.resolve("outside_apps.json")).save(listOf(OutsideApp("C:\\a.exe"))))
        assertEquals("x", Files.readString(blocker))
    }

    @Test fun nothingIsHandedOverOffWindows() {
        // The test machines are not Windows: the list is not offered, reads empty, and hands over nothing.
        assertFalse(OutsideAppsPreference.offered())
        assertEquals(emptyList(), OutsideAppsPreference.load())
        assertFalse(OutsideAppsPreference.save(listOf(OutsideApp("C:\\a.exe"))))
        assertEquals(emptyList(), OutsideAppsPreference.pathsForSession(windowsTunnel = true))
    }

    @Test fun anEntryIsStoredByThePathTheSystemReports() {
        // A junction, a subst drive or a short name: the resolver says what the process's image path will be.
        val real = { given: String -> if (given == "S:\\Tools\\a.exe") "C:\\Program Files\\Tools\\a.exe" else null }
        val done = OutsideApps.add(emptyList(), "s:/Tools/a.exe", false, real = real)
        assertEquals("C:\\Program Files\\Tools\\a.exe", assertIs<OutsideApps.Added.Done>(done).list.single().path)
        // A path it cannot resolve, or resolves to nothing an entry can be, is kept as given.
        val kept = OutsideApps.add(emptyList(), "D:\\x\\b.exe", false, real = { null })
        assertEquals("D:\\x\\b.exe", assertIs<OutsideApps.Added.Done>(kept).list.single().path)
        val odd = OutsideApps.add(emptyList(), "D:\\x\\b.exe", false, real = { "\\\\?\\D:\\x\\b.exe" })
        assertEquals("D:\\x\\b.exe", assertIs<OutsideApps.Added.Done>(odd).list.single().path)
        // Two spellings of one program are one entry once resolved.
        val first = assertIs<OutsideApps.Added.Done>(OutsideApps.add(emptyList(), "S:\\Tools\\a.exe", false, real = real)).list
        assertIs<OutsideApps.Added.Already>(OutsideApps.add(first, "C:\\Program Files\\Tools\\a.exe", false, real = real))
    }

    @Test fun aListThatCannotBeWrittenIsReportedAndTheFilesListIsRead() {
        val onDisk = listOf(OutsideApp("C:\\a\\old.exe"))
        val changed = onDisk + OutsideApp("C:\\a\\new.exe")
        val failed = OutsideApps.commit(changed, save = { false }, load = { onDisk })
        assertEquals(OutsideApps.Commit.NotSaved(onDisk), failed)
        val saved = OutsideApps.commit(changed, save = { true }, load = { error("not read when it was saved") })
        assertEquals(OutsideApps.Commit.Saved(changed), saved)
    }

    @Test fun aFullListSaysSo() {
        val full = (1..OutsideAppPath.MAX_ENTRIES).map { OutsideApp("C:\\a\\p$it.exe") }
        assertIs<OutsideApps.Added.Full>(OutsideApps.add(full, "C:\\a\\one-more.exe", false))
    }
}
