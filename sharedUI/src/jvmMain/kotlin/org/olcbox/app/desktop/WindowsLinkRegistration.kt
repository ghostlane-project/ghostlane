package org.olcbox.app.desktop

import com.sun.jna.Native
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import org.olcbox.app.net.ImportLink

/** One registry value as text: [name] empty is the key's default value. */
internal data class RegistryText(val subKey: String, val name: String, val data: String)

/**
 * The per-user registration that makes Windows open `ghostlane://` and
 * `proofkit://` links in this program: keys under HKEY_CURRENT_USER only, so no
 * elevation and nothing machine-wide. The app writes them itself at start, once,
 * and again when its program moved.
 *
 * [plan] and [missing] are pure; [register] is the thin part that touches the
 * registry through advapi32 (never reg.exe: a command value holds quotes, and
 * quoting those through a command line is where such code breaks).
 */
internal object WindowsLinkRegistration {

    private val SCHEMES = listOf(ImportLink.GHOSTLANE_SCHEME, ImportLink.SCHEME)

    fun plan(program: String): List<RegistryText> = SCHEMES.flatMap { scheme ->
        val key = "Software\\Classes\\$scheme"
        listOf(
            RegistryText(key, "", "URL:Ghostlane"),
            RegistryText(key, "URL Protocol", ""),
            RegistryText("$key\\shell\\open\\command", "", "\"$program\" \"%1\"")
        )
    }

    /** The values the registry does not already hold as the plan says. */
    fun missing(plan: List<RegistryText>, read: (RegistryText) -> String?): List<RegistryText> =
        plan.filter { read(it) != it.data }

    /**
     * The program to register, or null when this process is not a packaged
     * launcher: a development run is java.exe or javaw.exe, and registering that
     * would point every link at a bare JVM.
     */
    fun programOf(command: String?): String? {
        val path = command?.trim().orEmpty()
        if (path.isEmpty() || '"' in path) return null
        val name = path.substringAfterLast('\\').substringAfterLast('/').lowercase()
        if (!name.endsWith(".exe") || name == "java.exe" || name == "javaw.exe") return null
        return path
    }

    /** Writes what differs and returns how many values it wrote. */
    fun register(
        command: String? = ProcessHandle.current().info().command().orElse(null),
        read: (RegistryText) -> String? = WindowsRegistry::read,
        write: (RegistryText) -> Boolean = WindowsRegistry::write
    ): Int {
        val program = programOf(command) ?: return 0
        val wanted = missing(plan(program), read)
        return wanted.count { write(it) }
    }
}

/** The advapi32 calls of the registration, on HKEY_CURRENT_USER. */
internal object WindowsRegistry {

    private const val ERROR_SUCCESS = 0
    private const val RRF_RT_REG_SZ = 0x00000002
    private const val REG_SZ = 1
    private const val KEY_WRITE = 0x20006

    /** HKEY_CURRENT_USER is `(HKEY)(ULONG_PTR)(LONG)0x80000001`: sign-extended on 64-bit. */
    private val HKEY_CURRENT_USER = Pointer(0x80000001L.toInt().toLong())

    @Suppress("FunctionName")
    private interface Advapi32 : StdCallLibrary {
        fun RegGetValueW(
            key: Pointer,
            subKey: WString,
            value: WString?,
            flags: Int,
            type: IntByReference?,
            data: Pointer?,
            dataSize: IntByReference
        ): Int

        fun RegCreateKeyExW(
            key: Pointer,
            subKey: WString,
            reserved: Int,
            keyClass: WString?,
            options: Int,
            access: Int,
            security: Pointer?,
            result: PointerByReference,
            disposition: IntByReference?
        ): Int

        fun RegSetValueExW(
            key: Pointer,
            valueName: WString?,
            reserved: Int,
            type: Int,
            data: ByteArray,
            dataSize: Int
        ): Int

        fun RegCloseKey(key: Pointer): Int
    }

    private val advapi32: Advapi32? by lazy {
        runCatching { Native.load("advapi32", Advapi32::class.java) }.getOrNull()
    }

    /** The string value, or null when it is missing, another type, or unreadable. */
    fun read(value: RegistryText): String? {
        val api = advapi32 ?: return null
        return runCatching {
            val name = if (value.name.isEmpty()) null else WString(value.name)
            val size = IntByReference(0)
            val first = api.RegGetValueW(HKEY_CURRENT_USER, WString(value.subKey), name, RRF_RT_REG_SZ, null, null, size)
            if (first != ERROR_SUCCESS) return@runCatching null
            val buffer = Memory(maxOf(size.value, 2).toLong() + 2)
            buffer.clear()
            val second = api.RegGetValueW(HKEY_CURRENT_USER, WString(value.subKey), name, RRF_RT_REG_SZ, null, buffer, size)
            if (second != ERROR_SUCCESS) null else buffer.getWideString(0)
        }.getOrNull()
    }

    /** Creates the key if needed and sets the value; false when Windows refused. */
    fun write(value: RegistryText): Boolean {
        val api = advapi32 ?: return false
        return runCatching {
            val opened = PointerByReference()
            if (api.RegCreateKeyExW(HKEY_CURRENT_USER, WString(value.subKey), 0, null, 0, KEY_WRITE, null, opened, null) != ERROR_SUCCESS) {
                return@runCatching false
            }
            val key = opened.value
            try {
                val bytes = (value.data + "\u0000").toByteArray(Charsets.UTF_16LE)
                val name = if (value.name.isEmpty()) null else WString(value.name)
                api.RegSetValueExW(key, name, 0, REG_SZ, bytes, bytes.size) == ERROR_SUCCESS
            } finally {
                api.RegCloseKey(key)
            }
        }.getOrDefault(false)
    }
}
