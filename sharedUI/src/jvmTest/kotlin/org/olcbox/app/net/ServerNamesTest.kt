package org.olcbox.app.net

import kotlinx.coroutines.runBlocking
import org.olcbox.app.net.core.CoreDns
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        for (name in listOf("", ".", "a..b", "a".repeat(64) + ".example", List(26) { "abcdefghi" }.joinToString("."), "localhost", "a.LocalHost.")) {
            assertEquals(emptyList(), ServerNames.ask("127.0.0.1", name, port), name)
        }
        assertEquals(listOf("192.0.2.44"), ServerNames.ask("127.0.0.1", "localhost.example", port))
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

    /** A resolver that filters names says 0.0.0.0 or this machine where another would refuse. */
    @Test fun aStandInIsNoAnswerWhileAnotherKnows() = runBlocking {
        val release = CountDownLatch(1)
        val silent = { release.await(30, TimeUnit.SECONDS); emptyList<String>() }
        try {
            val asked = TimeSource.Monotonic.markNow()
            for (address in listOf("0.0.0.0", "127.0.0.1", "127.0.0.53", "::", "::1", "0:0:0:0:0:0:0:0", "0:0:0:0:0:0:0:1")) {
                val filters = { listOf(address) }
                assertEquals(listOf("192.0.2.2"), ServerNames.firstToKnow(listOf(filters, { listOf("192.0.2.2") }), slowMs = 30_000), address)
                // It is what is said when nobody has better, whoever said it, and past a silence.
                assertEquals(listOf(address), ServerNames.firstToKnow(listOf(filters, { emptyList() }), slowMs = 30_000))
                assertEquals(listOf(address), ServerNames.firstToKnow(listOf({ emptyList() }, filters), slowMs = 30_000))
                assertEquals(listOf(address), ServerNames.firstToKnow(listOf(filters, silent), slowMs = 30_000, giveUpMs = 100))
            }
            assertTrue(asked.elapsedNow() < 15.seconds, "a stub was waited on: ${asked.elapsedNow()}")
        } finally {
            release.countDown()
        }
        for (address in listOf("192.0.2.2", "10.0.0.1", "2001:db8::1", "fe80::1%en0")) assertFalse(ServerNames.standsIn(address), address)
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

    /** The first may answer in the very moment the others are about to be asked: its answer counts, whichever comes first. */
    @Test fun anAnswerAtTheMomentTheOthersAreAskedIsNotLost() = runBlocking {
        repeat(300) { round ->
            val known = ServerNames.firstToKnow(listOf({ Thread.sleep(4); listOf("192.0.2.1") }, { emptyList() }), slowMs = 4)
            assertEquals(listOf("192.0.2.1"), known, "round $round")
        }
    }

    @Test fun aNameNobodyAnswersForIsGivenUpOn() = runBlocking {
        val release = CountDownLatch(1)
        val silent = { release.await(30, TimeUnit.SECONDS); listOf("192.0.2.1") }
        try {
            val asked = TimeSource.Monotonic.markNow()
            assertEquals(emptyList(), ServerNames.firstToKnow(listOf(silent, silent), slowMs = 10, giveUpMs = 200))
            assertTrue(asked.elapsedNow() < 15.seconds, "waited for the silent ones: ${asked.elapsedNow()}")
        } finally {
            release.countDown()
        }
    }

    /** What a resolver at the far end of a connection makes of the questions that come over it, [answer] by [answer]. */
    private fun over(answer: (ByteArray) -> ByteArray): List<String> = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { far ->
        Thread {
            runCatching {
                far.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    while (true) {
                        val query = ByteArray(input.readUnsignedShort()).also(input::readFully)
                        val said = answer(query)
                        socket.getOutputStream().write(byteArrayOf((said.size shr 8).toByte(), said.size.toByte()) + said)
                    }
                }
            }
        }.apply { isDaemon = true }.start()
        Socket(far.inetAddress, far.localPort).use {
            it.soTimeout = 10_000
            ServerNames.askOver(it.getInputStream(), it.getOutputStream(), "server.example")
        }
    }

    @Test fun aNameIsAskedOverAConnectionToo() {
        assertEquals(listOf("192.0.2.44"), over { if (typeOf(it) == 1) reply(it, listOf(v4)) else error("the address is known by then") })
        assertEquals(listOf("2001:db8:0:0:0:0:0:7"), over { reply(it, if (typeOf(it) == 1) emptyList() else listOf(v6)) })
        assertEquals(emptyList(), over { reply(it, emptyList(), code = 3) })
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
        // What the core keeps for its own tun it takes for no resolver, and the config with it.
        val kept = Regex("""coresOwn = \[(.*?)]""").find(swift)!!.groupValues[1].split(',').map { it.trim().trim('"') }
        assertEquals(2, kept.size)
        for (direct in listOf(DirectDns.Servers(kept + "192.0.2.53"), DirectDns.Servers(listOf("192.0.2.53")))) {
            assertEquals(listOf("192.0.2.53") + RoutingDefaults.PUBLIC_DNS, CoreDns.directResolvers(direct))
        }
    }
}
