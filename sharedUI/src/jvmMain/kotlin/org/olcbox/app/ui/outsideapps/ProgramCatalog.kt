package org.olcbox.app.ui.outsideapps

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.vpn.OutsideApp
import org.olcbox.app.vpn.OutsideAppPath
import org.olcbox.app.vpn.desktop.windowsPowerShell
import java.util.Locale

/** A program the person can pick: where it is and what to call it. */
data class Program(val path: String, val name: String) {
    val key: String get() = OutsideAppPath.key(path)
}

/** How far a list the screen reads has got. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val items: T) : Load<T>
    data object Failed : Load<Nothing>
}

/** What the screen can offer to add: the programs running now and those installed. */
data class ProgramCatalog(
    val running: List<Program> = emptyList(),
    val installed: List<Program> = emptyList()
) {
    companion object {
        /**
         * The two lists as the screen shows them: a program that runs is not offered again under
         * "Installed", and takes the name its shortcut gives it when it has one (a running
         * process only has a file name).
         */
        fun of(running: List<Program>, installed: List<Program>): ProgramCatalog {
            val named = installed.associateBy { it.key }
            val runningKeys = running.map { it.key }.toSet()
            return ProgramCatalog(
                running = running.map { named[it.key]?.let { shortcut -> it.copy(name = shortcut.name) } ?: it }
                    .sortedBy { it.name.lowercase(Locale.ROOT) },
                installed = installed.filter { it.key !in runningKeys }
            )
        }
    }
}

/**
 * The picker's view of the lists, pure: what a search leaves of them, and which rows are the
 * ones already chosen. Every word of the search has to be in the program's name or in its path,
 * in any case; an empty search leaves everything.
 */
object ProgramPicker {
    fun filter(programs: List<Program>, query: String): List<Program> {
        val words = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return programs
        return programs.filter { program ->
            val haystack = program.name.lowercase(Locale.ROOT) + "\n" + OutsideAppPath.key(program.path)
            words.all { word -> haystack.contains(word.replace('/', '\\')) }
        }
    }

    /** The chosen entries a search leaves: every word in the name, the label or the path. */
    fun filterChosen(chosen: List<OutsideApp>, query: String): List<OutsideApp> {
        val words = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return chosen
        return chosen.filter { app ->
            val haystack = app.displayName.lowercase(Locale.ROOT) + "\n" + app.key
            words.all { word -> haystack.contains(word.replace('/', '\\')) }
        }
    }

    /** Whether [program] is in [chosen], as a file entry. */
    fun isChosen(chosen: List<OutsideApp>, program: Program): Boolean =
        chosen.any { !it.folder && it.key == program.key }
}

/**
 * Where the programs come from. The running ones are read from the process table, the installed
 * ones from the Start Menu's shortcuts, in one PowerShell call. Each answers a list or throws;
 * the screen shows what it has of the other.
 */
object ProgramSources {
    /** One row per distinct path, without the app's own files and what Windows itself runs. */
    fun runningPrograms(commands: List<String>, excluded: List<String>): List<Program> =
        programsOf(commands.map { it to "" }, excluded)

