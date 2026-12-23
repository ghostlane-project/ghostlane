package org.olcbox.app.data.sets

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

/**
 * Takes named entries out of a geosite or geoip file (v2fly's `GeoSiteList`
 * and `GeoIPList`) while it is being downloaded.
 *
 * Such a file is one entry after another, each behind its length and beginning
 * with its name, so an entry nobody asked for is passed over without being
 * kept, and nothing after the last one asked for is read. Where the server
 * serves a file from an offset, a large entry is not even downloaded: [read]
 * returns false and the next request begins at [position]. Files people use
 * are 95 MB of which one profile wants six.
 */
internal class GeoCutter(
    codes: Set<String>,
    private val limits: Limits = Limits()
) {
    data class Limits(
        /** The largest entry kept. */
        val entry: Int = 8 * 1024 * 1024,
        /** All that is kept of one file. */
        val kept: Int = 24 * 1024 * 1024,
        /** All that is read of one file, over every request. */
        val read: Long = 64L * 1024 * 1024,
        /** The least there must be left of an entry for a new request to be cheaper than reading on. */
        val jump: Long = 768L * 1024
    )

    private val wanted = codes.mapTo(mutableSetOf()) { it.uppercase() }
    private val entries = mutableMapOf<String, ByteArray>()
    private var kept = 0
    private var read = 0L

    /** What was taken: an entry's records, by its name in capitals. */
    val found: Map<String, ByteArray> get() = entries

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
            val length = input.varint()
            if (length < 0 || length > MAX_ENTRY) throw GeoFileException("an entry of an impossible length")
            val end = input.taken + length
            val code = input.code(end)
            val left = end - input.taken
            if (left < 0) throw GeoFileException("an entry shorter than its name")
            if (code != null && wanted.remove(code)) {
                if (left > limits.entry || kept + left > limits.kept) {
                    // Too large to carry: known, and left out.
                    input.skip(left)
                } else {
                    entries[code] = input.bytes(left.toInt())
                    kept += left.toInt()
                }
            } else if (canJump && left - input.buffered >= limits.jump) {
                position += end
                return false
            } else {
                input.skip(left)
            }
        }
        return true
    }

    /** The stream behind a buffer, counted. */
    private inner class Input(private val stream: ByteStream) {
        private val buffer = ByteArray(64 * 1024)
        private var from = 0
        private var to = 0

        /** Bytes taken out of this stream. */
        var taken = 0L
            private set
        val buffered: Int get() = to - from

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

        suspend fun varint(): Long {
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
            val length = varint()
            if (length !in 0..MAX_CODE || taken + length > end) return null
            return bytes(length.toInt()).decodeToString().uppercase()
        }

        suspend fun bytes(count: Int): ByteArray {
            val bytes = ByteArray(count)
            var filled = 0
            while (filled < count) {
                if (from == to && count - filled >= buffer.size) {
                    // A large entry goes to its place without the buffer between.
                    val got = stream.read(bytes, filled, count - filled)
                    if (got < 0) throw cutShort()
                    tally(got)
                    filled += got
                    taken += got
                    continue
                }
                if (!fill()) throw cutShort()
                val part = minOf(to - from, count - filled)
                buffer.copyInto(bytes, filled, from, from + part)
                from += part
                filled += part
                taken += part
            }
            return bytes
        }

        suspend fun skip(count: Long) {
            var left = count
            while (left > 0) {
                if (!fill()) throw cutShort()
                val part = minOf((to - from).toLong(), left).toInt()
                from += part
                left -= part
                taken += part
            }
        }

        private fun cutShort() = GeoFileException("the file ends in the middle of an entry")
    }

    private companion object {
        const val ENTRY_TAG = 0x0a
        const val CODE_TAG = 0x0a
        const val MAX_CODE = 256L
        const val MAX_ENTRY = 1L shl 31
    }
}

