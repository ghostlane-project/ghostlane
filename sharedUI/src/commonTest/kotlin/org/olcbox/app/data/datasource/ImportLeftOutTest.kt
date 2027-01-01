package org.olcbox.app.data.datasource

import org.olcbox.app.data.repository.RefusedLines
import kotlin.test.Test
import kotlin.test.assertEquals

/** What an import says about the lines that brought no server. */
class ImportLeftOutTest {
    private fun line(host: String) = "vless://11111111-1111-1111-1111-111111111111@$host:443?security=tls&sni=a.example.com#s"

    @Test fun linesThatAreNoServerAreCountedByWhy() {
        val text = """
            Here is your list
            # profile-title: Example
            https://example.com/help
            ${line("203.0.113.1")}
            ssr://abc
            juicity://x@203.0.113.2:443
            vless://not-a-link
            olcrtc://broken
            ${line("127.0.0.1")}
            ${line("203.0.113.3")}
        """.trimIndent()

        val read = requireNotNull(ListReader.read(text))

        assertEquals(2, read.bundle.locations.size)
        assertEquals(RefusedLines(notSupported = 2, damaged = 2, thisDevice = 1), read.refusedLines)
    }

    @Test fun aListWithEveryLineTakenCountsNothing() {
        val read = requireNotNull(ListReader.read("${line("203.0.113.1")}\n${line("203.0.113.3")}"))

        assertEquals(RefusedLines(), read.refusedLines)
    }
}
