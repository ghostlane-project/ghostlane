package org.olcbox.app.net

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.IDN
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import kotlin.random.Random

/**
 * The address of the tunnel's own server, whose name is asked outside any
 * tunnel: of the network's own resolver, and of the others at once when that
 * one does not know it or keeps silent ([firstToKnow]). The iPhone's extension
 * does the same (`HostPin.lookup`), and the core for the names that go past the
 * tunnel ([RoutingDefaults.PUBLIC_DNS]).
 */
internal object ServerNames {
    /** How long the first asked is waited for before the others are asked beside it. */
    const val SLOW_MS = 400L

    /** How long a name nobody has answered for is waited for: a system resolver can take a minute to give up. */
    const val GIVE_UP_MS = 5_000L

    private const val TRY_MS = 1_500
    private const val TRIES = 2
    private const val TYPE_A = 1
    private const val TYPE_AAAA = 28

    /**
     * What the first of [askers] to know anything said. The first of the list
     * is asked alone; when it knows nothing, or has said nothing for [slowMs],
     * the rest are asked at once beside it. Empty when nobody knows, or nobody
     * has said anything for [giveUpMs]. Each asks in a job of no one's, as
     * [abandonable] does: one that lost ends by itself.
     *
     * Nothing but stand-ins ([standsIn]) is no knowledge: a resolver that
     * filters names says that where another would refuse. It is what is said
     * when nobody has better, for a name that is this machine's own.
     */
    suspend fun firstToKnow(
        askers: List<() -> List<String>>,
        slowMs: Long = SLOW_MS,
        giveUpMs: Long = GIVE_UP_MS
    ): List<String> {
        var standIns = emptyList<String>()
        return withTimeoutOrNull(giveUpMs) {
            firstOf(askers, slowMs) { answer ->
                val known = answer.any { !standsIn(it) }
                if (!known && standIns.isEmpty()) standIns = answer
                known
            }
        } ?: standIns
    }

    /** What the first of [askers] whose answer is [known] said, or null when nobody's is. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun firstOf(
        askers: List<() -> List<String>>,
        slowMs: Long,
        known: (List<String>) -> Boolean
    ): List<String>? {
        val said = Channel<List<String>>(Channel.UNLIMITED)
        var waiting = 0
        fun start(some: List<() -> List<String>>) = some.forEach { asker ->
            waiting++
            abandoned { said.trySend(runCatching(asker).getOrDefault(emptyList())) }
        }
        start(askers.take(1))
        if (waiting > 0) {
            // Not a receive under a time limit: one cut short may have taken the answer with it.
            val answer = select<List<String>?> {
                said.onReceive { it }
                onTimeout(slowMs) { null }
            }
            if (answer != null) {
                waiting--
                if (known(answer)) return answer
            }
        }
        start(askers.drop(1))
        while (waiting > 0) {
            val answer = said.receive()
            waiting--
            if (known(answer)) return answer
        }
        return null
    }

    /** Whether [address] is nobody's server: 0.0.0.0 or this machine, in either family. */
    fun standsIn(address: String): Boolean = runCatching {
        InetAddress.getByName(address.substringBefore('%')).let { it.isAnyLocalAddress || it.isLoopbackAddress }
    }.getOrDefault(false)

    /** The first IPv4 address of [answers], else the first, without a zone. */
    fun pick(answers: List<String>): String? {
        val bare = answers.map { it.substringBefore('%') }.filter { it.isNotBlank() }
        return bare.firstOrNull { runCatching { InetAddress.getByName(it) is Inet4Address }.getOrDefault(false) }
            ?: bare.firstOrNull()
    }

    /**
     * [host]'s addresses from the resolver at [server] (an address), by
     * datagram to its [port] from a socket [bind] has been handed: its IPv4
     * ones, which every caller prefers, or its IPv6 ones when it has no other.
     * Empty when the resolver knows none, refuses or keeps silent.
     */
    fun ask(server: String, host: String, port: Int = 53, bind: (DatagramSocket) -> Unit = {}): List<String> =
        runCatching {
            require(server.any { it == '.' || it == ':' } && server.substringBefore('%').all { it in "0123456789abcdefABCDEF.:" }) {
                "a resolver given by name is never looked up here"
            }
            DatagramSocket().use { socket ->
                bind(socket)
                socket.connect(InetSocketAddress(InetAddress.getByName(server), port))
                exchange(socket, host)
            }
        }.getOrDefault(emptyList())

