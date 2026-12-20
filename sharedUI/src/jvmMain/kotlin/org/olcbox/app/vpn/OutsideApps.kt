package org.olcbox.app.vpn

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale

/**
 * One entry of "Apps outside the VPN" (Windows): a program, or a folder of
 * programs, whose traffic leaves by the machine's own connection.
 *
 * [path] is absolute and as [OutsideAppPath.normalize] writes it: a folder's
 * ends with a backslash, a program's with `.exe`. [enabled] turns an entry off
 * without forgetting it. [label] is the name the person saw when choosing it,
 * so the list reads the same when the file is gone.
 */
@Serializable
data class OutsideApp(
    val path: String,
    val folder: Boolean = false,
    val enabled: Boolean = true,
    val label: String = ""
) {
    /** The name to show: the label, else the file or folder's own name. */
    val displayName: String get() = label.ifBlank { OutsideAppPath.nameOf(path) }

    /** What two entries are compared by: the path with its case and separators made one. */
    val key: String get() = OutsideAppPath.key(path)
}

/**
 * Paths of the list, written one way. Pure text work, so the same on every
 * system and tested everywhere: the paths are Windows paths whatever machine
 * reads them.
 */
object OutsideAppPath {
    /** The most entries the list holds. */
    const val MAX_ENTRIES = 200

    /** The longest path an entry may have, separators and all. */
    const val MAX_PATH = 1024

    private const val SEP = '\\'
    private val FORBIDDEN = "<>\"|?*".toSet()
    private val DRIVE = Regex("^[A-Za-z]:\\\\.*", RegexOption.DOT_MATCHES_ALL)

    /**
     * [raw] as an entry's path, or null when it cannot be one: not absolute, a
     * device path (`\\?\`), a character no Windows path holds, `..` above the
     * root, longer than [MAX_PATH]; a file that is not an `.exe`; a folder that
     * is a whole drive or share, which would be every program on it.
     *
     * Separators are made backslashes and repeated ones one, `.` and `..` are
     * resolved, the drive letter is upper case. A folder ends with a
     * backslash and a file does not.
     */
    fun normalize(raw: String, folder: Boolean): String? {
        var text = raw.trim()
        if (text.length >= 2 && text.first() == '"' && text.last() == '"') text = text.substring(1, text.length - 1).trim()
        if (text.isEmpty() || text.any { it.code < 0x20 || it in FORBIDDEN }) return null
        text = text.replace('/', SEP)
        val prefix: String
        val rest: String
        when {
            text.startsWith("\\\\") -> {
                if (text.startsWith("\\\\?\\") || text.startsWith("\\\\.\\")) return null
                val parts = text.substring(2).split(SEP).filter { it.isNotEmpty() }
                if (parts.size < 2) return null
                prefix = "\\\\${parts[0]}\\${parts[1]}"
                rest = parts.drop(2).joinToString(SEP.toString())
            }
            DRIVE.matches(text) -> {
                prefix = text.substring(0, 1).uppercase(Locale.ROOT) + ":"
                rest = text.substring(2)
            }
            else -> return null
        }
        if (':' in rest) return null
        val segments = ArrayList<String>()
        for (part in rest.split(SEP)) {
            when (part) {
                "", "." -> Unit
                ".." -> if (segments.isEmpty()) return null else segments.removeAt(segments.lastIndex)
                else -> segments += part.trimEnd(' ', '.').ifEmpty { return null }
            }
        }
        if (segments.isEmpty()) return null
        val joined = prefix + SEP + segments.joinToString(SEP.toString())
        val path = if (folder) joined + SEP else joined
        if (path.length > MAX_PATH) return null
        if (!folder && !segments.last().endsWith(".exe", ignoreCase = true)) return null
        return path
    }

    /** What entries are compared by: case and separators made one. */
    fun key(path: String): String = path.replace('/', SEP).lowercase(Locale.ROOT)

    /** The last name of [path]: a program's file name without `.exe`, a folder's own name. */
    fun nameOf(path: String): String {
        val last = path.trimEnd(SEP, '/').substringAfterLast(SEP).substringAfterLast('/')
        val bare = if (last.endsWith(".exe", ignoreCase = true)) last.dropLast(4) else last
        return if (bare.isNotEmpty() && bare.none { it.isUpperCase() }) bare.replaceFirstChar { it.titlecase(Locale.ROOT) } else bare
    }

    /** Whether [path] is inside the folder [folder] (which ends with a separator), by [key]. */
    fun isUnder(path: String, folder: String): Boolean = key(path).startsWith(key(folder))
}

/** The list's operations, pure: every one returns the list it makes. */
object OutsideApps {
    /** What adding an entry came to. */
    sealed interface Added {
        /** [list] now holds the entry. */
        data class Done(val list: List<OutsideApp>) : Added

        /** The list already held it, in any case or spelling. */
        data object Already : Added

        /** The path is not one an entry can have. */
        data object BadPath : Added

        /** The list holds [OutsideAppPath.MAX_ENTRIES] already. */
        data object Full : Added
    }

