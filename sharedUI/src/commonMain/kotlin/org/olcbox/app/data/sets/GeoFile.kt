package org.olcbox.app.data.sets

import kotlinx.io.Sink
import org.olcbox.app.data.model.NamePattern

/** A geodata file that is not one, or that goes past what the app reads of it. */
internal class GeoFileException(
    message: String,
    /** The next answer will be the same: the file is not one, not there, or too large. */
    val lasting: Boolean = true
) : Exception(message)

/** Bytes as they come: how many were put in [into] from [offset], at most [length], or -1 at the end. */
internal fun interface ByteStream {
    suspend fun read(into: ByteArray, offset: Int, length: Int): Int
}

/** Where the records of the wanted entries go, one at a time, as the file comes. */
internal interface GeoRecordSink {
    /** One record of the entry [code]: [bytes] from [from] to [to], to be read only until this returns. */
    fun record(code: String, bytes: ByteArray, from: Int, to: Int)

    /** The entry [code] means every address but the ones it lists (`reverse_match`); it may say so last. */
    fun reversed(code: String) {}

    /** The entry [code] stops being one half way: what came of it is not all of it. */
    fun broken(code: String) {}
}

/**
 * Takes named entries out of a geosite or geoip file (v2fly's `GeoSiteList`
 * and `GeoIPList`) while it is being downloaded, and hands their records to
 * [into] as they come: no entry is ever held, however large.
 *
 * Such a file is one entry after another, each behind its length and beginning
 * with its name, so an entry nobody asked for is passed over without being
 * read, and nothing after the last one asked for is read. Where the server
 * serves a file from an offset, a large entry is not even downloaded: [read]
 * returns false and the next request begins at [position]. Files people use
 * are 95 MB of which one profile wants six, or one of 43 MB.
 */
