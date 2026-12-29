package org.olcbox.app.update

import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.update_download_failed
import multiplatform_app.sharedui.generated.resources.update_download_unchecked
import org.jetbrains.compose.resources.getString
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** An update that is not installed, and why. The text is shown to the person. */
class UpdateRefused(
    message: String,
    /** [message] is in the app's language and says it to a person; otherwise it is for a log. */
    val forPeople: Boolean = false
) : Exception(message)

/**
 * What the screen says when an update did not arrive. The system's own words
 * ("Unable to resolve host", an HTTP number) are for a log, not for a person.
 */
suspend fun updateDownloadProblem(error: Throwable): String {
    val said = (error as? UpdateRefused)?.takeIf { it.forPeople }?.message
    return if (said != null) {
        getString(Res.string.update_download_failed, said)
    } else {
        getString(Res.string.update_download_unchecked)
    }
}

/** Where both updaters may fetch a file from, what its name may be and how large. */
object ReleaseFiles {
    const val RELEASE_PATH = "/ghostlane-project/ghostlane/releases/download/"

    /** The largest asset shipped today is 114 MB; twice that, rounded up. */
    const val MAX_ASSET_BYTES: Long = 256L * 1024 * 1024

    /** The hosts GitHub sends a release asset to, and no other. */
    val redirectHosts: Set<String> = setOf(
        "release-assets.githubusercontent.com",
        "objects.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )

    private fun parse(url: String): URI? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme != "https") return null
        if (uri.rawUserInfo != null || uri.port != -1 || uri.rawFragment != null) return null
        return uri
    }

    /** A file of this repository's releases, on github.com. */
    fun isReleaseUrl(url: String): Boolean {
        val uri = parse(url) ?: return false
        if (uri.host?.lowercase() != "github.com") return false
        val path = uri.rawPath ?: return false
        if (!path.startsWith(RELEASE_PATH) || path.length == RELEASE_PATH.length) return false
        val segments = path.split('/')
        return segments.none { it == ".." || it == "." || "%2e" in it.lowercase() || "%2f" in it.lowercase() || "%5c" in it.lowercase() }
    }

    /** Where a download may be sent on from: a release file, or one of GitHub's asset hosts. */
    fun isRedirectTarget(url: String): Boolean {
        if (isReleaseUrl(url)) return true
        val uri = parse(url) ?: return false
        return uri.host?.lowercase() in redirectHosts
    }

    /**
     * [name] reduced to its base name and checked: letters, digits, dot, dash and
     * underscore, no `..`, one of [extensions] at its end. Null when it is not one.
     */
    fun safeFileName(name: String, extensions: List<String>): String? {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        if (base.isEmpty() || base.length > 128 || base.startsWith(".") || ".." in base) return null
        if (!base.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '-' || it == '_' }) return null
        val lower = base.lowercase()
        if (extensions.none { lower.endsWith(it.lowercase()) }) return null
        return base
    }
}

private const val MAX_HOPS = 5

/**
 * The connection that answers 200 for a release file. Every redirect is
 * followed by hand and only to an address [ReleaseFiles] allows; [connect]
 * opens one address, through the line's proxy when there is one.
 */
fun openReleaseFile(url: String, connect: (URL) -> HttpURLConnection): HttpURLConnection {
    var current = url
    if (!ReleaseFiles.isReleaseUrl(current)) throw UpdateRefused("Updates are only downloaded from this project's releases")
    repeat(MAX_HOPS) {
        val connection = connect(URL(current))
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 10_000
        connection.readTimeout = 60_000
        val code = connection.responseCode
        if (code == 200) return connection
        val next = if (code in 300..399) connection.getHeaderField("Location") else null
        connection.disconnect()
        if (code !in 300..399) throw UpdateRefused("The download failed with HTTP $code")
        val resolved = next?.let { runCatching { URI(current).resolve(it).toString() }.getOrNull() }
        if (resolved == null || !ReleaseFiles.isRedirectTarget(resolved)) {
            throw UpdateRefused("The download was sent on to an address that is not allowed")
        }
        current = resolved
    }
    throw UpdateRefused("The download was sent on too many times")
}

/** [input] into [output], and no more than [max] bytes of it. [copied] hears the running total. */
inline fun copyCapped(input: InputStream, output: OutputStream, max: Long, copied: (Long) -> Unit) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        val read = input.read(buffer)
        if (read < 0) return
        total += read
        if (total > max) throw UpdateRefused("The download is larger than an update can be")
        output.write(buffer, 0, read)
        copied(total)
    }
}

/** What an APK says it is: its package, its version and the SHA-256 of each certificate that signed it. */
data class ApkIdentity(val packageName: String, val versionCode: Long, val signers: Set<String>)

enum class ApkRefusal { Unreadable, OtherApp, OtherSigner, Older }

/**
 * Why [offered] is not to be put before the system's installer, or null when it
 * is a build of the [installed] app: the same package, signed by what signed
 * this one, and not older. What cannot be read is refused.
 */
fun apkRefusal(installed: ApkIdentity?, offered: ApkIdentity?): ApkRefusal? = when {
    installed == null || offered == null -> ApkRefusal.Unreadable
    offered.packageName != installed.packageName -> ApkRefusal.OtherApp
    installed.signers.isEmpty() || !offered.signers.containsAll(installed.signers) -> ApkRefusal.OtherSigner
    offered.versionCode < installed.versionCode -> ApkRefusal.Older
    else -> null
}
