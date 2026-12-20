package org.olcbox.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.olcbox.app.CurrentAppInfo
import org.olcbox.app.desktop.DesktopPaths
import java.awt.Desktop
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Downloads an update and opens it, once every rule holds: the address is one of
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
    private val maxAssetBytes: Long = UpdateTrust.MAX_ASSET_BYTES
) {
    suspend fun downloadAndOpen(
        info: AppUpdateInfo,
        onProgress: (Float) -> Unit = {}
    ): Result<String> = runCatching {
        val asset = info.asset
        val file = download(info) { reportProgress(it, onProgress) }
        val desktop = if (Desktop.isDesktopSupported()) Desktop.getDesktop() else null
        when {
            desktop?.isSupported(Desktop.Action.OPEN) == true -> desktop.open(file.toFile())
            desktop?.isSupported(Desktop.Action.BROWSE) == true -> desktop.browse(URI(asset.downloadUrl))
            else -> error("No system file handler available for ${asset.name}")
        }
        "Opening ${asset.name}"
    }

    internal suspend fun download(
        info: AppUpdateInfo,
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
            sums = readSmall(sums.downloadUrl, UpdateTrust.MAX_SUMS_BYTES),
            signature = readSmall(signature.downloadUrl, UpdateTrust.MAX_SIGNATURE_BYTES),
            assetName = name
        )

        val root = directory.toAbsolutePath().normalize()
        Files.createDirectories(root)
        val target = root.resolve(name).normalize()
        if (target.parent != root) throw UpdateRefused("The update would be written outside the updates folder")
        val partial = root.resolve("$name.part").normalize()

        try {
            val digest = MessageDigest.getInstance("SHA-256")
            transport.open(asset.downloadUrl).use { stream ->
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

    private fun readSmall(url: String, limit: Long): ByteArray {
        if (!UpdateTrust.isReleaseUrl(url)) throw UpdateRefused("Updates are only downloaded from this project's releases")
        transport.open(url).use { stream ->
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