internal class GeoCutter(
    codes: Set<String>,
    private val into: GeoRecordSink,
    private val limits: Limits = Limits()
) {
    data class Limits(
        /** The largest entry taken. */
        val entry: Int = 64 * 1024 * 1024,
        /** All that is taken of one file. */
        val kept: Int = 128 * 1024 * 1024,
        /** All that is read of one file, over every request. */
        val read: Long = 128L * 1024 * 1024,
        /** The least there must be left of an entry for a new request to be cheaper than reading on. */
        val jump: Long = 768L * 1024
    )

    private val wanted = codes.mapTo(mutableSetOf()) { it.uppercase() }
    private var kept = 0L
    private var read = 0L

    /** Where the next entry begins: where a request that goes on from here starts. */
    var position: Long = 0
        private set

    /**
     * Reads on from [position], where [stream] begins. True when there is
     * nothing left to look for or nothing left to read; false when the rest is
     * wanted from the new [position], which happens only where [canJump].
     */
    suspend fun read(stream: ByteStream, canJump: Boolean): Boolean {
        val input = Input(stream)
        while (wanted.isNotEmpty()) {
            val tag = input.byteOrEnd()
            if (tag < 0) return true
            if (tag != ENTRY_TAG) throw GeoFileException("not a geodata file")
            val length = input.length()
            if (length < 0 || length > MAX_ENTRY) throw GeoFileException("an entry of an impossible length")
            val end = input.taken + length
            val code = input.code(end)
            val left = end - input.taken
            if (left < 0) throw GeoFileException("an entry shorter than its name")
            val asked = code != null && wanted.remove(code)
            if (code != null && asked && left <= limits.entry && kept + left <= limits.kept) {
                kept += left
                input.records(code, end)
            } else if (wanted.isEmpty()) {
                // The last one asked for is too large to carry: known, and left out.
                return true
            } else if (canJump && left - input.buffered >= limits.jump) {
                position += end
                return false
            } else {
                input.skip(left)
            }
        }
        return true
    }

    /** The stream behind a buffer, counted. A record stands in the buffer whole. */
    private inner class Input(private val stream: ByteStream) {
        private val buffer = ByteArray(MAX_RECORD)
        private var from = 0
        private var to = 0

        /** Bytes taken out of this stream. */
        var taken = 0L
            private set
        val buffered: Int get() = to - from

        /** Whether the number [number] read last was one. */
        private var whole = false

        /** Puts the next [count] bytes, no more than the buffer holds, side by side in it. */
        private suspend fun gather(count: Int) {
            if (to - from >= count) return
            buffer.copyInto(buffer, 0, from, to)
            to -= from
            from = 0
            while (to < count) {
                val got = stream.read(buffer, to, buffer.size - to)
                if (got < 0) throw cutShort()
                tally(got)
                to += got
            }
        }

        private suspend fun fill(): Boolean {
            if (from < to) return true
            from = 0
            to = 0
            while (true) {
                val got = stream.read(buffer, 0, buffer.size)
                if (got < 0) return false
                if (got == 0) continue
                tally(got)
                to = got
                return true
            }
        }

        private fun tally(bytes: Int) {
            read += bytes
            if (read > limits.read) throw GeoFileException("the file is larger than the app reads")
        }

        suspend fun byteOrEnd(): Int {
            if (!fill()) return -1
            taken++
            return buffer[from++].toInt() and 0xff
        }

        private suspend fun byte(): Int = byteOrEnd().also { if (it < 0) throw cutShort() }

        suspend fun length(): Long {
            var value = 0L
            var shift = 0
            while (shift < 64) {
                val byte = byte()
                value = value or ((byte and 0x7f).toLong() shl shift)
                if (byte < 0x80) return value
                shift += 7
            }
            throw GeoFileException("a length that does not end")
        }

        /** The name of the entry that ends at [end], when it begins with one. */
        suspend fun code(end: Long): String? {
            if (taken >= end || byte() != CODE_TAG) return null
            val length = length()
            if (length !in 0..MAX_CODE || taken + length > end) return null
            gather(length.toInt())
            val code = buffer.decodeToString(from, from + length.toInt()).uppercase()
            pass(length.toInt())
            return code
        }

        private fun pass(count: Int) {
            from += count
            taken += count
        }

        /** A number out of the buffer, no further than [end]. */
        private fun number(end: Long): Long {
            var value = 0L
            var shift = 0
            whole = false
            while (taken < end && shift < 64) {
                val byte = buffer[from++].toInt()
                taken++
                value = value or ((byte and 0x7f).toLong() shl shift)
                if (byte >= 0) {
                    whole = true
                    break
                }
                shift += 7
            }
            return value
        }

        /**
         * Hands on the records of the entry [code], which ends at [end]. What is
         * no field ends the entry, which is then a broken one, and the next one
         * is read all the same.
         */
        suspend fun records(code: String, end: Long) {
            if (!handOn(code, end)) into.broken(code)
            skip(end - taken)
        }

        /** Whether the entry is one to its end. Nothing here is made for one record: an entry has millions of them. */
        private suspend fun handOn(code: String, end: Long): Boolean {
            while (taken < end) {
                // A field's number and the length behind it, side by side.
                val head = minOf(HEAD, end - taken).toInt()
                if (to - from < head) gather(head)
                val tag = number(end)
                if (!whole) return false
                val field = (tag ushr 3).toInt()
                val wire = (tag and 7).toInt()
                if (wire == 0) {
                    val value = number(end)
                    if (!whole) return false
                    if (field == 3 && value != 0L) into.reversed(code)
                } else if (wire == 1 || wire == 5) {
                    val width = if (wire == 1) 8L else 4L
                    if (width > end - taken) return false
                    skip(width)
                } else if (wire == 2) {
                    val length = number(end)
                    if (!whole || length < 0 || length > end - taken) return false
                    // A record longer than the buffer is one the core would refuse.
                    if (field == 2 && length <= MAX_RECORD) {
                        val size = length.toInt()
                        if (to - from < size) gather(size)
                        into.record(code, buffer, from, from + size)
                        pass(size)
                    } else {
                        skip(length)
                    }
                } else {
                    return false
                }
            }
            return true
        }

        suspend fun skip(count: Long) {
            var left = count
            while (left > 0) {
                if (!fill()) throw cutShort()
                val part = minOf((to - from).toLong(), left).toInt()
                pass(part)
                left -= part
            }
        }

        private fun cutShort() = GeoFileException("the file ends in the middle of an entry")
    }

    private companion object {
        const val ENTRY_TAG = 0x0a
        const val CODE_TAG = 0x0a
        const val MAX_CODE = 256L
        const val MAX_ENTRY = 1L shl 31
        const val MAX_RECORD = 64 * 1024

        /** The longest two numbers can be. */
        const val HEAD = 20L
    }
}

