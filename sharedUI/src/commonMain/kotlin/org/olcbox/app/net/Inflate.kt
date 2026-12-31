package org.olcbox.app.net

/**
 * Unpacks a zlib stream (RFC 1950, its body RFC 1951). The common code has
 * nothing that does, and what is read with it is a key somebody added: small,
 * and never trusted.
 */
internal object Inflate {
    private class Broken : Exception()

    /**
     * What the stream in [data] from [at] on holds. Null when it is no such
     * stream, is cut short, does not match its checksum or holds more than
     * [most] bytes. [spent] is told how much was unpacked of it, read or not.
     */
    fun zlib(data: ByteArray, at: Int, most: Int, spent: (Int) -> Unit = {}): ByteArray? {
        if (!isZlib(data, at)) return null
        val out = Out(most)
        return try {
            val bits = Bits(data, at + 2)
            do {
                val last = bits.take(1) == 1
                when (bits.take(2)) {
                    0 -> stored(bits, out)
                    1 -> packed(bits, out, FIXED_LITERALS, FIXED_DISTANCES)
                    2 -> {
                        val (literals, distances) = codesOf(bits)
                        packed(bits, out, literals, distances)
                    }
                    else -> throw Broken()
                }
            } while (!last)
            bits.align()
            val sum = (0 until 4).fold(0u) { sum, _ -> (sum shl 8) or bits.take(8).toUInt() }
            out.bytes().takeIf { adler(it) == sum }
        } catch (_: Broken) {
            null
        } finally {
            spent(out.size)
        }
    }

    /** Whether [data] has the head of a zlib stream at [at]: deflate, no dictionary, and its check. */
    fun isZlib(data: ByteArray, at: Int): Boolean {
        if (at < 0 || data.size < at + 6) return false
        val method = data[at].toInt() and 0xff
        val flags = data[at + 1].toInt() and 0xff
        return method and 0x0f == 8 && method shr 4 <= 7 && flags and 0x20 == 0 && (method * 256 + flags) % 31 == 0
    }

    private class Bits(private val data: ByteArray, private var at: Int) {
        private var held = 0
        private var count = 0

        fun take(wanted: Int): Int {
            while (count < wanted) {
                if (at >= data.size) throw Broken()
                held = held or ((data[at++].toInt() and 0xff) shl count)
                count += 8
            }
            val value = held and ((1 shl wanted) - 1)
            held = held ushr wanted
            count -= wanted
            return value
        }

        /** On to the edge of the next byte. */
        fun align() {
            held = 0
            count = 0
        }
    }

    private class Out(private val most: Int) {
        private var held = ByteArray(minOf(most, 4096))
        var size = 0
            private set

        fun add(byte: Int) {
            if (size == most) throw Broken()
            if (size == held.size) held = held.copyOf(minOf(most.toLong(), size * 2L).toInt())
            held[size++] = byte.toByte()
        }

        fun repeat(back: Int, length: Int) {
            if (back > size) throw Broken()
            repeat(length) { add(held[size - back].toInt()) }
        }

        fun bytes(): ByteArray = held.copyOf(size)
    }

    /** A Huffman code, from the length of each symbol's code; a length of 0 is a symbol without one. */
    private class Codes(lengths: List<Int>) {
        private val count = IntArray(MOST_BITS + 1)
        private val symbols: List<Int>

        init {
            lengths.forEach { count[it]++ }
            count[0] = 0
            var left = 1
            for (length in 1..MOST_BITS) {
                left = left * 2 - count[length]
                if (left < 0) throw Broken()
            }
            symbols = lengths.indices.filter { lengths[it] > 0 }.sortedBy { lengths[it] }
        }

        /** One symbol: the codes of a length follow each other, and those of the next begin where they end. */
        fun next(bits: Bits): Int {
            var code = 0
            var first = 0
            var index = 0
            for (length in 1..MOST_BITS) {
                code = code or bits.take(1)
                val here = count[length]
                if (code - first < here) return symbols[index + code - first]
                index += here
                first = (first + here) shl 1
                code = code shl 1
            }
            throw Broken()
        }
    }

    private fun stored(bits: Bits, out: Out) {
        bits.align()
        val length = bits.take(16)
        if (length xor 0xffff != bits.take(16)) throw Broken()
        repeat(length) { out.add(bits.take(8)) }
    }

    private fun packed(bits: Bits, out: Out, literals: Codes, distances: Codes) {
        while (true) {
            val symbol = literals.next(bits)
            when {
                symbol < END -> out.add(symbol)
                symbol == END -> return
                else -> {
                    val at = symbol - END - 1
                    if (at >= LENGTHS.size) throw Broken()
                    val length = LENGTHS[at] + bits.take(LENGTH_BITS[at])
                    val far = distances.next(bits)
                    if (far >= DISTANCES.size) throw Broken()
                    out.repeat(DISTANCES[far] + bits.take(DISTANCE_BITS[far]), length)
                }
            }
        }
    }

    /** The two codes a block of its own codes begins with, their lengths themselves in a code. */
    private fun codesOf(bits: Bits): Pair<Codes, Codes> {
        val literals = bits.take(5) + 257
        val distances = bits.take(5) + 1
        val said = IntArray(ORDER.size)
        repeat(bits.take(4) + 4) { said[ORDER[it]] = bits.take(3) }
        if (literals > 286 || distances > 30) throw Broken()
        val lengthCodes = Codes(said.asList())
        val lengths = ArrayList<Int>(literals + distances)
        while (lengths.size < literals + distances) {
            val symbol = lengthCodes.next(bits)
            when (symbol) {
                16 -> {
                    val before = lengths.lastOrNull() ?: throw Broken()
                    repeat(3 + bits.take(2)) { lengths += before }
                }
                17 -> repeat(3 + bits.take(3)) { lengths += 0 }
                18 -> repeat(11 + bits.take(7)) { lengths += 0 }
                else -> lengths += symbol
            }
        }
        if (lengths.size > literals + distances || lengths[END] == 0) throw Broken()
        return Codes(lengths.subList(0, literals)) to Codes(lengths.subList(literals, lengths.size))
    }

    private fun adler(bytes: ByteArray): UInt {
        var a = 1
        var b = 0
        for (byte in bytes) {
            a = (a + (byte.toInt() and 0xff)) % 65521
            b = (b + a) % 65521
        }
        return (b.toUInt() shl 16) or a.toUInt()
    }

    private const val MOST_BITS = 15
    private const val END = 256
    private val LENGTHS = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
    private val LENGTH_BITS = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    private val DISTANCES = intArrayOf(
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769,
        1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
    )
    private val DISTANCE_BITS = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
    private val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
    private val FIXED_LITERALS = Codes(List(144) { 8 } + List(112) { 9 } + List(24) { 7 } + List(8) { 8 })
    private val FIXED_DISTANCES = Codes(List(30) { 5 })
}
