package org.olcbox.app.crypt

/**
 * X25519 (RFC 7748), after TweetNaCl: numbers modulo 2^255 - 19 in sixteen limbs
 * of sixteen bits. Written here because Android has it from 12 on only, and the
 * platforms' own would be three more pieces of code to hold to one another.
 *
 * It opens [HiddenLinks] and nothing else. That key is in every copy of the app,
 * so there is no secret for the time a step takes to tell.
 */
internal object X25519 {
    const val SIZE = 32

    /** The point every public key is a multiple of. */
    private val BASE = ByteArray(SIZE).also { it[0] = 9 }

    fun publicKey(private: ByteArray): ByteArray = multiply(private, BASE)

    fun multiply(scalar: ByteArray, point: ByteArray): ByteArray {
        require(scalar.size == SIZE && point.size == SIZE) { "an X25519 key is 32 bytes" }
        val bits = IntArray(SIZE) { scalar[it].toInt() and 0xff }
        bits[0] = bits[0] and 248
        bits[31] = (bits[31] and 127) or 64
        val x = unpack(point)
        var a = number(1)
        var b = x.copyOf()
        var c = number(0)
        var d = number(1)
        for (at in 254 downTo 0) {
            val swap = (bits[at shr 3] shr (at and 7)) and 1 == 1
            if (swap) { a = b.also { b = a }; c = d.also { d = c } }
            val e = add(a, c)
            val f = subtract(a, c)
            val g = add(b, d)
            val h = subtract(b, d)
            val ee = times(e, e)
            val ff = times(f, f)
            val fg = times(f, g)
            val eh = times(h, e)
            val sum = add(fg, eh)
            val difference = subtract(fg, eh)
            val gap = subtract(ee, ff)
            a = times(ee, ff)
            b = times(sum, sum)
            c = times(gap, add(times(gap, A24), ee))
            d = times(times(difference, difference), x)
            if (swap) { a = b.also { b = a }; c = d.also { d = c } }
        }
        return pack(times(a, inverse(c)))
    }

    private const val LIMBS = 16
    private val A24 = number(121665)

    private fun number(value: Long) = LongArray(LIMBS).also { it[0] = value and 0xffff; it[1] = value shr 16 }

    private fun add(a: LongArray, b: LongArray) = LongArray(LIMBS) { a[it] + b[it] }

    private fun subtract(a: LongArray, b: LongArray) = LongArray(LIMBS) { a[it] - b[it] }

    private fun times(a: LongArray, b: LongArray): LongArray {
        val wide = LongArray(2 * LIMBS)
        for (i in 0 until LIMBS) for (j in 0 until LIMBS) wide[i + j] += a[i] * b[j]
        // 2^256 is 38 here.
        return LongArray(LIMBS) { wide[it] + 38 * wide[it + LIMBS] }.also { carry(it); carry(it) }
    }

    private fun carry(n: LongArray) {
        for (i in 0 until LIMBS) {
            val over = n[i] shr 16
            n[i] -= over shl 16
            if (i < LIMBS - 1) n[i + 1] += over else n[0] += 38 * over
        }
    }

    /** To the power 2^255 - 21, which is one over [n]. */
    private fun inverse(n: LongArray): LongArray {
        var out = n
        for (bit in 253 downTo 0) {
            out = times(out, out)
            if (bit != 2 && bit != 4) out = times(out, n)
        }
        return out
    }

    private fun unpack(bytes: ByteArray): LongArray =
        LongArray(LIMBS) { (bytes[2 * it].toLong() and 0xff) or ((bytes[2 * it + 1].toLong() and 0xff) shl 8) }
            .also { it[LIMBS - 1] = it[LIMBS - 1] and 0x7fff }

    private fun pack(n: LongArray): ByteArray {
        var out = n.copyOf()
        repeat(3) { carry(out) }
        // Twice the modulus fits in the limbs: it is taken off for as long as it can be.
        repeat(2) {
            val less = LongArray(LIMBS)
            var borrow = 0L
            for (i in 0 until LIMBS) {
                val limb = out[i] - (if (i == 0) 0xffed else if (i == LIMBS - 1) 0x7fff else 0xffff) - borrow
                borrow = (limb shr 16) and 1
                less[i] = limb and 0xffff
            }
            if (borrow == 0L) out = less
        }
        return ByteArray(SIZE) { (out[it / 2] shr (8 * (it % 2))).toByte() }
    }
}
