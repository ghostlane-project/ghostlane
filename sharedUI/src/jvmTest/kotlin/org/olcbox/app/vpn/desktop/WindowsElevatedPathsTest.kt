package org.olcbox.app.vpn.desktop

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The elevated Windows app: its journal is not trusted, its quotes are PowerShell's, its helpers are staged where only administrators write. */
class WindowsElevatedPathsTest {
    private val folder = "C:\\Program Files\\Ghostlane Runtime"
    private val good = WindowsTunRecord(
        adapter = "Ghostlane-Tun",
        program = "C:\\Program Files\\Ghostlane Runtime\\hev.exe",
        programPid = 4242,
        routes = listOf(
            WindowsRouteRecord("203.0.113.77/32", 12, "10.1.0.1"),
            WindowsRouteRecord("198.51.100.9/32", 3)
        ),
        guard = true
    )

    @Test
    fun aProgramPathIsRefusedWhereWindowsNamesNoFolder() {
        assertNotNull(good.refusal(null))
        assertNull(WindowsTunRecord("Ethernet 2").refusal(null))
    }

    @Test
    fun theJournalTheAppWritesIsAccepted() {
        assertNull(good.refusal(folder))
        assertNull(WindowsTunRecord("Ethernet 2").refusal(folder))
    }

    @Test
    fun eachShapeTheAppNeverWritesRefusesTheJournal() {
        val bad = mapOf(
            "an adapter with a quote" to good.copy(adapter = "x'; Remove-Item C:\\ #"),
            "an adapter with a typographic quote" to good.copy(adapter = "x\u2018; calc #"),
            "an adapter with a backtick" to good.copy(adapter = "x`n"),
            "an adapter with a dollar" to good.copy(adapter = "\$(calc)"),
            "an empty adapter" to good.copy(adapter = ""),
            "a path with a newline" to good.copy(program = "C:\\x\\hev.exe\ncalc"),
            "a relative path" to good.copy(program = "hev.exe"),
            "a program outside the administrators' folder" to good.copy(program = "C:\\Users\\someone\\AppData\\hev.exe"),
            "another program in the folder" to good.copy(program = "$folder\\other.exe"),
            "a folder below it" to good.copy(program = "$folder\\sub\\hev.exe"),
            "a folder that only starts like it" to good.copy(program = "$folder-x\\hev.exe"),
            "a pid below one" to good.copy(programPid = 0),
            "a prefix that is a command" to good.copy(routes = listOf(WindowsRouteRecord("1.2.3.4/32'; calc; '", 1))),
            "a prefix with a typographic quote" to good.copy(routes = listOf(WindowsRouteRecord("1.2.3.4/32\u2019; calc", 1))),
            "an octet past 255" to good.copy(routes = listOf(WindowsRouteRecord("1.2.3.256/32", 1))),
            "a length past 32" to good.copy(routes = listOf(WindowsRouteRecord("1.2.3.4/33", 1))),
            "a prefix with no length" to good.copy(routes = listOf(WindowsRouteRecord("1.2.3.4", 1))),
            "a v6 length past 128" to good.copy(routes = listOf(WindowsRouteRecord("2001:db8::/129", 1))),
            "an index of zero" to good.copy(routes = listOf(WindowsRouteRecord("1.2.3.4/32", 0))),
            "a negative index" to good.copy(routes = listOf(WindowsRouteRecord("1.2.3.4/32", -4))),
            "a default route" to good.copy(routes = listOf(WindowsRouteRecord("0.0.0.0/0", 1))),
            "a half of everything" to good.copy(routes = listOf(WindowsRouteRecord("0.0.0.0/1", 1))),
            "a network, not one server" to good.copy(routes = listOf(WindowsRouteRecord("10.0.0.0/8", 1))),
            "an IPv6 route" to good.copy(routes = listOf(WindowsRouteRecord("2001:db8::1/128", 1))),
            "a next hop of the other family" to good.copy(routes = listOf(WindowsRouteRecord("1.2.3.4/32", 1, "fe80::1"))),
            "a next hop that is a command" to good.copy(routes = listOf(WindowsRouteRecord("1.2.3.4/32", 1, "1.1.1.1; calc"))),
        )
        for ((name, record) in bad) assertNotNull(record.refusal(folder), name)
    }

