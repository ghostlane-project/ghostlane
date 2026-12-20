package org.olcbox.app.vpn.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Where the elevated Windows app runs its helpers from.
 *
 * An elevated process never starts a program, and never lets one load a
 * library, from a file the person's own account can write. So while the app
 * is elevated, hev.exe, wintun.dll and the engine are placed in a directory
 * under Program Files that only SYSTEM and the administrators can write
 * (made there with an explicit ACL), and each file is checked against the
 * SHA-256 of the resource this build bundles before it is used: a file that
 * does not match is replaced from the resource, and one that still does not
 * match is refused. Not elevated, nothing here applies: the process has no
 * more rights than the person.
 */
internal object WindowsSecureDir {
    const val NAME = "Ghostlane Runtime"

    /** SYSTEM and the Administrators group, by their well-known SIDs, so no language's names matter. */
    private val FULL_CONTROL = listOf("*S-1-5-18:(OI)(CI)F", "*S-1-5-32-544:(OI)(CI)F")

    fun directory(programFiles: String? = System.getenv("ProgramFiles")): Path {
        val base = programFiles?.takeIf { it.isNotBlank() } ?: error("Windows names no Program Files directory")
        return Path.of(base).resolve(NAME)
    }

    /** The icacls call that leaves [dir] to SYSTEM and the administrators alone. */
    fun aclCommand(dir: Path, systemRoot: String? = System.getenv("SystemRoot")): List<String> {
        val windows = systemRoot?.trimEnd('\\')?.takeIf { it.isNotBlank() } ?: "C:\\Windows"
        return listOf("$windows\\System32\\icacls.exe", dir.toString(), "/inheritance:r", "/grant:r") + FULL_CONTROL
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha256(file: Path): String = sha256(Files.readAllBytes(file))

    /** Whether this process runs at the high integrity level, which is what an accepted UAC prompt gives. */
    val elevated: Boolean by lazy {
        runCatching {
            val systemRoot = System.getenv("SystemRoot")?.trimEnd('\\')?.takeIf { it.isNotBlank() } ?: "C:\\Windows"
            val process = ProcessBuilder("$systemRoot\\System32\\whoami.exe", "/groups")
                .redirectErrorStream(true)
                .start()
            process.outputStream.close()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor(15, TimeUnit.SECONDS) && "S-1-16-12288" in output
        }.getOrDefault(false)
    }

    /** True where this process is Windows's and elevated, which is where files are staged here. */
    fun applies(): Boolean =
        org.olcbox.app.desktop.DesktopPaths.os == org.olcbox.app.desktop.DesktopOs.Windows && elevated

    /**
     * [resource], the file this build bundles, as [fileName] in the directory
     * only administrators can write. Its bytes come from the class path, the
     * file is checked against their hash after it is written, and one already
     * there is kept only when it has that hash.
     */
    fun stage(resource: String, fileName: String, directory: Path = directory()): Path {
        val bytes = WindowsSecureDir::class.java.classLoader.getResourceAsStream(resource)?.use { it.readBytes() }
            ?: error("this build carries no $resource, and an elevated app runs nothing else")
        val wanted = sha256(bytes)
        Files.createDirectories(directory)
        val acl = ProcessBuilder(aclCommand(directory)).redirectErrorStream(true).start()
        acl.outputStream.close()
        val said = acl.inputStream.bufferedReader().use { it.readText() }
        check(acl.waitFor(30, TimeUnit.SECONDS) && acl.exitValue() == 0) {
            "the directory $directory could not be closed to everyone but the administrators: $said"
        }
        val target = directory.resolve(fileName)
        if (Files.isRegularFile(target) && sha256(target) == wanted) return target
        val staged = Files.createTempFile(directory, "native-", ".tmp")
        try {
            Files.write(staged, bytes)
            check(sha256(staged) == wanted) { "$fileName was not written as bundled" }
            Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(staged)
        }
        check(sha256(target) == wanted) { "$fileName is not the one this build carries" }
        return target
    }
}
