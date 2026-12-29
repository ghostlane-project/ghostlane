package org.olcbox.app.update

import java.util.concurrent.TimeUnit
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.data.datasource.ownSocks5
import okhttp3.Request
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** An update that is not installed, and why. The text is shown to the person. */
class UpdateRefused(message: String) : Exception(message)

/**
 * What the desktop updater trusts: where a file may come from, what its name may
 * be, how large it may be. Nothing here reads the network.
 */
object UpdateTrust {
    const val RELEASE_PATH = "/ghostlane-project/ghostlane/releases/download/"
    const val SUMS_NAME = "SHA256SUMS.txt"
    const val SIGNATURE_NAME = "SHA256SUMS.txt.sig"

    /** The largest desktop asset shipped today is 114 MB; twice that, rounded up. */
    const val MAX_ASSET_BYTES: Long = 256L * 1024 * 1024
    const val MAX_SUMS_BYTES: Long = 1L * 1024 * 1024
    const val MAX_SIGNATURE_BYTES: Long = 1024L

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

    /** The version in [text] as numbers, or null when it is not one. */
    fun parseVersion(text: String): List<Int>? {
        val match = Regex("""^v?(\d+(?:\.\d+){0,3})(?:[-+].*)?$""").find(text.trim()) ?: return null
        val parts = match.groupValues[1].split('.').map { it.toIntOrNull() ?: return null }
        return parts
    }

    /** The x.y.z version a release file's name carries (`Ghostlane-1.0.536-linux-amd64.AppImage`), or null. */
    fun versionInName(name: String): List<Int>? {
        val token = Regex("""(?:^|[-_])v?(\d+\.\d+\.\d+)(?:[-_.]|$)""").find(name)?.groupValues?.get(1)
        return token?.let { parseVersion(it) }
    }

    /** True only when both parse and [offered] is strictly above [running]. */
    fun isNewer(offered: String, running: String): Boolean {
        val left = parseVersion(offered) ?: return false
        val right = parseVersion(running) ?: return false
        for (index in 0 until maxOf(left.size, right.size)) {
            val diff = (left.getOrElse(index) { 0 }) - (right.getOrElse(index) { 0 })
            if (diff != 0) return diff > 0
        }
        return false
    }
}

/**
 * The checksum list of a release, held to a signature made with a key the app
 * carries. The same Ed25519 key signs the command-line installer's checksums.
 */
class UpdateVerifier(private val publicKeyDer: ByteArray = Base64.getDecoder().decode(PINNED_KEY)) {

    /** The SHA-256 [sums] states for [assetName], once [signature] holds for [sums]. */
    fun expectedSha256(sums: ByteArray, signature: ByteArray, assetName: String): String {
        val valid = try {
            val key = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(publicKeyDer))
            Signature.getInstance("Ed25519").run {
                initVerify(key)
                update(sums)
                verify(signature)
            }
        } catch (error: Exception) {
            false
        }
        if (!valid) throw UpdateRefused("The signature of the release's checksums does not verify")
        val found = String(sums, Charsets.UTF_8).lineSequence()
            .mapNotNull { Regex("""^([0-9a-f]{64})  (.+)$""").find(it.trimEnd('\r')) }
            .filter { it.groupValues[2] == assetName }
            .map { it.groupValues[1] }
            .toSet()
        if (found.size != 1) throw UpdateRefused("$assetName is not in the release's signed checksums")
        return found.single()
    }

    companion object {
        /** cli/packaging/cli-release.pub.pem, as the DER the key is stored as. */
        const val PINNED_KEY = "MCowBQYDK2VwAyEAz252wYKYdbLzn/fyN1ZvGt7oTDNZTNJrWosR8/L+S/0="
    }
}

/** A body being read, and how long it says it is (-1 when it does not say). */
class UpdateStream(val input: InputStream, val length: Long, private val onClose: () -> Unit = {}) : Closeable {
    override fun close() {
        input.close()
        onClose()
    }

    companion object {
        fun of(bytes: ByteArray) = UpdateStream(ByteArrayInputStream(bytes), bytes.size.toLong())
    }
}

fun interface UpdateTransport {
    fun open(url: String): UpdateStream
}

/**
 * GET over https. Every redirect is followed by hand, and only to what
 * [allowTarget] lets through: the first address by [allowStart], each one after
 * by [allowTarget]. With [proxy], the running line's, every request goes through
 * it and the names are the proxy's to find.
 */
class HttpUpdateTransport(
    private val allowStart: (String) -> Boolean = UpdateTrust::isReleaseUrl,
    private val allowTarget: (String) -> Boolean = UpdateTrust::isRedirectTarget,
    private val proxy: SubscriptionFetchProxy? = null
) : UpdateTransport {
    private val through: OkHttpClient? by lazy {
        proxy?.let {
            OkHttpClient.Builder()
                .apply { ownSocks5(it) }
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }
    }

    /** One answer, its redirect not followed. */
    private class Answer(val code: Int, val location: String?, val body: () -> UpdateStream, val drop: () -> Unit)

    private fun ask(url: String): Answer {
        val client = through
        if (client != null) {
            val response = client.newCall(Request.Builder().url(url).build()).execute()
            return Answer(
                code = response.code,
                location = response.header("Location"),
                body = { UpdateStream(response.body.byteStream(), response.body.contentLength()) { response.close() } },
                drop = { response.close() }
            )
        }
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 10_000
        connection.readTimeout = 60_000
        return Answer(
            code = connection.responseCode,
            location = connection.getHeaderField("Location"),
            body = { UpdateStream(connection.inputStream, connection.contentLengthLong) { connection.disconnect() } },
            drop = { connection.disconnect() }
        )
    }

    override fun open(url: String): UpdateStream {
        var current = url
        if (!allowStart(current)) throw UpdateRefused("Updates are only downloaded from this project's releases")
        repeat(MAX_HOPS) {
            val answer = ask(current)
            val code = answer.code
            if (code in 300..399) {
                val next = answer.location
                answer.drop()
                val resolved = next?.let { runCatching { URI(current).resolve(it).toString() }.getOrNull() }
                if (resolved == null || !allowTarget(resolved)) {
                    throw UpdateRefused("The download was sent on to an address that is not allowed")
                }
                current = resolved
                return@repeat
            }
            if (code != 200) {
                answer.drop()
                throw UpdateRefused("The download failed with HTTP $code")
            }
            return answer.body()
        }
        throw UpdateRefused("The download was sent on too many times")
    }

    private companion object {
        const val MAX_HOPS = 5
    }
}

internal fun sha256Hex(digest: MessageDigest): String = digest.digest().joinToString("") { "%02x".format(it) }