/** Records of one kind, ready to stand in an entry of a file of the app's own. */
internal class GeoRecords(val bytes: ByteArray, val count: Int) {
    companion object {
        /**
         * One address, 255.255.255.255: among the ranges that go straight out ahead of every rule
         * of a list, so that wherever it stands it decides nothing.
         */
        val NOWHERE: GeoRecords by lazy {
            val range = ProtoWriter(16).apply { field(1, ByteArray(4) { -1 }, 0, 4); varintField(2, 32) }.bytes()
            GeoRecords(ProtoWriter(16).apply { field(2, range, 0, range.size) }.bytes(), 1)
        }

        /**
         * The names of a geosite entry that carry every one of [attributes], or
         * null when they are more than [limit]. A record the core would refuse
         * the whole file for (no name, a pattern it may not read) is left out.
         */
        fun names(entry: ByteArray, attributes: List<String>, limit: Int): GeoRecords? {
            val out = ProtoWriter(entry.size)
            var count = 0
            val records = ProtoReader(entry)
            while (records.next()) {
                if (records.field != 2 || !records.isBytes) continue
                val record = ProtoReader(entry, records.start, records.end)
                var type = 0L
                var from = 0
                var to = 0
                val missing = attributes.toMutableSet()
                while (record.next()) {
                    when {
                        record.field == 1 && !record.isBytes -> type = record.value
                        record.field == 2 && record.isBytes -> { from = record.start; to = record.end }
                        record.field == 3 && record.isBytes && missing.isNotEmpty() ->
                            attributeKey(entry, record.start, record.end)?.let { missing -= it }
                    }
                }
                if (missing.isNotEmpty() || !out.name(type, entry, from, to)) continue
                if (++count > limit) return null
            }
            return GeoRecords(out.bytes(), count)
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
            return if (out.name(type, value, 0, value.size)) GeoRecords(out.bytes(), 1) else null
        }

        /**
         * The ranges of a geoip entry, or null when they are more than [limit]
         * or stand for every address but these. With [narrow] a range that is a
         * good part of the whole network is left out: no list of a country or a
         * service has one, and straight out it would leave little of a tunnel.
         */
        fun addresses(entry: ByteArray, limit: Int, narrow: Boolean = false): GeoRecords? {
            val out = ProtoWriter(entry.size)
            var count = 0
            val records = ProtoReader(entry)
            while (records.next()) {
                // `reverse_match`: the entry means the opposite of what it lists.
                if (records.field == 3 && !records.isBytes && records.value != 0L) return null
                if (records.field != 2 || !records.isBytes) continue
                val record = ProtoReader(entry, records.start, records.end)
                var size = 0
                var prefix = 0L
                while (record.next()) {
                    if (record.field == 1 && record.isBytes) size = record.end - record.start
                    if (record.field == 2 && !record.isBytes) prefix = record.value
                }
                if (prefix !in 0..(if (size == 4) 32L else 128L) || (size != 4 && size != 16)) continue
                if (narrow && prefix < (if (size == 4) 4 else 8)) continue
                if (++count > limit) return null
                out.field(2, entry, records.start, records.end)
            }
            return GeoRecords(out.bytes(), count)
        }

        /** A geodata file of [entries], each under its name. */
        fun file(entries: List<Pair<String, List<GeoRecords>>>): ByteArray {
            val out = ProtoWriter(entries.sumOf { (_, records) -> records.sumOf { it.bytes.size } + 64 })
            for ((code, records) in entries) {
                val name = code.uppercase().encodeToByteArray()
                val head = ProtoWriter(name.size + 8).apply { field(1, name, 0, name.size) }.bytes()
                out.head(1, head.size + records.sumOf { it.bytes.size })
                out.raw(head, 0, head.size)
                records.forEach { out.raw(it.bytes, 0, it.bytes.size) }
            }
            return out.bytes()
        }

        private const val KEYWORD = 0L
        private const val PATTERN = 1L
        private const val DOMAIN = 2L
        private const val FULL = 3L
        private const val MAX_NAME = 253

        private fun attributeKey(bytes: ByteArray, start: Int, end: Int): String? {
            val attribute = ProtoReader(bytes, start, end)
            while (attribute.next()) {
                if (attribute.field == 1 && attribute.isBytes) {
                    return bytes.decodeToString(attribute.start, attribute.end).lowercase()
                }
            }
            return null
        }

        /** Writes one name record, or says it is none the core takes. */
        private fun ProtoWriter.name(type: Long, bytes: ByteArray, from: Int, to: Int): Boolean {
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

/** The fields of one protobuf message, one after another; stops at the first thing that is not one. */
internal class ProtoReader(private val bytes: ByteArray, from: Int = 0, private val to: Int = bytes.size) {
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

    fun next(): Boolean {
        if (at >= to) return false
        val tag = varint() ?: return stop()
        field = (tag ushr 3).toInt()
        when ((tag and 7).toInt()) {
            0 -> {
                isBytes = false
                value = varint() ?: return stop()
            }
            1 -> { isBytes = false; value = 0; at += 8 }
            2 -> {
                val length = varint() ?: return stop()
                if (length < 0 || length > to - at) return stop()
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

    private fun varint(): Long? {
        var value = 0L
        var shift = 0
        while (at < to && shift < 64) {
            val byte = bytes[at++].toInt()
            value = value or ((byte and 0x7f).toLong() shl shift)
            if (byte >= 0) return value
            shift += 7
        }
        return null
    }
}

/** A protobuf message being written. */
internal class ProtoWriter(size: Int) {
    private var buffer = ByteArray(size.coerceAtLeast(16))
    private var length = 0

    fun bytes(): ByteArray = buffer.copyOf(length)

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
