package org.olcbox.app.data.sets

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.close
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import org.olcbox.app.data.sets.GeoFixtures.Name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Asking a server for entries of its file: what is sent, what is downloaded, and when it goes on from an offset. */
@OptIn(DelicateCoroutinesApi::class)
class HttpGeoFilesTest {
    private val url = "https://files.example/geosite.dat"
    private val tag = "\"v1\""

    private fun many(code: String, count: Int) =
        GeoFixtures.sites(code, *Array(count) { Name(GeoFixtures.DOMAIN, "name-$it.$code.example") })

    private val first = GeoFixtures.sites("first", Name(GeoFixtures.DOMAIN, "a.example"))
    private val large = many("large", 40_000)
    private val last = GeoFixtures.sites("last", Name(GeoFixtures.DOMAIN, "z.example"))
    private val file = first + large + last

    private val asked = mutableListOf<HttpRequestData>()
    private val taken = GeoFixtures.Taken()

    private fun files(answer: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) = HttpGeoFiles(
        client = { HttpClient(MockEngine { request -> asked += request; answer(request) }) }
    )

    /** A server that serves [file] whole or from an offset, under [etag]. */
    private fun MockRequestHandleScope.serve(request: HttpRequestData, etag: String?, ranges: Boolean): HttpResponseData {
        val from = request.headers[HttpHeaders.Range]?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
        val names = buildList {
            if (etag != null) add(HttpHeaders.ETag to listOf(etag))
            if (ranges) add(HttpHeaders.AcceptRanges to listOf("bytes"))
            add(HttpHeaders.ContentLength to listOf("${file.size - (from ?: 0)}"))
            if (from != null) add(HttpHeaders.ContentRange to listOf("bytes $from-${file.size - 1}/${file.size}"))
        }
        return respond(
            content = if (from == null) file else file.copyOfRange(from, file.size),
            status = if (from == null) HttpStatusCode.OK else HttpStatusCode.PartialContent,
            headers = headersOf(*names.toTypedArray())
        )
    }

    @Test fun aLargeEntryIsJumpedOverWhereTheServerServesAFileFromAnOffset() = runTest {
        val answer = files { serve(it, tag, ranges = true) }.entries(url, setOf("FIRST", "LAST"), null, null, taken)
        assertIs<GeoAnswer.Entries>(answer)
        assertEquals(setOf("FIRST", "LAST"), taken.found.keys)
        assertEquals(tag, answer.tag)
        assertEquals(2, asked.size)
        assertNull(asked[0].headers[HttpHeaders.Range])
        assertEquals("bytes=${first.size + large.size}-", asked[1].headers[HttpHeaders.Range])
        // The same file or nothing: another one under this address would be cut at the wrong place.
        assertEquals(tag, asked[1].headers[HttpHeaders.IfRange])
    }

    /** What is wanted is not there, and a large entry is the last: there is no file to ask for behind it. */
    @Test fun nothingIsAskedForBehindTheLastEntry() = runTest {
        val short = first + large
        val answer = files {
            respond(
                short, HttpStatusCode.OK,
                headersOf(HttpHeaders.ETag to listOf(tag), HttpHeaders.AcceptRanges to listOf("bytes"), HttpHeaders.ContentLength to listOf("${short.size}"))
            )
        }.entries(url, setOf("FIRST", "MISSING"), null, null, taken)
        assertIs<GeoAnswer.Entries>(answer)
        assertEquals(setOf("FIRST"), taken.found.keys)
        assertEquals(1, asked.size)
    }

    /** A weak tag names a file that means the same, not the same bytes; and some servers serve no offset at all. */
    @Test fun aFileThatCannotBeGoneOnWithIsReadThrough() = runTest {
        for ((etag, ranges) in listOf("W/\"v1\"" to true, null to true, tag to false)) {
            asked.clear()
            val answer = files { serve(it, etag, ranges) }.entries(url, setOf("LAST"), null, null, taken)
            assertIs<GeoAnswer.Entries>(answer)
            assertEquals(setOf("LAST"), taken.found.keys)
            assertEquals(1, asked.size, "$etag $ranges")
        }
    }

