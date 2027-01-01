package org.olcbox.app.data.sets

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.io.RawSink
import kotlinx.io.buffered
import org.olcbox.app.data.repository.SubscriptionFetchProxy

/** What asking for a set's file came to. */
internal class FetchedSet(
    /** False: the file is the one the tag named, and nothing was written. */
    val changed: Boolean,
    val tag: String? = null,
    val size: Long = 0
)

internal fun interface SetFetch {
    /** The file at [url], at most [limit] bytes, written to [into] unless it is still the one [tag] names. Throws when it cannot be had. */
    suspend fun fetch(url: String, tag: String?, proxy: SubscriptionFetchProxy?, limit: Long, into: () -> RawSink): FetchedSet
}

internal class HttpSetFetch(
    private val client: (SubscriptionFetchProxy?) -> HttpClient = ::createGeoFilesHttpClient
) : SetFetch {
    override suspend fun fetch(
        url: String,
        tag: String?,
        proxy: SubscriptionFetchProxy?,
        limit: Long,
        into: () -> RawSink
    ): FetchedSet {
        if (!url.startsWith("https://", ignoreCase = true)) throw GeoFileException("a set is asked for over https only")
        val http = client(proxy)
        try {
            return http.prepareGet(url) {
                // Nothing of the person, the device or the list: whoever serves the file is a stranger to both.
                header(HttpHeaders.UserAgent, "Ghostlane")
                header(HttpHeaders.Accept, "*/*")
                if (tag != null) header(HttpHeaders.IfNoneMatch, tag)
            }.execute { answer ->
                val status = answer.status.value
                if (status == 304 && tag != null) return@execute FetchedSet(changed = false)
                if (status != 200) {
                    throw GeoFileException("the set was answered with $status", lasting = status != 429 && status < 500)
                }
                val body = answer.bodyAsChannel()
                val piece = ByteArray(PIECE)
                var size = 0L
                into().buffered().use { out ->
                    while (true) {
                        val got = body.readAvailable(piece, 0, piece.size)
                        if (got < 0) break
                        size += got
                        if (size > limit) throw GeoFileException("the set is larger than the app takes")
                        out.write(piece, 0, got)
                    }
                }
                FetchedSet(true, answer.headers[HttpHeaders.ETag]?.takeIf { it.length <= MAX_TAG }, size)
            }
        } finally {
            http.close()
        }
    }

    private companion object {
        const val PIECE = 64 * 1024
        const val MAX_TAG = 200
    }
}
