package org.olcbox.app.desktop

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopLinkRegistrationTest {

    private val program = "C:\\Users\\Ann\\AppData\\Local\\Ghostlane\\Ghostlane.exe"

    private fun registryOf(values: List<RegistryText>): MutableMap<Pair<String, String>, String> =
        values.associateTo(mutableMapOf()) { (it.subKey to it.name) to it.data }

    @Test fun windowsGetsBothSchemesWithTheProtocolMarkAndTheQuotedCommand() {
        val plan = WindowsLinkRegistration.plan(program)
        assertEquals(6, plan.size)
        for (scheme in listOf("ghostlane", "proofkit")) {
            val key = "Software\\Classes\\$scheme"
            assertTrue(RegistryText(key, "", "URL:Ghostlane") in plan, scheme)
            assertTrue(RegistryText(key, "URL Protocol", "") in plan, scheme)
            assertTrue(
                RegistryText("$key\\shell\\open\\command", "", "\"$program\" \"%1\"") in plan,
                scheme
            )
        }
    }

    @Test fun aPathWithSpacesStaysInsideItsQuotes() {
        val spaced = "C:\\Program Files\\Ghostlane\\Ghostlane.exe"
        val command = WindowsLinkRegistration.plan(spaced).first { it.subKey.endsWith("command") }
        assertEquals("\"C:\\Program Files\\Ghostlane\\Ghostlane.exe\" \"%1\"", command.data)
    }

    @Test fun nothingIsWrittenWhenTheRegistryAlreadySaysIt() {
        val plan = WindowsLinkRegistration.plan(program)
        val registry = registryOf(plan)
        assertTrue(WindowsLinkRegistration.missing(plan) { registry[it.subKey to it.name] }.isEmpty())
    }

    @Test fun anEmptyRegistryNeedsEveryValue() {
        val plan = WindowsLinkRegistration.plan(program)
        assertEquals(plan, WindowsLinkRegistration.missing(plan) { null })
    }

    @Test fun aMovedProgramRewritesTheCommandsAndNothingElse() {
        val registry = registryOf(WindowsLinkRegistration.plan("D:\\old\\Ghostlane.exe"))
        val wanted = WindowsLinkRegistration.plan(program)
        val rewrite = WindowsLinkRegistration.missing(wanted) { registry[it.subKey to it.name] }
        assertEquals(2, rewrite.size)
        assertTrue(rewrite.all { it.subKey.endsWith("\\shell\\open\\command") })
    }

    @Test fun onlyThePackagedLauncherIsRegistered() {
        assertEquals(program, WindowsLinkRegistration.programOf(program))
        assertNull(WindowsLinkRegistration.programOf(null))
        assertNull(WindowsLinkRegistration.programOf(""))
        assertNull(WindowsLinkRegistration.programOf("C:\\Java\\bin\\java.exe"))
        assertNull(WindowsLinkRegistration.programOf("C:\\Java\\bin\\JAVAW.EXE"))
        assertNull(WindowsLinkRegistration.programOf("C:\\x\\Ghostlane"))
        assertNull(WindowsLinkRegistration.programOf("C:\\x\\a\"b.exe"))
    }

    @Test fun theWindowsPartWritesThroughTheBindingOnlyWhatDiffers() {
        val registry = registryOf(WindowsLinkRegistration.plan("D:\\old\\Ghostlane.exe"))
        val written = mutableListOf<RegistryText>()
        val count = WindowsLinkRegistration.register(
            command = program,
            read = { registry[it.subKey to it.name] },
            write = { written += it; true }
        )
        assertEquals(2, count)
        assertEquals(2, written.size)
        val again = WindowsLinkRegistration.register(
            command = program,
            read = { value -> written.firstOrNull { it.subKey == value.subKey && it.name == value.name }?.data ?: registry[value.subKey to value.name] },
            write = { false }
        )
        assertEquals(0, again)
    }

    @Test fun aJavaStartWritesNothing() {
        var touched = false
        val count = WindowsLinkRegistration.register(
            command = "C:\\Java\\bin\\javaw.exe",
            read = { touched = true; null },
            write = { touched = true; true }
        )
        assertEquals(0, count)
        assertFalse(touched)
    }

    // Linux

    private val appImage = "/home/ann/Apps/Ghostlane-1.0-amd64.AppImage"

    @Test fun theDesktopFileNamesTheAppImageAndBothSchemes() {
        val text = LinuxLinkRegistration.desktopEntry(appImage)
        val lines = text.lines()
        assertEquals("[Desktop Entry]", lines.first())
        assertTrue("Exec=$appImage %u" in lines)
        assertTrue("MimeType=x-scheme-handler/ghostlane;x-scheme-handler/proofkit;" in lines)
        assertTrue("Type=Application" in lines)
        assertTrue(text.endsWith("\n"))
    }

    @Test fun aPlainPathIsNotQuoted() {
        assertEquals(appImage, LinuxLinkRegistration.execArgument(appImage))
    }

    @Test fun aPathWithASpaceIsQuoted() {
        assertEquals("\"/home/ann/My Apps/G.AppImage\"", LinuxLinkRegistration.execArgument("/home/ann/My Apps/G.AppImage"))
    }

    @Test fun theCharactersTheSpecificationNamesAreEscapedInsideTheQuotes() {
        assertEquals("\"/a b/\\\"q\\\"\"", LinuxLinkRegistration.execArgument("/a b/\"q\""))
        assertEquals("\"/a/\\`x\\`\"", LinuxLinkRegistration.execArgument("/a/`x`"))
        assertEquals("\"/a/\\\$HOME\"", LinuxLinkRegistration.execArgument("/a/\$HOME"))
        assertEquals("\"/a/b\\\\c\"", LinuxLinkRegistration.execArgument("/a/b\\c"))
        assertEquals("/a/100%%", LinuxLinkRegistration.execArgument("/a/100%"))
    }

    @Test fun aBackslashIsDoubledOnceMoreByTheFileFormat() {
        val exec = LinuxLinkRegistration.desktopEntry("/a/b\\c").lines().first { it.startsWith("Exec=") }
        assertEquals("Exec=\"/a/b\\\\\\\\c\" %u", exec)
    }

    @Test fun aPathWithANewlineIsRefused() {
        withTempDir { home ->
            assertFalse(LinuxLinkRegistration.register("/a/b\nExec=evil", home, { true }, { }))
            assertTrue(Files.list(home).use { it.count() } == 0L)
        }
    }

    @Test fun theDataHomeFollowsTheEnvironmentThenTheHome() {
        assertEquals(Path.of("/x/data"), LinuxLinkRegistration.dataHome({ if (it == "XDG_DATA_HOME") "/x/data" else null }, "/home/ann"))
        assertEquals(Path.of("/home/ann/.local/share"), LinuxLinkRegistration.dataHome({ null }, "/home/ann"))
        assertEquals(Path.of("/home/ann/.local/share"), LinuxLinkRegistration.dataHome({ "relative/dir" }, "/home/ann"))
        assertEquals(Path.of("/home/ann/.local/share"), LinuxLinkRegistration.dataHome({ " " }, "/home/ann"))
    }

    @Test fun theFileIsWrittenOnceAndTheSystemIsToldOnlyThen() {
        withTempDir { home ->
            val ran = mutableListOf<List<String>>()
            assertTrue(LinuxLinkRegistration.register(appImage, home, { true }, { ran += it }))
            val file = home.resolve("applications").resolve(LinuxLinkRegistration.DESKTOP_FILE)
            assertEquals(LinuxLinkRegistration.desktopEntry(appImage), Files.readString(file))
            assertEquals(
                listOf(
                    listOf("xdg-mime", "default", LinuxLinkRegistration.DESKTOP_FILE, "x-scheme-handler/ghostlane"),
                    listOf("xdg-mime", "default", LinuxLinkRegistration.DESKTOP_FILE, "x-scheme-handler/proofkit"),
                    listOf("update-desktop-database", home.resolve("applications").toString())
                ),
                ran
            )
            ran.clear()
            assertFalse(LinuxLinkRegistration.register(appImage, home, { true }, { ran += it }))
            assertTrue(ran.isEmpty())
        }
    }

    @Test fun aMovedAppImageRewritesTheFile() {
        withTempDir { home ->
            LinuxLinkRegistration.register(appImage, home, { true }, { })
            val moved = "/opt/Ghostlane.AppImage"
            assertTrue(LinuxLinkRegistration.register(moved, home, { true }, { }))
            val file = home.resolve("applications").resolve(LinuxLinkRegistration.DESKTOP_FILE)
            assertTrue("Exec=$moved %u" in Files.readAllLines(file))
        }
    }

    @Test fun aMissingToolIsNotAnError() {
        withTempDir { home ->
            val ran = mutableListOf<List<String>>()
            assertTrue(LinuxLinkRegistration.register(appImage, home, { it == "xdg-mime" }, { ran += it }))
            assertEquals(2, ran.size)
            assertTrue(ran.all { it.first() == "xdg-mime" })
            assertTrue(LinuxLinkRegistration.register("/b/c.AppImage", home, { false }, { ran += it }))
            assertEquals(2, ran.size)
        }
    }

    @Test fun aToolThatFailsDoesNotStopTheRest() {
        withTempDir { home ->
            var calls = 0
            assertTrue(LinuxLinkRegistration.register(appImage, home, { true }, { calls++; error("boom") }))
            assertEquals(3, calls)
        }
    }

    @Test fun noAppImageMeansNoRegistration() {
        withTempDir { home ->
            assertFalse(LinuxLinkRegistration.register(null, home, { true }, { }))
            assertFalse(LinuxLinkRegistration.register("", home, { true }, { }))
            assertFalse(LinuxLinkRegistration.register("relative.AppImage", home, { true }, { }))
            assertEquals(0L, Files.list(home).use { it.count() })
        }
    }
}

internal fun withTempDir(block: (Path) -> Unit) {
    val dir = Files.createTempDirectory("ghostlane-link-test")
    try {
        block(dir)
    } finally {
        dir.toFile().deleteRecursively()
    }
}
