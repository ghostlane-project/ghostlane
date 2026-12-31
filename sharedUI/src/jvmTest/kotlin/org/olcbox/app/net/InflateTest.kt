package org.olcbox.app.net

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** JVM-only: the unpacker held to what the platform's own zlib packs. */
class InflateTest {
    private fun packed(data: ByteArray, level: Int, strategy: Int): ByteArray {
        val deflater = Deflater(level)
        deflater.setStrategy(strategy)
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val piece = ByteArray(8192)
        while (!deflater.finished()) out.write(piece, 0, deflater.deflate(piece))
        deflater.end()
        return out.toByteArray()
    }

    private val random = Random(7)

    /** Bytes that do not pack, that pack well, and in between: each kind of block comes of them. */
    private val samples = listOf(
        ByteArray(0), byteArrayOf(1), random.nextBytes(300), random.nextBytes(200_000), ByteArray(100_000),
        "a key like any other, a key like any other; ".repeat(3000).encodeToByteArray(),
        ByteArray(150_000) { (it * it shr 7).toByte() },
        ByteArray(90_000) { if (random.nextInt(9) == 0) random.nextInt().toByte() else (it % 61).toByte() },
    )

    @Test fun whatZlibPacksIsUnpacked() {
        for (data in samples) {
            for (level in 0..9) {
                for (strategy in listOf(Deflater.DEFAULT_STRATEGY, Deflater.FILTERED, Deflater.HUFFMAN_ONLY)) {
                    val stream = byteArrayOf(9, 9, 9) + packed(data, level, strategy)
                    assertContentEquals(data, Inflate.zlib(stream, 3, data.size), "${data.size} bytes, level $level, $strategy")
                }
            }
        }
    }

    @Test fun aStreamThatHoldsMoreThanIsAskedForIsNone() {
        val data = ByteArray(1_000_000)
        val stream = packed(data, 9, Deflater.DEFAULT_STRATEGY)
        assertNull(Inflate.zlib(stream, 0, data.size - 1))
        assertNotNull(Inflate.zlib(stream, 0, data.size))
    }

    @Test fun aStreamCutShortOrChangedIsNone() {
        val data = samples[5].copyOf(4000)
        val stream = packed(data, 9, Deflater.DEFAULT_STRATEGY)
        for (length in stream.indices) assertNull(Inflate.zlib(stream.copyOf(length), 0, 1 shl 20), "$length of ${stream.size}")
        var read = 0
        repeat(5000) {
            val at = random.nextInt(stream.size)
            val changed = stream.copyOf().also { bytes -> bytes[at] = (bytes[at].toInt() xor (1 shl random.nextInt(8))).toByte() }
            // Some bits say nothing: the level in the head, and what fills the last byte before the checksum.
            Inflate.zlib(changed, 0, 1 shl 20)?.let { bytes ->
                assertContentEquals(data, bytes, "byte $at")
                read++
            }
        }
        assertTrue(read < 500, "$read of 5000 changes were not noticed")
        repeat(20_000) { Inflate.zlib(byteArrayOf(0x78, 0x9c.toByte()) + random.nextBytes(random.nextInt(60)), 0, 1 shl 16) }
    }
}