    @Test fun aFileThatIsStillTheSameIsNotDownloaded() = runTest {
        val answer = files { request ->
            assertEquals(tag, request.headers[HttpHeaders.IfNoneMatch])
            respond("", HttpStatusCode.NotModified)
        }.entries(url, setOf("FIRST"), tag, null, taken)
        assertEquals(GeoAnswer.Unchanged, answer)
    }

    @Test fun aFileThatChangedBetweenTwoRequestsIsRefused() = runTest {
        // If-Range not met: the server answers with the whole of the new file.
        val changing = files { if (it.headers[HttpHeaders.Range] != null) respond(file) else serve(it, tag, ranges = true) }
        assertFailsWith<GeoFileException> { changing.entries(url, setOf("LAST"), null, null, taken) }
        // Another offset than the one asked for.
        val wrong = files {
            if (it.headers[HttpHeaders.Range] == null) serve(it, tag, ranges = true)
            else respond(last, HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, "bytes 0-9/10"))
        }
        assertFailsWith<GeoFileException> { wrong.entries(url, setOf("LAST"), null, null, taken) }
    }

    /**
     * A connection that breaks can read like the end of the file. Between two
     * entries that would be a file without the sets behind it, kept in place of
     * a whole one; and inside of one a file nobody would ask for again today.
     */
    @Test fun aConnectionThatBreaksIsNoEndOfTheFile() = runTest {
        for (at in listOf(first.size, first.size + 100, first.size + large.size)) {
            val length = HttpHeaders.ContentLength to listOf("${file.size}")
            val short = files { respond(file.copyOf(at), HttpStatusCode.OK, headersOf(length)) }
            val shortOf = assertFailsWith<GeoFileException>("$at") { short.entries(url, setOf("FIRST", "LAST"), null, null, taken) }
            assertFalse(shortOf.lasting)
            val torn = files {
                val body = ByteChannel()
                GlobalScope.launch(Dispatchers.Unconfined) {
                    body.writeFully(file, 0, at)
                    body.flush()
                    body.close(IOException("reset by peer"))
                }
                respond(body, HttpStatusCode.OK)
            }
            val failure = assertFails("$at") { torn.entries(url, setOf("FIRST", "LAST"), null, null, taken) }
            assertFalse(failure is GeoFileException && failure.lasting, "$failure")
        }
        // Where no length is said the end is the end.
        val answer = files { respond(first, HttpStatusCode.OK) }.entries(url, setOf("FIRST", "MISSING"), null, null, taken)
        assertIs<GeoAnswer.Entries>(answer)
        // A length of what was packed says nothing of what comes out of it.
        val packed = headersOf(HttpHeaders.ContentLength to listOf("${file.size}"), HttpHeaders.ContentEncoding to listOf("br"))
        assertIs<GeoAnswer.Entries>(files { respond(first, HttpStatusCode.OK, packed) }.entries(url, setOf("MISSING"), null, null, taken))
    }

    @Test fun anAnswerThatIsNoFileIsRefused() = runTest {
        assertFailsWith<GeoFileException> { files { respond("gone", HttpStatusCode.NotFound) }.entries(url, setOf("FIRST"), null, null, taken) }
        assertFailsWith<GeoFileException> { files { respond("<html></html>") }.entries(url, setOf("FIRST"), null, null, taken) }
        // "Not modified" to a question that named no file.
        assertFailsWith<GeoFileException> { files { respond("", HttpStatusCode.NotModified) }.entries(url, setOf("FIRST"), null, null, taken) }
    }

    /** Whoever serves the file is told nothing of the person, the device, the list or the sets. */
    @Test fun theRequestSaysNothingOfWhoAsksOrForWhat() = runTest {
        files { serve(it, tag, ranges = true) }.entries(url, setOf("FIRST", "LAST"), null, null, taken)
        assertTrue(asked.isNotEmpty())
        for (request in asked) {
            assertEquals(url, request.url.toString())
            assertEquals("Ghostlane", request.headers[HttpHeaders.UserAgent])
            val named = setOf(
                HttpHeaders.UserAgent, HttpHeaders.Accept, HttpHeaders.AcceptEncoding, HttpHeaders.Range, HttpHeaders.IfRange, HttpHeaders.AcceptCharset
            )
            assertEquals(emptySet(), request.headers.names().filterTo(mutableSetOf()) { name -> named.none { it.equals(name, ignoreCase = true) } })
        }
    }
}
