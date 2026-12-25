package org.olcbox.app.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * What lets a Linux desktop open `ghostlane://` and `proofkit://` links in an
 * AppImage. The AppImage carries a desktop entry, but nothing installs it into
 * the user's applications folder, so the system never learns of it. The app does
 * that itself at start, from the AppImage it runs in (the `APPIMAGE`
 * environment variable names the file).
 */
internal object LinuxLinkRegistration {

    /** The name the entry carries inside the AppImage (desktopApp/gradle/native-linux.gradle.kts). */
    const val DESKTOP_FILE = "org.olcbox.app.desktopApp.desktop"

    /**
     * The class X11 knows the app's windows by (WM_CLASS), and what the entries
     * call it (StartupWMClass): by the two together a dock takes the running
     * window for the app it has an entry of, and shows one icon and the app's
     * name. AWT takes the class from the name of the program's main class, so
     * this is also what main.kt compiles to.
     */
    const val WINDOW_CLASS = "Ghostlane"

    /** The art the packaged app carries (desktopApp/appIcons). */
    private const val ICON_RESOURCE = "/LinuxIcon.png"
    private const val ICON_FILE = "org.olcbox.app.desktopApp.png"

    /** The name the art has inside the AppImage; outside it, nothing answers to it. */
    private const val ICON_NAME = "olcbox"

    private val SCHEME_TYPES = listOf("x-scheme-handler/ghostlane", "x-scheme-handler/proofkit")

    /** Characters the Desktop Entry specification lists as needing a quoted argument. */
    private const val RESERVED = " \t\n\"'\\><~|&;\$*?#()`"

    /** The path as one Exec argument: quoted and escaped as the specification says. */
    fun execArgument(path: String): String {
        val percent = path.replace("%", "%%")
        if (percent.none { it in RESERVED }) return percent
        val escaped = buildString {
            for (c in percent) {
                if (c == '"' || c == '`' || c == '$' || c == '\\') append('\\')
                append(c)
            }
        }
        return "\"$escaped\""
    }

    /**
     * The entry's text. A backslash in a value is written doubled by the file
     * format itself, on top of the quoting of the Exec argument. [icon] is the
     * path of a picture, or the name of one.
     */
    fun desktopEntry(appImage: String, icon: String = ICON_NAME): String {
        val exec = execArgument(appImage).replace("\\", "\\\\")
        return listOf(
            "[Desktop Entry]",
            "Type=Application",
            "Name=Ghostlane",
            "Exec=$exec %u",
            "Icon=${icon.replace("\\", "\\\\")}",
            "StartupWMClass=$WINDOW_CLASS",
            "Categories=Network;Utility;",
            "MimeType=${SCHEME_TYPES.joinToString(";")};",
            "NoDisplay=true",
            "Terminal=false",
            ""
        ).joinToString("\n")
    }

    fun dataHome(env: (String) -> String?, home: String): Path {
        val given = env("XDG_DATA_HOME")?.trim().orEmpty()
        // The base directory specification says a relative value is invalid and to be ignored.
        if (given.startsWith("/")) return Path.of(given)
        return Path.of(home).resolve(".local").resolve("share")
    }

    /**
     * Writes the entry when it differs, then tells the system about it. Returns
     * true when it wrote the file. A missing tool or a failing one is not an error:
     * the file alone is enough for most desktops once they read the folder again.
     *
     * [icon] is the app's picture. It is written out too: a dock that joins the
     * window to the entry shows the entry's icon in place of the window's own,
     * and the AppImage's is out of its reach.
     */
    fun register(
        appImage: String?,
        dataHome: Path,
        toolExists: (String) -> Boolean,
        run: (List<String>) -> Unit,
        icon: ByteArray? = null
    ): Boolean {
        if (appImage.isNullOrBlank() || !appImage.startsWith("/") || '\n' in appImage || '\r' in appImage) return false
        val applications = dataHome.resolve("applications")
        val file = applications.resolve(DESKTOP_FILE)
        val text = desktopEntry(appImage, icon?.let { writeIcon(it, dataHome) } ?: ICON_NAME)
        val current = runCatching { Files.readString(file) }.getOrNull()
        if (current == text) return false
        replace(file, text.encodeToByteArray())
        for (type in SCHEME_TYPES) {
            if (toolExists("xdg-mime")) runCatching { run(listOf("xdg-mime", "default", DESKTOP_FILE, type)) }
        }
        if (toolExists("update-desktop-database")) {
            runCatching { run(listOf("update-desktop-database", applications.toString())) }
        }
        return true
    }

    /** The path of the picture once it is there, or null when it cannot be: the links do not wait on it. */
    private fun writeIcon(icon: ByteArray, dataHome: Path): String? = runCatching {
        val file = dataHome.resolve("icons").resolve(ICON_FILE)
        val current = runCatching { Files.readAllBytes(file) }.getOrNull()
        if (current == null || !current.contentEquals(icon)) replace(file, icon)
        file.toString().takeIf { '\n' !in it && '\r' !in it }
    }.getOrNull()

    /** Whole or not at all: a reader never finds half of a file. */
    private fun replace(file: Path, content: ByteArray) {
        Files.createDirectories(file.parent)
        val temporary = Files.createTempFile(file.parent, ".ghostlane-", ".tmp")
        try {
            Files.write(temporary, content)
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /** The real tools, with a deadline: a start must not wait on a stuck helper. */
    fun registerFromEnvironment(): Boolean {
        val appImage = System.getenv("APPIMAGE")
        val home = System.getProperty("user.home") ?: return false
        return register(
            appImage = appImage,
            dataHome = dataHome({ System.getenv(it) }, home),
            toolExists = { name -> (System.getenv("PATH") ?: "").split(':').any { it.isNotEmpty() && Files.isExecutable(Path.of(it, name)) } },
            run = { command ->
                val process = ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start()
                if (!process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
            },
            icon = runCatching { javaClass.getResourceAsStream(ICON_RESOURCE)?.use { it.readBytes() } }.getOrNull()
        )
    }
}