    /**
     * [candidates] (a path and the name a shortcut gave it, or none) as the rows of the list:
     * only `.exe` files at absolute paths, none under an [excluded] folder, none an uninstaller,
     * each path once.
     */
    fun programsOf(candidates: List<Pair<String, String>>, excluded: List<String>): List<Program> {
        val keepOut = excluded.mapNotNull { OutsideAppPath.normalize(it, folder = true) }
        val seen = HashSet<String>()
        val out = ArrayList<Program>()
        for ((raw, given) in candidates) {
            val path = OutsideAppPath.normalize(raw, folder = false) ?: continue
            if (keepOut.any { OutsideAppPath.isUnder(path, it) }) continue
            if (isUninstaller(path, given)) continue
            if (!seen.add(OutsideAppPath.key(path))) continue
            out += Program(path, given.trim().ifEmpty { OutsideAppPath.nameOf(path) })
        }
        return out.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    private val UNINSTALL = Regex("(^|[\\\\ ._-])(unins\\d*|uninstall(er)?)(\\.exe)?$", RegexOption.IGNORE_CASE)

    private fun isUninstaller(path: String, name: String): Boolean {
        val file = path.substringAfterLast('\\')
        return UNINSTALL.containsMatchIn(file) || name.startsWith("Uninstall", ignoreCase = true) ||
            name.startsWith("Удалить", ignoreCase = true) || name.startsWith("卸载")
    }

    /**
     * The folders a person is never offered programs from: the system's own, the app's own files
     * and its data. [appCommand] is the path of this program's launcher.
     */
    fun excludedFolders(
        systemRoot: String? = System.getenv("SystemRoot"),
        appCommand: String? = ProcessHandle.current().info().command().orElse(null),
        appData: String? = runCatching { DesktopPaths.appDataDir().toString() }.getOrNull()
    ): List<String> = buildList {
        systemRoot?.let { add(it) }
        appData?.let { add(it) }
        appCommand?.let { command ->
            val parent = OutsideAppPath.normalize(command, folder = false)?.substringBeforeLast('\\')
            // The launcher's folder holds the app, its runtime and the programs it runs; a dev run
            // from a Java install would hide that install's own tools, which is no loss.
            if (parent != null && parent.length > 3) add(parent)
        }
    }

    /** The programs that run now. Throws only when the process table cannot be read at all. */
    suspend fun running(): List<Program> = withContext(Dispatchers.IO) {
        val commands = ProcessHandle.allProcesses()
            .map { it.info().command().orElse(null) }
            .collect(java.util.stream.Collectors.toList())
            .filterNotNull()
        runningPrograms(commands, excludedFolders())
    }

    /** The Start Menu's shortcut targets, all users' and this user's, read in one PowerShell call. */
    suspend fun installed(): List<Program> {
        val text = windowsPowerShell(INSTALLED_SCRIPT, timeoutSeconds = 45)
        return parseInstalled(text, excludedFolders())
    }

    /** What [INSTALLED_SCRIPT] prints, as rows. A text that is no list is an error, not an empty list. */
    fun parseInstalled(text: String, excluded: List<String>): List<Program> {
        val root = Json.parseToJsonElement(text.trim().ifEmpty { "[]" })
        val rows = when (root) {
            is JsonArray -> root
            is JsonObject -> JsonArray(listOf(root))
            else -> error("not a list")
        }
        val pairs = rows.mapNotNull { row ->
            val obj = row as? JsonObject ?: return@mapNotNull null
            val target = (obj["p"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            target to ((obj["n"] as? JsonPrimitive)?.contentOrNull.orEmpty())
        }
        return programsOf(pairs, excluded)
    }

    /**
     * One pass over both Start Menu folders. A shortcut that cannot be read is skipped; only
     * `.exe` targets are kept, named as their shortcut is.
     */
    internal val INSTALLED_SCRIPT = """
${'$'}ErrorActionPreference = 'SilentlyContinue'
${'$'}shell = New-Object -ComObject WScript.Shell
${'$'}rows = foreach (${'$'}folder in @([Environment]::GetFolderPath('CommonPrograms'), [Environment]::GetFolderPath('Programs'))) {
  if (${'$'}folder) {
    Get-ChildItem -LiteralPath ${'$'}folder -Recurse -Filter *.lnk -File | ForEach-Object {
      ${'$'}target = ${'$'}shell.CreateShortcut(${'$'}_.FullName).TargetPath
      if (${'$'}target -and ${'$'}target -like '*.exe') { [pscustomobject]@{ n = ${'$'}_.BaseName; p = ${'$'}target } }
    }
  }
}
ConvertTo-Json -Compress -InputObject @(${'$'}rows)
"""
}
