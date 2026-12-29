package org.olcbox.app.update

import org.olcbox.app.data.repository.SubscriptionFetchProxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.olcbox.app.CurrentAppInfo
import org.olcbox.app.desktop.DesktopPaths
import java.awt.Desktop
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest

/** What became of a downloaded update, for the person to be told. */
sealed interface UpdateOutcome {
    /** The system was handed the file and takes it from here. */
    data class Opened(val name: String) : UpdateOutcome

    /** Linux: the running AppImage was replaced; the new version starts with the next launch. */
    data object Replaced : UpdateOutcome

    /** Linux: the new AppImage could not take the old one's place and waits at [file]. */
    data class Saved(val file: Path) : UpdateOutcome
}

/**
 * The AppImage this program runs from, or null when it does not run from one.
 * The AppImage's runtime names itself in APPIMAGE and the files it mounted in
 * APPDIR. Both are inherited by whatever that program starts, so APPIMAGE alone
 * could name somebody else's: it counts only when our Java lies inside APPDIR.
 */
internal fun runningAppImage(
    env: (String) -> String? = System::getenv,
    javaHome: String = System.getProperty("java.home").orEmpty()
): Path? {
    val image = env("APPIMAGE")?.takeIf { it.isNotBlank() } ?: return null
    val mounted = env("APPDIR")?.takeIf { it.isNotBlank() } ?: return null
    if (!Path.of(javaHome).startsWith(Path.of(mounted))) return null
    return Path.of(image).takeIf { it.isAbsolute }
}

/**
 * Downloads an update and installs or opens it, once every rule holds: the address is one of
 * this project's releases, the version is above the running one, the file name is
 * a plain one that carries that same version, the file is within the size cap and its SHA-256 is the one the
 * release's checksums state under a signature the app can verify. A rule that
 * cannot be checked is a refusal.
 */
