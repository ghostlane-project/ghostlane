package org.olcbox.app.desktop

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import javax.imageio.ImageIO

/**
 * What puts an AppImage in the desktop's applications menu and lets it open
 * `ghostlane://` and `proofkit://` links. The AppImage carries a desktop entry,
 * but nothing installs it into the user's applications folder, so the system
 * never learns of it. The app does that itself at start, from the AppImage it
 * runs in (the `APPIMAGE` environment variable names the file). It cannot clean
 * up after it has been deleted, so the entry names the file in `TryExec`, and
 * the menu hides it by itself then.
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

    /** The name the icon is installed under in the user's icon theme. */
    const val ICON_NAME = "ghostlane"
    private val ICON_SIZES = listOf(48, 128, 256)

    /** Where an earlier version left its one picture. */
    private const val OLD_ICON_FILE = "org.olcbox.app.desktopApp.png"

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
     * format itself, on top of the quoting of the Exec argument.
     */
    fun desktopEntry(appImage: String): String {
        val exec = execArgument(appImage).replace("\\", "\\\\")
        return listOf(
            "[Desktop Entry]",
            "Type=Application",
            "Name=Ghostlane",
            "GenericName=VPN",
            "Comment=Private connection through your own servers",
            "Comment[ru]=Защищённое подключение через ваши серверы",
            "Comment[fa]=اتصال خصوصی از راه سرورهای خودتان",
            "Comment[zh_CN]=通过您的服务器建立私密连接",
            "Keywords=VPN;proxy;",
            "Exec=$exec %u",
            "TryExec=${appImage.replace("\\", "\\\\")}",
            "Icon=$ICON_NAME",
            "StartupWMClass=$WINDOW_CLASS",
            "Categories=Network;",
            "MimeType=${SCHEME_TYPES.joinToString(";")};",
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
     * An AppImage that has moved makes a different entry, so it is written again.
     *
     * [icon] is the app's picture, installed under [ICON_NAME] in the sizes a
     * menu and a dock ask for: the AppImage's own is out of their reach.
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
        if (icon != null) installIcons(icon, dataHome)
        val text = desktopEntry(appImage)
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

    /** The picture at each size, under the theme every desktop looks in. The links do not wait on it. */
    private fun installIcons(icon: ByteArray, dataHome: Path) {
        runCatching {
            val art = ImageIO.read(ByteArrayInputStream(icon)) ?: return
            for (size in ICON_SIZES) {
                val file = dataHome.resolve("icons").resolve("hicolor").resolve("${size}x$size")
                    .resolve("apps").resolve("$ICON_NAME.png")
                val picture = ByteArrayOutputStream().also { ImageIO.write(scaled(art, size), "png", it) }.toByteArray()
                val current = runCatching { Files.readAllBytes(file) }.getOrNull()
                if (current == null || !current.contentEquals(picture)) replace(file, picture)
            }
            Files.deleteIfExists(dataHome.resolve("icons").resolve(OLD_ICON_FILE))
        }
    }

    /** [art] as a [size] square, halved step by step: one long step would drop most of its pixels. */
    private fun scaled(art: BufferedImage, size: Int): BufferedImage {
        var picture = art
        do {
            val side = maxOf(size, picture.width / 2)
            val next = BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB)
            val graphics = next.createGraphics()
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            graphics.drawImage(picture, 0, 0, side, side, null)
            graphics.dispose()
            picture = next
        } while (picture.width > size)
        return picture
    }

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