/** Records of one kind, ready to stand in an entry of a file of the app's own. */
internal class GeoRecords(val bytes: ByteArray, val count: Int, /** What a name among them is. */ val type: Long = DOMAIN) {
    companion object {
        /**
         * One address, 255.255.255.255: among the ranges that go straight out ahead of every rule
         * of a list, so that wherever it stands it decides nothing.
         */
        val NOWHERE: GeoRecords by lazy {
            val range = ProtoWriter(16).apply { field(1, ByteArray(4) { -1 }, 0, 4); varintField(2, 32) }.bytes()
            GeoRecords(ProtoWriter(16).apply { field(2, range, 0, range.size) }.bytes(), 1)
        }

        /** The one name an item of the profile spells out itself; null when it names none. */
        fun name(item: String): GeoRecords? {
            val value = item.substringAfter(':').encodeToByteArray()
            val type = when (item.substringBefore(':')) {
                "keyword" -> KEYWORD
                "regexp" -> PATTERN
                "full" -> FULL
                "domain" -> DOMAIN
                else -> return null
            }
            val out = ProtoWriter(value.size + 16)
            return if (out.name(type, value, 0, value.size)) GeoRecords(out.bytes(), 1, type) else null
        }

        const val KEYWORD = 0L
        const val PATTERN = 1L
        private const val DOMAIN = 2L
        private const val FULL = 3L
        private const val MAX_NAME = 253

        /** Writes one name record, or says it is none the core takes. */
        fun ProtoWriter.name(type: Long, bytes: ByteArray, from: Int, to: Int): Boolean {
            if (type !in KEYWORD..FULL || from >= to) return false
            var value = bytes
            var start = from
            var end = to
            if (type == PATTERN) {
                val pattern = NamePattern.carried(bytes.decodeToString(from, to)) ?: return false
                value = pattern.encodeToByteArray()
                start = 0
                end = value.size
            } else {
                if (to - from > MAX_NAME) return false
                // A host name on the wire is ASCII, and so is everything a rule can match.
                for (at in from until to) if (bytes[at].toInt() !in 0x21..0x7e) return false
            }
            val inner = (if (type == KEYWORD) 0 else 2) + 1 + ProtoWriter.varintSize(end - start) + (end - start)
            head(2, inner)
            // Zero is what an absent type means.
            if (type != KEYWORD) varintField(1, type)
            field(2, value, start, end)
            return true
        }
    }
}

/**
 * The names of a geosite entry that carry every one of [attributes], a record
 * at a time. A record the core would refuse the whole file for (no name, a
 * pattern it may not read) is left out.
 */
internal class NameRecords(attributes: List<String>) {
    private val asked = attributes.distinct().toTypedArray()
    private val found = BooleanArray(asked.size)
    private val record = ProtoReader(EMPTY)
    private val attribute = ProtoReader(EMPTY)

    /** What the record taken last is: [GeoRecords.KEYWORD], [GeoRecords.PATTERN] or a name. */
    var type = 0L
        private set

    /** Writes the record of [bytes] from [from] to [to] to [out], or says it is none of these names. */
    fun take(bytes: ByteArray, from: Int, to: Int, out: ProtoWriter): Boolean {
        record.over(bytes, from, to)
        type = GeoRecords.KEYWORD
        var start = 0
        var end = 0
        var missing = asked.size
        if (missing > 0) found.fill(false)
        while (record.next()) {
            if (record.field == 1 && !record.isBytes) {
                type = record.value
            } else if (record.field == 2 && record.isBytes) {
                start = record.start
                end = record.end
            } else if (record.field == 3 && record.isBytes && missing > 0) {
                missing -= mark(bytes, record.start, record.end)
            }
        }
        return missing == 0 && with(GeoRecords) { out.name(type, bytes, start, end) }
    }

    /** Marks what the attribute from [from] to [to] is of those asked for; how many of them it is. */
    private fun mark(bytes: ByteArray, from: Int, to: Int): Int {
        attribute.over(bytes, from, to)
        while (attribute.next()) {
            if (attribute.field != 1 || !attribute.isBytes) continue
            for (at in asked.indices) {
                if (!found[at] && spells(bytes, attribute.start, attribute.end, asked[at])) {
                    found[at] = true
                    return 1
                }
            }
            break
        }
        return 0
    }

    /** Whether the key from [from] to [to], in small letters, is [asked]; keys are ASCII. */
    private fun spells(bytes: ByteArray, from: Int, to: Int, asked: String): Boolean {
        if (to - from != asked.length) return false
        for (at in asked.indices) {
            var char = bytes[from + at].toInt()
            if (char in 'A'.code..'Z'.code) char += 'a'.code - 'A'.code
            if (char != asked[at].code) return false
        }
        return true
    }

    private companion object {
        val EMPTY = ByteArray(0)
    }
}

/**
 * The ranges of a geoip entry, a record at a time. With [narrow] a range that
 * is a good part of the whole network is left out: no list of a country or a
 * service has one, and straight out it would leave little of a tunnel.
 *
 * A record is written anew, never copied: over one with anything else in it
 * the core refuses the whole configuration.
 */