    /**
     * [ask] over a connection, where each message comes after its length: what
     * [input] and [output] lead to answers for [host].
     */
    fun askOver(input: InputStream, output: OutputStream, host: String): List<String> {
        val reader = DataInputStream(input)
        for (type in listOf(TYPE_A, TYPE_AAAA)) {
            val id = Random.nextInt(0x10000)
            val query = query(host, type, id)
            output.write(byteArrayOf((query.size shr 8).toByte(), query.size.toByte()) + query)
            output.flush()
            val message = ByteArray(reader.readUnsignedShort()).also(reader::readFully)
            addresses(message, id, type)?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return emptyList()
    }

    private fun exchange(socket: DatagramSocket, host: String): List<String> {
        val ids = Random.nextInt(0x10000).let { mapOf(TYPE_A to it, TYPE_AAAA to (it xor 1)) }
        val answers = mutableMapOf<Int, List<String>>()
        repeat(TRIES) {
            for ((type, id) in ids) if (type !in answers) {
                val query = query(host, type, id)
                socket.send(DatagramPacket(query, query.size))
            }
            val until = System.nanoTime() + TRY_MS * 1_000_000L
            while (answers.size < ids.size) {
                val left = (until - System.nanoTime()) / 1_000_000L
                if (left <= 0) break
                socket.soTimeout = left.toInt()
                val packet = DatagramPacket(ByteArray(4096), 4096)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    break
                }
                val message = packet.data.copyOf(packet.length)
                for ((type, id) in ids) addresses(message, id, type)?.let { answers[type] = it }
                answers[TYPE_A]?.takeIf { it.isNotEmpty() }?.let { return it }
            }
            if (answers.size == ids.size) return answers.getValue(TYPE_AAAA)
        }
        return answers[TYPE_AAAA].orEmpty()
    }

    /** One question of class IN, recursion asked. Throws for a name that cannot be written, or is this machine's own. */
    internal fun query(host: String, type: Int, id: Int): ByteArray {
        val name = IDN.toASCII(host.removeSuffix("."), IDN.ALLOW_UNASSIGNED)
        require(!name.substringAfterLast('.').equals("localhost", ignoreCase = true)) { "no resolver's to answer" }
        val out = ByteArrayOutputStream()
        fun word(value: Int) { out.write(value shr 8); out.write(value) }
        word(id); word(0x0100); word(1); word(0); word(0); word(0)
        require(name.length in 1..253) { "not a host name" }
        for (label in name.split('.')) {
            require(label.length in 1..63) { "not a host name" }
            out.write(label.length)
            out.write(label.encodeToByteArray())
        }
        out.write(0); word(type); word(1)
        return out.toByteArray()
    }

    /**
     * The addresses of [type] in [message], the answer to the question [id]:
     * empty when the resolver has none or refuses, null when it is no answer
     * to that question.
     */
    internal fun addresses(message: ByteArray, id: Int, type: Int): List<String>? {
        fun word(at: Int) = (message[at].toInt() and 0xff shl 8) or (message[at + 1].toInt() and 0xff)
        if (message.size < 12 || word(0) != id || word(2) and 0x8000 == 0 || word(4) != 1) return null
        var at = skipName(message, 12) ?: return null
        if (at + 4 > message.size || word(at) != type) return null
        at += 4
        if (word(2) and 0xf != 0) return emptyList()
        val found = mutableListOf<String>()
        repeat(word(6)) {
            val record = skipName(message, at) ?: return found
            if (record + 10 > message.size) return found
            val data = record + 10
            val length = word(record + 8)
            if (data + length > message.size) return found
            val size = if (type == TYPE_A) 4 else 16
            if (word(record) == type && word(record + 2) == 1 && length == size) {
                InetAddress.getByAddress(message.copyOfRange(data, data + length)).hostAddress?.let { found += it }
            }
            at = data + length
        }
        return found
    }

    /** The index past the name at [from], a pointer ending it unfollowed; null when it runs past the end. */
    private fun skipName(message: ByteArray, from: Int): Int? {
        var at = from
        while (at < message.size) {
            val length = message[at].toInt() and 0xff
            when {
                length == 0 -> return at + 1
                length and 0xc0 == 0xc0 -> return (at + 2).takeIf { it <= message.size }
                length and 0xc0 != 0 -> return null
                else -> at += 1 + length
            }
        }
        return null
    }
}
