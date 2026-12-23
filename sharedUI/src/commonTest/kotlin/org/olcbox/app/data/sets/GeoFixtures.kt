package org.olcbox.app.data.sets

/** Geodata files for tests, written field by field as v2fly's are. */
internal object GeoFixtures {
    const val KEYWORD = 0L
    const val PATTERN = 1L
    const val DOMAIN = 2L
    const val FULL = 3L

    class Name(val type: Long, val value: String, vararg val attributes: String)

    fun name(name: Name): ByteArray {
        val record = ProtoWriter(64)
        // The type is written even when it is zero, as some makers of these files do.
        record.varintField(1, name.type)
        name.value.encodeToByteArray().let { record.field(2, it, 0, it.size) }
        for (attribute in name.attributes) {
            val key = attribute.encodeToByteArray()
            val inner = ProtoWriter(32).apply { field(1, key, 0, key.size); varintField(2, 1) }.bytes()
            record.field(3, inner, 0, inner.size)
        }
        return record.bytes()
    }

    /** An address of four or sixteen bytes and a prefix. */
    fun range(address: ByteArray, prefix: Long): ByteArray =
        ProtoWriter(32).apply { field(1, address, 0, address.size); varintField(2, prefix) }.bytes()

    fun range(address: String, prefix: Long): ByteArray =
        range(address.split('.').map { it.toInt().toByte() }.toByteArray(), prefix)

    /** One entry of a file: its name and its records, with [after] behind them. */
    fun entry(code: String, records: List<ByteArray>, after: ByteArray = ByteArray(0)): ByteArray {
        val inner = ProtoWriter(256)
        code.encodeToByteArray().let { inner.field(1, it, 0, it.size) }
        records.forEach { inner.field(2, it, 0, it.size) }
        inner.raw(after, 0, after.size)
        val bytes = inner.bytes()
        return ProtoWriter(bytes.size + 8).apply { field(1, bytes, 0, bytes.size) }.bytes()
    }

    fun sites(code: String, vararg names: Name): ByteArray = entry(code, names.map(::name))

    fun addresses(code: String, vararg ranges: Pair<String, Long>): ByteArray = entry(code, ranges.map { range(it.first, it.second) })

    /** Every entry of a file the app wrote: names as `type:value`, addresses as `a.b.c.d/n`. */
    fun read(file: ByteArray): Map<String, List<String>> {
        val entries = LinkedHashMap<String, List<String>>()
        val list = ProtoReader(file)
        while (list.next()) {
            check(list.field == 1 && list.isBytes)
            var code = ""
            val records = mutableListOf<String>()
            val entry = ProtoReader(file, list.start, list.end)
            while (entry.next()) {
                if (entry.field == 1) code = file.decodeToString(entry.start, entry.end)
                if (entry.field == 2) records += record(file, entry.start, entry.end, address = code.endsWith("-IP"))
            }
            check(entries.put(code, records) == null) { "$code twice" }
        }
        return entries
    }

    private fun record(file: ByteArray, start: Int, end: Int, address: Boolean): String {
        val record = ProtoReader(file, start, end)
        var value = ByteArray(0)
        var number = 0L
        while (record.next()) {
            if (record.isBytes) value = file.copyOfRange(record.start, record.end) else number = record.value
        }
        if (address) return value.joinToString(".") { (it.toInt() and 0xff).toString() } + "/$number"
        return listOf("keyword", "regexp", "domain", "full")[number.toInt()] + ":" + value.decodeToString()
    }

    /** [bytes] in portions of [portion], and how many were asked for. */
    class Bytes(private val bytes: ByteArray, private val portion: Int, var at: Int = 0) : ByteStream {
        var served = 0
            private set

        override suspend fun read(into: ByteArray, offset: Int, length: Int): Int {
            if (at >= bytes.size) return -1
            val count = minOf(portion, length, bytes.size - at)
            bytes.copyInto(into, offset, at, at + count)
            at += count
            served += count
            return count
        }
    }
}