internal class AddressRecords(private val narrow: Boolean) {
    private val record = ProtoReader(ByteArray(0))

    /** Writes the record of [bytes] from [from] to [to] to [out], or says it is no range. */
    fun take(bytes: ByteArray, from: Int, to: Int, out: ProtoWriter): Boolean {
        record.over(bytes, from, to)
        var start = 0
        var end = 0
        var prefix = 0L
        while (record.next()) {
            if (record.field == 1 && record.isBytes) {
                start = record.start
                end = record.end
            }
            if (record.field == 2 && !record.isBytes) prefix = record.value
        }
        val size = end - start
        if (size != 4 && size != 16) return false
        if (prefix < 0 || prefix > (if (size == 4) 32 else 128)) return false
        if (narrow && prefix < (if (size == 4) 4 else 8)) return false
        // The heads of the two fields and the address's length take a byte each.
        out.head(2, 1 + 1 + size + 1 + ProtoWriter.varintSize(prefix.toInt()))
        out.field(1, bytes, start, end)
        out.varintField(2, prefix)
        return true
    }
}

/** The fields of one protobuf message, one after another; stops at the first thing that is not one. */
internal class ProtoReader(private var bytes: ByteArray, from: Int = 0, private var to: Int = bytes.size) {
    private var at = from
    var field = 0
        private set
    var isBytes = false
        private set

    /** The bounds of a field that holds bytes. */
    var start = 0
        private set
    var end = 0
        private set

    /** The value of a field that holds a number. */
    var value = 0L
        private set

    /** Starts over on the message of [bytes] from [from] to [to], for a reader used again. */
    fun over(bytes: ByteArray, from: Int, to: Int) {
        this.bytes = bytes
        this.to = to
        at = from
    }

    fun next(): Boolean {
        if (at >= to) return false
        val tag = varint()
        if (!whole) return stop()
        field = (tag ushr 3).toInt()
        when ((tag and 7).toInt()) {
            0 -> {
                isBytes = false
                value = varint()
                if (!whole) return stop()
            }
            1 -> { isBytes = false; value = 0; at += 8 }
            2 -> {
                val length = varint()
                if (!whole || length < 0 || length > to - at) return stop()
                isBytes = true
                start = at
                end = at + length.toInt()
                at = end
            }
            5 -> { isBytes = false; value = 0; at += 4 }
            else -> return stop()
        }
        return at <= to || stop()
    }

    private fun stop(): Boolean {
        at = to
        return false
    }

    /** Whether the number [varint] read last was one. No nullable number: that would be an object for each. */
    private var whole = false

    private fun varint(): Long {
        var value = 0L
        var shift = 0
        whole = false
        while (at < to && shift < 64) {
            val byte = bytes[at++].toInt()
            value = value or ((byte and 0x7f).toLong() shl shift)
            if (byte >= 0) {
                whole = true
                break
            }
            shift += 7
        }
        return value
    }
}

/** A protobuf message being written. */
internal class ProtoWriter(size: Int) {
    private var buffer = ByteArray(size.coerceAtLeast(16))
    /** How much is written and not yet drained. */
    var length = 0
        private set

    fun bytes(): ByteArray = buffer.copyOf(length)

    /** Hands what is written to [out] and starts over, in the same memory. */
    fun drain(out: Sink) {
        out.write(buffer, 0, length)
        length = 0
    }

    /** The head of a field that holds [size] bytes, which are written next. */
    fun head(field: Int, size: Int) {
        varint((field.toLong() shl 3) or 2)
        varint(size.toLong())
    }

    fun field(field: Int, from: ByteArray, start: Int, end: Int) {
        head(field, end - start)
        raw(from, start, end)
    }

    fun varintField(field: Int, value: Long) {
        varint(field.toLong() shl 3)
        varint(value)
    }

    fun raw(from: ByteArray, start: Int, end: Int) {
        room(end - start)
        from.copyInto(buffer, length, start, end)
        length += end - start
    }

    private fun varint(value: Long) {
        room(10)
        var left = value
        while (left and 0x7fL.inv() != 0L) {
            buffer[length++] = ((left and 0x7f) or 0x80).toByte()
            left = left ushr 7
        }
        buffer[length++] = left.toByte()
    }

    private fun room(size: Int) {
        if (length + size > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, length + size))
    }

    companion object {
        fun varintSize(value: Int): Int {
            var size = 1
            var left = value ushr 7
            while (left != 0) {
                size++
                left = left ushr 7
            }
            return size
        }
    }
}