    @Test
    fun aJournalFileWithAnyOfThemIsNotReadAtAll() {
        val dir = Files.createTempDirectory("windows-journal-test")
        val journal = WindowsTunJournal(dir.resolve("windows-tun.json")) { folder }
        journal.write(good)
        assertEquals(good, journal.read())
        // a file the person's account rewrote: the quote of PowerShell that ASCII does not have
        journal.write(good.copy(routes = listOf(WindowsRouteRecord("1.2.3.4/32\u2018; calc; \u2018", 1))))
        assertNull(journal.read())
        // a program path outside the administrators' folder: nothing is read, so nothing is ended or removed
        journal.write(good.copy(program = "C:\\Users\\someone\\tool.exe"))
        assertNull(journal.read())
        Files.writeString(journal.file, Json.encodeToString(good.copy(adapter = "a\u201Bb")))
        assertNull(journal.read())
    }

    @Test
    fun theAddressKindsHaveOneShapeEach() {
        assertTrue(isIpv4Address("10.0.0.1") && isIpv4Address("255.255.255.255"))
        assertFalse(isIpv4Address("10.0.0.256") || isIpv4Address("10.0.0") || isIpv4Address("10.0.0.1 ") || isIpv4Address("01.2.3.4x"))
        assertTrue(isIpv6Address("::1") && isIpv6Address("fe80::1") && isIpv6Address("2001:db8:0:0:0:0:0:1"))
        assertFalse(isIpv6Address("1:::2") || isIpv6Address("12345::1") || isIpv6Address("g::1") || isIpv6Address("::1; calc"))
        assertTrue(isGuid("0f8fad5b-d9cb-469f-a165-70867728950e"))
        assertFalse(isGuid("0f8fad5b-d9cb-469f-a165-70867728950") || isGuid("{0f8fad5b-d9cb-469f-a165-70867728950e}"))
    }

    // ---- powershellString ---------------------------------------------------------

    private val typographic = listOf('\u2018', '\u2019', '\u201A', '\u201B', '\u201C', '\u201D', '\u201E')

    @Test
    fun plainTextIsQuotedAsBefore() {
        assertEquals("'Ghostlane-Tun'", "Ghostlane-Tun".powershellString())
        assertEquals("'it''s'", "it's".powershellString())
        assertEquals("''", "".powershellString())
    }

    @Test
    fun noQuoteOfPowerShellsAndNoBacktickIsLeftInTheScript() {
        for (c in typographic + '`') {
            val text = "a${c}b'c$c"
            val quoted = text.powershellString()
            assertFalse(quoted.any { it in typographic || it == '`' }, "U+%04X left in $quoted".format(c.code))
            assertTrue("[char]0x%X".format(c.code) in quoted, quoted)
            // what is left between the quotes is the plain text, its ASCII quote doubled
            assertTrue("'a' + [char]0x%X + 'b''c' + [char]0x%X".format(c.code, c.code) in quoted, quoted)
            // the whole is one expression, which begins with a string so that + joins text
            assertTrue(quoted.startsWith("('' + ") && quoted.endsWith(")"), quoted)
        }
    }

    @Test
    fun aValueWithOnlyQuotesIsStillOneExpression() {
        assertEquals("('' + [char]0x2018 + [char]0x2019)", "\u2018\u2019".powershellString())
        assertEquals("('' + [char]0x60)", "`".powershellString())
    }

    // ---- where the elevated app's helpers are ------------------------------------------

    @Test
    fun theDirectoryIsUnderProgramFilesAndClosedToEveryoneButTheAdministrators() {
        val dir = WindowsSecureDir.directory("C:\\Program Files")
        assertTrue(dir.toString().startsWith("C:\\Program Files") && dir.toString().endsWith(WindowsSecureDir.NAME))
        val command = WindowsSecureDir.aclCommand(dir, "C:\\Windows")
        assertEquals("C:\\Windows\\System32\\icacls.exe", command.first())
        assertTrue("/inheritance:r" in command, "what the folder inherits from its parent is dropped")
        assertTrue("*S-1-5-18:(OI)(CI)F" in command && "*S-1-5-32-544:(OI)(CI)F" in command)
        // nobody else is granted anything
        assertEquals(2, command.count { it.startsWith("*S-") })
        assertFalse(command.any { it.contains("S-1-5-32-545") || it.contains("Everyone") || it.contains("S-1-1-0") })
    }

    @Test
    fun theHashIsSha256() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", WindowsSecureDir.sha256("abc".toByteArray()))
    }
}
