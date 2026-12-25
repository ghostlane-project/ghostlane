package org.olcbox.app.desktop

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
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

    /**
     * What joins the running window to the entry, so that the dock shows one
     * icon with the app's name under it: the entry says the class the window
     * has, and the window has the class of the program's main class (AWT takes
     * it from there and offers no other way to name it).
     */
    @Test fun theDesktopEntriesNameTheClassTheWindowHas() {
        val name = LinuxLinkRegistration.WINDOW_CLASS
        assertTrue("StartupWMClass=$name" in LinuxLinkRegistration.desktopEntry(appImage).lines())
        val packaged = File("../desktopApp/gradle/native-linux.gradle.kts").readText().lines().map { it.trim() }
        assertTrue("StartupWMClass=$name" in packaged, "the entry inside the AppImage")
        val build = File("../desktopApp/build.gradle.kts").readText().lines().map { it.trim() }
        assertTrue("mainClass = \"$name\"" in build, "the main class")
        val main = File("../desktopApp/src/main/kotlin/main.kt").readText().lines()
        assertTrue("@file:JvmName(\"$name\")" in main, "the class main.kt compiles to")
        assertTrue(main.none { it.startsWith("package ") }, "a package would be part of the class")
    }

    /** A menu that hid the entry left the app findable only in the folder it was downloaded to. */
    @Test fun theEntryShowsInTheMenuAndHidesItselfWithItsFile() {
        val lines = LinuxLinkRegistration.desktopEntry(appImage).lines()
        assertTrue("Name=Ghostlane" in lines)
        assertTrue("Icon=ghostlane" in lines)
        assertTrue("TryExec=$appImage" in lines)
        assertTrue(lines.none { it.startsWith("NoDisplay") || it.startsWith("Hidden") })
        assertTrue("Categories=Network;" in lines)
    }

    @Test fun thePathInTryExecIsNotQuotedOnlyEscaped() {
        val lines = LinuxLinkRegistration.desktopEntry("/a b/c\\d").lines()
        assertTrue("TryExec=/a b/c\\\\d" in lines)
    }

    private fun picture(side: Int, rgb: Int): ByteArray {
        val image = BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until side) for (x in 0 until side) image.setRGB(x, y, rgb)
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun iconAt(home: Path, size: Int): Path =
        home.resolve("icons/hicolor/${size}x$size/apps/ghostlane.png")

    @Test fun theIconIsInstalledInTheSizesAMenuAndADockAskFor() {
        withTempDir { home ->
            Files.createDirectories(home.resolve("icons"))
            Files.write(home.resolve("icons/org.olcbox.app.desktopApp.png"), byteArrayOf(1))
            assertTrue(LinuxLinkRegistration.register(appImage, home, { true }, { }, picture(512, 0xFF07080D.toInt())))
            for (size in listOf(48, 128, 256)) {
                val image = ImageIO.read(iconAt(home, size).toFile())
                assertEquals(size, image.width)
                assertEquals(size, image.height)
                assertEquals(0xFF07080D.toInt(), image.getRGB(size / 2, size / 2))
            }
            // The one an earlier version left is taken away.
            assertFalse(Files.exists(home.resolve("icons/org.olcbox.app.desktopApp.png")))
            assertFalse(LinuxLinkRegistration.register(appImage, home, { true }, { }, picture(512, 0xFF07080D.toInt())))
        }
    }

    /** A new version may carry new art, and an entry that already says the right thing is not a reason to keep the old. */
    @Test fun aNewPictureReplacesTheOldOne() {
        withTempDir { home ->
            LinuxLinkRegistration.register(appImage, home, { true }, { }, picture(64, 0xFF000000.toInt()))
            LinuxLinkRegistration.register(appImage, home, { true }, { }, picture(64, 0xFFFFFFFF.toInt()))
            assertEquals(0xFFFFFFFF.toInt(), ImageIO.read(iconAt(home, 48).toFile()).getRGB(20, 20))
        }
    }

    /** The links are what the entry is for, and they do not wait on a picture. */
    @Test fun anIconThatCannotBeWrittenDoesNotStopTheEntry() {
        withTempDir { home ->
            Files.writeString(home.resolve("icons"), "a file where the folder should be")
            assertTrue(LinuxLinkRegistration.register(appImage, home, { true }, { }, picture(64, -1)))
            assertTrue(Files.exists(home.resolve("applications").resolve(LinuxLinkRegistration.DESKTOP_FILE)))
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