class JvmUpdateInstaller(
    private val directory: Path = DesktopPaths.appDataDir().resolve("updates"),
    private val transport: UpdateTransport = HttpUpdateTransport(),
    private val verifier: UpdateVerifier = UpdateVerifier(),
    private val platform: UpdatePlatform = UpdatePlatform.current(),
    private val currentVersion: String = CurrentAppInfo.value.version,
    private val maxAssetBytes: Long = UpdateTrust.MAX_ASSET_BYTES,
    private val appImage: Path? = runningAppImage(),
    private val showFolder: (Path) -> Unit = ::openInFileManager
) {
    suspend fun downloadAndOpen(
        info: AppUpdateInfo,
        /** The running line's proxy: the download goes through it (VpnManager.ownRequestWay). */
        through: SubscriptionFetchProxy? = null,
        onProgress: (Float) -> Unit = {}
    ): Result<UpdateOutcome> = runCatching {
        val asset = info.asset
        val line = through?.let { HttpUpdateTransport(proxy = it) } ?: transport
        val file = download(info, line) { reportProgress(it, onProgress) }
        // Linux opens nothing that may not run, and a file manager unpacks an
        // AppImage rather than start it, so there the file is put to use instead.
        if (platform.os == "linux") return@runCatching withContext(Dispatchers.IO) { settleOnLinux(file) }
        val desktop = if (Desktop.isDesktopSupported()) Desktop.getDesktop() else null
        when {
            desktop?.isSupported(Desktop.Action.OPEN) == true -> desktop.open(file.toFile())
            desktop?.isSupported(Desktop.Action.BROWSE) == true -> desktop.browse(URI(asset.downloadUrl))
            else -> error("No system file handler available for ${asset.name}")
        }
        UpdateOutcome.Opened(asset.name)
    }

    /**
     * Puts the verified AppImage in the place of the running one, under the old
     * name, which menu entries and shortcuts point at. Where that cannot be done
     * the file is made startable and its folder shown.
     */
    internal fun settleOnLinux(file: Path): UpdateOutcome {
        allowToRun(file)
        val old = appImage
        if (old != null && replace(old, file)) return UpdateOutcome.Replaced
        runCatching { showFolder(file.parent) }
        return UpdateOutcome.Saved(file)
    }

    private fun replace(old: Path, new: Path): Boolean {
        val folder = old.parent ?: return false
        if (!Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS) || !Files.isWritable(folder)) return false
        // Beside the old one, so that the last step is a rename on one disk: the
        // old file is whole until the new one is, and the running program keeps
        // the file it was started from.
        var beside: Path? = null
        return runCatching {
            val partial = Files.createTempFile(folder, ".ghostlane-update-", ".part")
            beside = partial
            Files.copy(new, partial, StandardCopyOption.REPLACE_EXISTING)
            Files.setPosixFilePermissions(partial, Files.getPosixFilePermissions(old) + PosixFilePermission.OWNER_EXECUTE)
            Files.move(partial, old, StandardCopyOption.ATOMIC_MOVE)
            Files.deleteIfExists(new)
        }.onFailure { beside?.let { runCatching { Files.deleteIfExists(it) } } }.isSuccess
    }

    private fun allowToRun(file: Path) {
        runCatching {
            Files.setPosixFilePermissions(file, Files.getPosixFilePermissions(file) + PosixFilePermission.OWNER_EXECUTE)
        }
    }

    internal suspend fun download(
        info: AppUpdateInfo,
        line: UpdateTransport = transport,
        report: suspend (Float) -> Unit
    ): Path = withContext(Dispatchers.IO) {
        val asset = info.asset
        if (!UpdateTrust.isNewer(info.version, currentVersion)) {
            throw UpdateRefused("${info.version} is not newer than the running version")
        }
        if (!UpdateTrust.isReleaseUrl(asset.downloadUrl)) {
            throw UpdateRefused("Updates are only downloaded from this project's releases")
        }
        val name = UpdateTrust.safeFileName(asset.name, platform.preferredExtensions)
            ?: throw UpdateRefused("The update's file name is not one this app opens")
        val named = UpdateTrust.versionInName(name)
        val offered = UpdateTrust.parseVersion(info.version)
        if (named == null || offered == null || named != offered) {
            throw UpdateRefused("The update's file name does not carry the version it was offered as")
        }
        val sums = info.sums
        val signature = info.sumsSignature
        if (sums == null || signature == null) throw UpdateRefused("The release has no signed checksums")

        val expected = verifier.expectedSha256(
            sums = readSmall(line, sums.downloadUrl, UpdateTrust.MAX_SUMS_BYTES),
            signature = readSmall(line, signature.downloadUrl, UpdateTrust.MAX_SIGNATURE_BYTES),
            assetName = name
        )

        val root = directory.toAbsolutePath().normalize()
        Files.createDirectories(root)
        val target = root.resolve(name).normalize()
        if (target.parent != root) throw UpdateRefused("The update would be written outside the updates folder")
        val partial = root.resolve("$name.part").normalize()

        try {
            val digest = MessageDigest.getInstance("SHA-256")
            line.open(asset.downloadUrl).use { stream ->
                if (stream.length > maxAssetBytes) throw UpdateRefused("The update is larger than allowed")
                val total = stream.length.takeIf { it > 0L } ?: asset.sizeBytes ?: -1L
                Files.newOutputStream(partial).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var copied = 0L
                    while (true) {
                        val read = stream.input.read(buffer)
                        if (read < 0) break
                        copied += read
                        if (copied > maxAssetBytes) throw UpdateRefused("The update is larger than allowed")
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        if (total > 0L) report((copied.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f))
                    }
                }
            }
            if (!sha256Hex(digest).equals(expected, ignoreCase = true)) {
                throw UpdateRefused("The downloaded file does not match the release's checksum")
            }
            Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(partial)
        }
        report(1f)
        target
    }

    private fun readSmall(line: UpdateTransport, url: String, limit: Long): ByteArray {
        if (!UpdateTrust.isReleaseUrl(url)) throw UpdateRefused("Updates are only downloaded from this project's releases")
        line.open(url).use { stream ->
            if (stream.length > limit) throw UpdateRefused("A release file is larger than allowed")
            return stream.input.readCapped(limit)
        }
    }

    private fun InputStream.readCapped(limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > limit) throw UpdateRefused("A release file is larger than allowed")
        }
        return out.toByteArray()
    }

    private suspend fun reportProgress(progress: Float, onProgress: (Float) -> Unit) {
        withContext(Dispatchers.Main.immediate) {
            onProgress(progress)
        }
    }
}

/** [folder] in the file manager, where there is a way to ask for that. */
private fun openInFileManager(folder: Path) {
    val desktop = if (Desktop.isDesktopSupported()) Desktop.getDesktop() else null
    if (desktop?.isSupported(Desktop.Action.OPEN) == true) desktop.open(folder.toFile())
}