    /**
     * [real] gives the path the system reports for [path] (a junction, a `subst` or mapped drive
     * and an 8.3 name resolved), or null; the entry stores that spelling when it is one an entry
     * can have, since a program is matched by the path the system names for its process.
     */
    fun add(
        list: List<OutsideApp>,
        path: String,
        folder: Boolean,
        label: String = "",
        real: (String) -> String? = { null }
    ): Added {
        val given = OutsideAppPath.normalize(path, folder) ?: return Added.BadPath
        val normal = real(given)?.let { OutsideAppPath.normalize(it, folder) } ?: given
        if (list.any { it.key == OutsideAppPath.key(normal) }) return Added.Already
        if (list.size >= OutsideAppPath.MAX_ENTRIES) return Added.Full
        return Added.Done(list + OutsideApp(path = normal, folder = folder, enabled = true, label = label.trim().take(120)))
    }

    /** What keeping a changed list came to. */
    sealed interface Commit {
        /** The file holds [list]. */
        data class Saved(val list: List<OutsideApp>) : Commit

        /** The file could not be written; [onDisk] is the list it still holds. */
        data class NotSaved(val onDisk: List<OutsideApp>) : Commit
    }

    /** Writes [list] with [save]; when that fails, reads the list the file still holds with [load]. */
    fun commit(list: List<OutsideApp>, save: (List<OutsideApp>) -> Boolean, load: () -> List<OutsideApp>): Commit =
        if (save(list)) Commit.Saved(list) else Commit.NotSaved(load())

    fun remove(list: List<OutsideApp>, path: String): List<OutsideApp> {
        val key = OutsideAppPath.key(path)
        return list.filterNot { it.key == key }
    }

    fun setEnabled(list: List<OutsideApp>, path: String, enabled: Boolean): List<OutsideApp> {
        val key = OutsideAppPath.key(path)
        return list.map { if (it.key == key) it.copy(enabled = enabled) else it }
    }

    /**
     * The paths the engine is given: the enabled entries, a folder's with its
     * trailing separator, each once. Empty for an empty or all-disabled list,
     * and then nothing of the feature is written anywhere.
     */
    fun enabledPaths(list: List<OutsideApp>): List<String> =
        list.filter { it.enabled }.map { it.path }.distinctBy { OutsideAppPath.key(it) }

    /**
     * What a session on [windowsTunnel] is given of [list]: the enabled paths in the Windows
     * tunnel, nothing anywhere else (the system proxy and the other desktops have no way to tell
     * a program, and say so on the screen).
     */
    fun pathsFor(list: List<OutsideApp>, windowsTunnel: Boolean): List<String> =
        if (windowsTunnel) enabledPaths(list) else emptyList()

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    fun encode(list: List<OutsideApp>): String =
        json.encodeToString(Stored.serializer(), Stored(list))

    /**
     * The list a stored text holds. A text that is no list is an empty list. An entry whose
     * path is no longer one is left out, repeats are one, and the list is cut at its bound.
     */
    fun decode(text: String): List<OutsideApp> {
        val stored = runCatching { json.decodeFromString(Stored.serializer(), text) }.getOrNull() ?: return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<OutsideApp>()
        for (entry in stored.apps) {
            val path = OutsideAppPath.normalize(entry.path, entry.folder) ?: continue
            if (!seen.add(OutsideAppPath.key(path))) continue
            if (out.size >= OutsideAppPath.MAX_ENTRIES) break
            out += entry.copy(path = path, label = entry.label.take(120))
        }
        return out
    }

    @Serializable
    private data class Stored(val apps: List<OutsideApp> = emptyList())
}

/**
 * The list on disk, a file beside the other desktop preferences
 * ([DesktopConnectionModePreference]). A file that is missing, cut or not a
 * list reads as an empty list; a write that fails leaves the old file.
 */
class OutsideAppsStore(private val file: Path) {
    fun load(): List<OutsideApp> = runCatching {
        if (!Files.exists(file)) emptyList() else OutsideApps.decode(Files.readString(file))
    }.getOrDefault(emptyList())

    /** Whether the list was written. */
    fun save(list: List<OutsideApp>): Boolean = runCatching {
        Files.createDirectories(file.parent)
        val temporary = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.writeString(temporary, OutsideApps.encode(list))
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
        true
    }.getOrDefault(false)
}

/** The list the app keeps, and where it is offered. */
object OutsideAppsPreference {
    private val store by lazy { OutsideAppsStore(DesktopPaths.appDataDir().resolve("outside_apps.json")) }

    /** Windows only: the other desktops show nothing of it. */
    fun offered(): Boolean = DesktopPaths.os == DesktopOs.Windows

    fun load(): List<OutsideApp> = if (offered()) store.load() else emptyList()

    fun save(list: List<OutsideApp>): Boolean = offered() && store.save(list)

    /** The path the system reports for [path] on Windows, or null where it cannot be resolved (or on another system). */
    fun realPath(path: String): String? =
        if (!offered()) null else runCatching { Path.of(path).toRealPath().toString() }.getOrNull()

    /**
     * What the engine is given for a session that starts now: the enabled entries when the
     * session is the Windows tunnel, nothing else.
     */
    internal fun pathsForSession(windowsTunnel: Boolean): List<String> =
        if (offered()) OutsideApps.pathsFor(load(), windowsTunnel) else emptyList()
}

/** The log's line for a line that cannot leave programs outside: its program has no core to carry the rule. */
internal const val OUTSIDE_APPS_NOT_APPLIED = "Apps outside the VPN do not apply to this line"
