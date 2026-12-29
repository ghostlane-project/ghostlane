package org.olcbox.app.vpn.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.Memory

/**
 * Where Windows' own folders and programs are, asked of the system and not of
 * the environment. The elevated app runs these programs, and a person's own
 * variables (SystemRoot, ProgramFiles, PATH) reach an elevated process.
 * Elsewhere, and where a question fails, the usual places are answered.
 */
internal object WindowsSystem {
    private val windows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows")

    private interface Kernel32 : StdCallLibrary {
        fun GetSystemWindowsDirectoryW(buffer: CharArray, size: Int): Int
    }

    private interface Shell32 : StdCallLibrary {
        fun SHGetKnownFolderPath(id: Pointer, flags: Int, token: Pointer?, path: PointerByReference): Int
    }

    private interface Ole32 : StdCallLibrary {
        fun CoTaskMemFree(memory: Pointer?)
    }

    /** `C:\Windows`, as the system names it. */
    val windowsDirectory: String by lazy {
        val asked = if (!windows) null else runCatching {
            val buffer = CharArray(512)
            val length = Native.load("kernel32", Kernel32::class.java).GetSystemWindowsDirectoryW(buffer, buffer.size)
            String(buffer, 0, length.coerceIn(0, buffer.size))
        }.getOrNull()
        asked?.trimEnd('\\')?.takeIf { it.isNotBlank() } ?: "C:\\Windows"
    }

    val system32: String get() = "$windowsDirectory\\System32"

    /** `C:\Program Files`, the known folder FOLDERID_ProgramFiles. */
    val programFiles: String by lazy {
        val asked = if (!windows) null else runCatching {
            val id = Memory(16).also { writeGuid(it, 0, "905e63b6-c1bf-494e-b29c-65b732d3d21a") }
            val path = PointerByReference()
            val result = Native.load("shell32", Shell32::class.java).SHGetKnownFolderPath(id, 0, null, path)
            try {
                if (result == 0) path.value?.getWideString(0) else null
            } finally {
                Native.load("ole32", Ole32::class.java).CoTaskMemFree(path.value)
            }
        }.getOrNull()
        asked?.takeIf { it.isNotBlank() } ?: "C:\\Program Files"
    }

    /**
     * The full path of a system program the app runs by [name]; any other name
     * is handed back as it came.
     */
    fun program(name: String, system: String = system32): String = when (name.lowercase()) {
        "powershell.exe", "powershell" -> "$system\\WindowsPowerShell\\v1.0\\powershell.exe"
        "reg", "reg.exe" -> "$system\\reg.exe"
        else -> name
    }

    /**
     * [command] ready to be started: on Windows its program by the full path,
     * and without the variables that would put a person's own code into it.
     */
    fun process(command: List<String>): ProcessBuilder {
        if (!windows) return ProcessBuilder(command)
        val builder = ProcessBuilder(listOf(program(command.first())) + command.drop(1))
        val environment = builder.environment()
        environment.keys.filter { key -> INJECTING.any { key.equals(it, ignoreCase = true) } }
            .forEach { environment.remove(it) }
        return builder
    }

    /** What makes .NET or a JVM load code of the variable's choosing into a process. */
    private val INJECTING = listOf(
        "COR_ENABLE_PROFILING", "COR_PROFILER", "COR_PROFILER_PATH", "PSModulePath",
    ) + JavaOptionVariables.NAMES
}

/** Writes the GUID [text] as Windows lays it out: a 32-bit and two 16-bit numbers, then eight bytes. */
internal fun writeGuid(memory: Pointer, offset: Long, text: String) {
    val hex = text.filter { it != '-' && it != '{' && it != '}' }
    require(hex.length == 32) { "not a GUID: $text" }
    memory.setInt(offset, hex.substring(0, 8).toLong(16).toInt())
    memory.setShort(offset + 4, hex.substring(8, 12).toInt(16).toShort())
    memory.setShort(offset + 6, hex.substring(12, 16).toInt(16).toShort())
    for (i in 0 until 8) {
        memory.setByte(offset + 8 + i, hex.substring(16 + 2 * i, 18 + 2 * i).toInt(16).toByte())
    }
}
