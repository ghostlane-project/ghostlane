package org.olcbox.app.net

import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The tunnel's own server is found when the network's resolver refuses, fails or keeps silent, with nobody's silence waited out. */
class ServerNamesTest {
    private val sockets = mutableListOf<DatagramSocket>()

    @AfterTest fun close() = sockets.forEach { it.close() }

    /** A resolver on loopback that says what [answer] gives for a query, or nothing; its port. */
    private fun resolver(answer: (ByteArray) -> ByteArray?): Int {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).also { sockets += it }
        Thread {
            while (!socket.isClosed) {
                val packet = DatagramPacket(ByteArray(512), 512)
                runCatching { socket.receive(packet) }.getOrElse { return@Thread }
                answer(packet.data.copyOf(packet.length))?.let { runCatching { socket.send(DatagramPacket(it, it.size, packet.socketAddress)) } }
            }
        }.apply { isDaemon = true }.start()
        return socket.localPort
    }

    private fun typeOf(query: ByteArray) = query[query.size - 3].toInt()

    /** The answer to [query]: a CNAME, then [records] of the type asked, their name a pointer. */
    private fun reply(query: ByteArray, records: List<ByteArray>, code: Int = 0): ByteArray = ByteArrayOutputStream().apply {
        write(query, 0, 2)
        write(byteArrayOf(0x81.toByte(), (0x80 or code).toByte(), 0, 1, 0, (records.size + 1).toByte(), 0, 0, 0, 0))
        write(query, 12, query.size - 12)
        write(byteArrayOf(0xc0.toByte(), 12, 0, 5, 0, 1, 0, 0, 0, 60, 0, 5, 3) + "cdn".encodeToByteArray() + byteArrayOf(0))
        for (data in records) write(byteArrayOf(0xc0.toByte(), 12, 0, typeOf(query).toByte(), 0, 1, 0, 0, 0, 60, 0, data.size.toByte()) + data)
    }.toByteArray()

    private val v4 = byteArrayOf(192.toByte(), 0, 2, 44)
    private val v6 = byteArrayOf(0x20, 1, 0x0d, 0xb8.toByte()) + ByteArray(11) + byteArrayOf(7)

    @Test fun theAddressIsReadPastACname() {
        val port = resolver { if (typeOf(it) == 1) reply(it, listOf(v4)) else reply(it, listOf(v6)) }
        assertEquals(listOf("192.0.2.44"), ServerNames.ask("127.0.0.1", "server.example", port))
        val only6 = resolver { reply(it, if (typeOf(it) == 1) emptyList() else listOf(v6)) }
        assertEquals(listOf("2001:db8:0:0:0:0:0:7"), ServerNames.ask("127.0.0.1", "server.example", only6))
    }

    @Test fun aRefusalIsNotWaitedOnAndSilenceIsAskedAgain() {
        val asked = TimeSource.Monotonic.markNow()
        for (code in listOf(2, 3, 5)) {
            assertEquals(emptyList(), ServerNames.ask("127.0.0.1", "server.example", resolver { reply(it, emptyList(), code) }))
        }
        assertTrue(asked.elapsedNow() < 1.seconds, "a no was waited on: ${asked.elapsedNow()}")
        val questions = AtomicInteger()
        val dropsTheFirst = resolver { if (questions.incrementAndGet() <= 2) null else reply(it, listOf(v4)) }
        assertEquals(listOf("192.0.2.44"), ServerNames.ask("127.0.0.1", "server.example", dropsTheFirst))
    }

    @Test fun theSocketIsHandedOverBeforeItAsks() {
        val port = resolver { reply(it, listOf(v4)) }
        var handed = false
        ServerNames.ask("127.0.0.1", "server.example", port) { handed = !it.isConnected }
        assertTrue(handed, "a socket that is connected can no longer be bound to a network")
        assertEquals(emptyList(), ServerNames.ask("127.0.0.1", "server.example", port) { error("no such network") })
    }

    @Test fun whatCannotBeAskedIsNotAsked() {
        val port = resolver { reply(it, listOf(v4)) }
        for (name in listOf("", ".", "a..b", "a".repeat(64) + ".example", List(26) { "abcdefghi" }.joinToString("."))) {
            assertEquals(emptyList(), ServerNames.ask("127.0.0.1", name, port), name)
        }
        assertEquals(emptyList(), ServerNames.ask("localhost", "server.example", port), "a resolver given by name")
    }

    @Test fun anAnswerIsReadAndNothingElse() {
        val query = ServerNames.query("server.example", 1, 0x4242)
        val answer = reply(query, listOf(v4))
        assertEquals(listOf("192.0.2.44"), ServerNames.addresses(answer, 0x4242, 1))
        assertNull(ServerNames.addresses(answer, 0x4243, 1), "another query's id")
        assertNull(ServerNames.addresses(answer, 0x4242, 28), "the answer to A is not the one to AAAA")
        assertNull(ServerNames.addresses(query, 0x4242, 1), "a query is no answer")
        // Cut anywhere, it is read as far as it goes and never past.
        for (length in answer.indices) {
            val cut = ServerNames.addresses(answer.copyOf(length), 0x4242, 1)
            assertTrue(cut.isNullOrEmpty(), "cut at $length: $cut")
        }
    }

    @Test fun anIpv4AddressIsPreferred() {
        assertEquals("192.0.2.1", ServerNames.pick(listOf("2001:db8::1", "192.0.2.1")))
        assertEquals("2001:db8::1", ServerNames.pick(listOf("2001:db8::1")))
        assertEquals("fe80::1", ServerNames.pick(listOf("fe80::1%en0")))
        assertNull(ServerNames.pick(emptyList()))
    }

    @Test fun theFirstIsAskedAloneWhileItAnswers() = runBlocking {
        val others = AtomicInteger()
        val other = { others.incrementAndGet(); listOf("192.0.2.2") }
        assertEquals(listOf("192.0.2.1"), ServerNames.firstToKnow(listOf({ listOf("192.0.2.1") }, other), slowMs = 30_000))
        assertEquals(0, others.get())
    }

    @Test fun theOthersAreAskedAtOnceWhenItKnowsNothingOrFails() = runBlocking {
        val asked = TimeSource.Monotonic.markNow()
        for (first in listOf({ emptyList<String>() }, { error("no such host") })) {
            assertEquals(listOf("192.0.2.2"), ServerNames.firstToKnow(listOf(first, { emptyList() }, { listOf("192.0.2.2") }), slowMs = 30_000))
        }
        assertEquals(emptyList(), ServerNames.firstToKnow(listOf({ emptyList() }, { emptyList() }), slowMs = 30_000))
        assertEquals(emptyList(), ServerNames.firstToKnow(emptyList()))
        assertTrue(asked.elapsedNow() < 15.seconds, "a no was waited on: ${asked.elapsedNow()}")
    }

    @Test fun nobodysSilenceIsWaitedOut() = runBlocking {
        val release = CountDownLatch(1)
        val silent = { release.await(30, TimeUnit.SECONDS); emptyList<String>() }
        try {
            val asked = TimeSource.Monotonic.markNow()
            assertEquals(listOf("192.0.2.2"), ServerNames.firstToKnow(listOf(silent, silent, { listOf("192.0.2.2") })))
            assertTrue(asked.elapsedNow() < 15.seconds, "waited for the silent ones: ${asked.elapsedNow()}")
            // Slow is not silent: the first may still be the one to know.
            assertEquals(listOf("192.0.2.1"), ServerNames.firstToKnow(listOf({ Thread.sleep(300); listOf("192.0.2.1") }, { emptyList() }), slowMs = 10))
        } finally {
            release.countDown()
        }
    }

    /** The iPhone's extension links no Kotlin and keeps its own copies. */
    @Test fun theIphoneHasTheSameResolversAndPlaceholders() {
        val swift = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "iosApp/PacketTunnel/DirectResolver.swift") }
            .first { it.isFile }.readText()
        fun constant(name: String) = Regex("static let $name = \"([^\"]*)\"").find(swift)!!.groupValues[1]
        assertEquals(RoutingDefaults.DIRECT_DNS_PLACEHOLDER, constant("placeholder"))
        assertEquals(RoutingDefaults.DIRECT_DNS_SECOND_PLACEHOLDER, constant("secondPlaceholder"))
        assertEquals(RoutingDefaults.DIRECT_DNS_FALLBACK, constant("fallback"))
        val list = Regex("""publicResolvers = \[(.*?)]""", RegexOption.DOT_MATCHES_ALL).find(swift)!!.groupValues[1]
            .split(',').map { it.trim().trim('"') }.filter { it.isNotEmpty() }
            .map { if (it == "fallback") constant("fallback") else it }
        assertEquals(RoutingDefaults.PUBLIC_DNS, list)
    }
}
