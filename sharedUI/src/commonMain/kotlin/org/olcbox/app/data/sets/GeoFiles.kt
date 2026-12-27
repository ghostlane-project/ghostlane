package org.olcbox.app.data.sets

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.olcbox.app.data.repository.SubscriptionFetchProxy

/** What asking for entries of a geo file came to. */
internal sealed interface GeoAnswer {
    /** The file is the one [Entries.tag] named. */
    data object Unchanged : GeoAnswer

    /** The records of the entries that were found have been handed on; [tag] is what the server calls this file. */
    class Entries(val tag: String?) : GeoAnswer
}

internal interface GeoFiles {
    /**
     * The records of the entries [codes] of the file at [url], handed to [into] as they come,
     * unless it is still the one [tag] names. Throws when it cannot be had.
     */
    suspend fun entries(
        url: String,
        codes: Set<String>,
        tag: String?,
        proxy: SubscriptionFetchProxy?,
        into: GeoRecordSink
    ): GeoAnswer
}

/**
 * A client for a geo file: minutes for the whole of it, and through [proxy]
 * without the process-wide login a list's fetch takes, which the check of a
 * starting tunnel would then wait for.
 */
internal expect fun createGeoFilesHttpClient(proxy: SubscriptionFetchProxy?): HttpClient

internal const val GEO_CONNECT_TIMEOUT_MS = 15_000L
internal const val GEO_SOCKET_TIMEOUT_MS = 30_000L

/** For the whole of a file: 43 MB over a line of 12 KB/s. One that stands still ends far sooner, by the time above. */
internal const val GEO_REQUEST_TIMEOUT_MS = 60L * 60 * 1000

internal class HttpGeoFiles(
    private val client: (SubscriptionFetchProxy?) -> HttpClient = ::createGeoFilesHttpClient,
    private val limits: GeoCutter.Limits = GeoCutter.Limits()
) : GeoFiles {
    override suspend fun entries(
        url: String,
        codes: Set<String>,
        tag: String?,
        proxy: SubscriptionFetchProxy?,
        into: GeoRecordSink
    ): GeoAnswer {
        val http = client(proxy)
        try {
            val cutter = GeoCutter(codes, into, limits)
            var file: String? = null
            var size: Long? = null
            var jumps = false
            for (request in 0 until MAX_REQUESTS) {
                val first = request == 0
                val going = http.prepareGet(url) {
                    // Nothing of the person, the device or the list: whoever serves the file is a stranger to both.
                    header(HttpHeaders.UserAgent, "Ghostlane")
                    header(HttpHeaders.Accept, "*/*")
                    // An offset into a compressed answer is no offset into the file.
                    header(HttpHeaders.AcceptEncoding, "identity")
                    if (first && tag != null) header(HttpHeaders.IfNoneMatch, tag)
                    if (!first) {
                        header(HttpHeaders.Range, "bytes=${cutter.position}-")
                        header(HttpHeaders.IfRange, file)
                    }
                }.execute { answer ->
                    val status = answer.status.value
                    when {
                        first && tag != null && status == 304 -> Going.Unchanged
                        first && status == 200 -> {
                            file = answer.headers[HttpHeaders.ETag]?.takeIf { it.length <= MAX_TAG }
                            size = answer.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                            // Going on from an offset is safe only in a file its server can name exactly.
                            jumps = answer.headers[HttpHeaders.AcceptRanges]?.trim() == "bytes" &&
                                file?.startsWith("\"") == true && size != null
                            cutter.takeFrom(answer, jumps)
                        }
                        !first && status == 206 &&
                            answer.headers[HttpHeaders.ContentRange]?.startsWith("bytes ${cutter.position}-") == true ->
                            cutter.takeFrom(answer, jumps)
                        else -> throw GeoFileException(
                            "the file was answered with $status",
                            lasting = status !in BUSY && status < 500
                        )
                    }
                }
                when (going) {
                    Going.Unchanged -> return GeoAnswer.Unchanged
                    Going.Done -> return GeoAnswer.Entries(file)
                    // Over the last entry there is nothing to go on to.
                    Going.On -> if (cutter.position == size) return GeoAnswer.Entries(file)
                }
            }
            throw GeoFileException("the file takes more requests than the app makes")
        } finally {
            http.close()
        }
    }

    private enum class Going { On, Done, Unchanged }

    private suspend fun GeoCutter.takeFrom(answer: HttpResponse, canJump: Boolean): Going {
        val body = answer.bodyAsChannel()
        // How much there is to come, where that is said of the bytes that come.
        val whole = answer.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            ?.takeIf { (answer.headers[HttpHeaders.ContentEncoding] ?: "identity") == "identity" }
        var came = 0L
        val stream = ByteStream { into, offset, length ->
            val got = body.readAvailable(into, offset, length)
            if (got >= 0) {
                came += got
            } else if (body.closedCause != null || (whole != null && came < whole)) {
                // A connection that broke can read like the end of the file, which would then lack what is behind.
                currentCoroutineContext().ensureActive()
                throw GeoFileException("the connection broke in the file", lasting = false)
            }
            got
        }
        return if (read(stream, canJump)) Going.Done else Going.On
    }

    private companion object {
        /** A file has at most a few entries worth leaving out by a request of their own. */
        const val MAX_REQUESTS = 40
        const val MAX_TAG = 256

        /** Too many asked from here: GitHub answers either. */
        val BUSY = setOf(403, 429)
    }
}
