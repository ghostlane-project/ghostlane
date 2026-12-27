package org.olcbox.app.data.sets

import kotlinx.io.buffered
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.net.ListedSets

/**
 * The most one profile may bring: names, address ranges and, where memory is
 * short, both together in bytes, a name counted as 9 and a range as 57. Then
 * the keywords and patterns among the names, and what all of it may take on
 * the disk while it is put together.
 */
data class SetsRoom(
    val names: Int = ProviderSetsKeeper.MAX_NAMES,
    val addresses: Int = ProviderSetsKeeper.MAX_ADDRESSES,
    val bytes: Long = Long.MAX_VALUE,
    val texts: Int = ProviderSetsKeeper.MAX_TEXTS,
    val disk: Long = ProviderSetsKeeper.MAX_DISK
) {
    companion object {
        /**
         * A tunnel on an iPhone has 50 MB for everything. The core holds 65,536
         * names of one kind and more as 8.5 bytes each, so a name counts as 9
         * and a range as 57, and the two together may take 18 MB of it.
         */
        val IPHONE = SetsRoom(names = 1_800_000, addresses = 120_000, bytes = 18_000_000)

        internal const val NAME_BYTES = 9
        internal const val ADDRESS_BYTES = 57
    }
}

/**
 * The items of one profile while their records come: the records of each are
 * written to a scratch file of its own, named from [key], and counted. When
 * both files are read, [write] gives the items room and puts the profile's
 * file together out of those that got it.
 */
internal class SetItems(
    private val sets: ProviderSets,
    private val store: ProviderSetsStore,
    private val key: String,
    private val room: SetsRoom
) {
    private class Item(
        val step: RouteStep,
        val item: String,
        /** The scratch file, for an item of one of the two files. */
        val scratch: String,
        val address: Boolean,
        /** The most records this one can ever have room for. */
        val most: Long,
        val names: NameRecords?,
        val ranges: AddressRecords?
    ) {
        val waiting = ProtoWriter(256)
        var count = 0
        var texts = 0
        var written = 0L
        var reversed = false
        var over = false
    }

    /** In the order room is given in: what decides where traffic goes before what only blocks. */
    private val items: List<Item> = ROOM_ORDER.flatMap { step -> sets.of(step).map { step to it } }
        .mapIndexed { index, (step, item) ->
            val address = item.startsWith("geoip:")
            val site = item.startsWith("geosite:")
            Item(
                step = step,
                item = item,
                scratch = "$key.$index$SCRATCH",
                address = address,
                most = if (address) {
                    minOf(room.addresses.toLong(), room.bytes / SetsRoom.ADDRESS_BYTES)
                } else {
                    minOf(room.names.toLong(), room.bytes / SetsRoom.NAME_BYTES)
                },
                names = if (site) NameRecords(item.substringAfter(':').split('@').drop(1)) else null,
                ranges = if (address) AddressRecords(narrow = step != RouteStep.Tunnel) else null
            )
        }

    /** What the scratch files hold together. */
    private var onDisk = 0L

    /** Where the records of the names file go. */
    val names: GeoRecordSink = sink(
        items.filter { it.names != null }.groupBy { it.item.substringAfter(':').substringBefore('@').uppercase() }
    )

    /** Where the records of the addresses file go. */
    val addresses: GeoRecordSink = sink(
        items.filter { it.ranges != null }.groupBy { it.item.substringAfter(':').uppercase() }
    )

    private fun sink(wanting: Map<String, List<Item>>): GeoRecordSink = object : GeoRecordSink {
        private val byCode = wanting.mapValues { (_, items) -> items.toTypedArray() }

        override fun record(code: String, bytes: ByteArray, from: Int, to: Int) {
            val those = byCode[code] ?: return
            for (item in those) take(item, bytes, from, to)
        }

        override fun reversed(code: String) {
            byCode[code]?.forEach { if (it.address) it.reversed = true }
        }
    }

    private fun take(item: Item, bytes: ByteArray, from: Int, to: Int) {
        if (item.over || item.reversed) return
        val taken = item.names?.take(bytes, from, to, item.waiting)
            ?: item.ranges?.take(bytes, from, to, item.waiting)
            ?: false
        if (!taken) return
        if (item.names?.isText == true) item.texts++
        if (++item.count > item.most || item.texts > room.texts) {
            // It can never fit.
            giveUp(item)
        } else if (item.waiting.length >= WAITING) {
            flush(item)
        }
    }

    /** Nothing more of [item] is written, and what is written goes. */
    private fun giveUp(item: Item) {
        item.over = true
        store.delete(item.scratch)
        onDisk -= item.written
        item.written = 0
    }

    private fun flush(item: Item) {
        val bytes = item.waiting.length
        if (bytes == 0) return
        // Where the disk's room ends, what would be given room last gives way.
        while (onDisk + bytes > room.disk) {
            val last = items.last { it === item || it.written > 0 }
            giveUp(last)
            if (last === item) return
        }
        val file = checkNotNull(store.sink(item.scratch, append = item.written > 0))
        file.buffered().use { item.waiting.drain(it) }
        item.written += bytes
        onDisk += bytes
    }

    /** What goes into one entry: [bytes] long, either here or in a scratch file. */
    private class Part(val bytes: Long, val here: ByteArray?, val scratch: String?)

    /**
     * Gives the items room and writes the profile's file as [target], piece by
     * piece; what is in it, without what describes where it came from.
     */
    fun write(target: String): ProviderSetsKeeper.Cut {
        val names = mutableMapOf<RouteStep, Int>()
        val addresses = mutableMapOf<RouteStep, Int>()
        val nameParts = mutableMapOf<RouteStep, MutableList<Part>>()
        val addressParts = mutableMapOf<RouteStep, MutableList<Part>>()
        var namesLeft = room.names
        var addressesLeft = room.addresses
        var textsLeft = room.texts
        var bytesLeft = room.bytes
        var carried = 0
        var missing = 0
        var missingTunnel = 0

        for (item in items) if (!item.over && !item.reversed) flush(item)
        for (item in items) {
            val spelled = if (item.names == null && item.ranges == null) GeoRecords.name(item.item) else null
            val count = spelled?.count ?: item.count
            val cost = count.toLong() * if (item.address) SetsRoom.ADDRESS_BYTES else SetsRoom.NAME_BYTES
            val left = if (item.address) addressesLeft else namesLeft
            if (count > 0 && !item.over && !item.reversed && count <= left && item.texts <= textsLeft && cost <= bytesLeft) {
                val part = if (spelled != null) {
                    Part(spelled.bytes.size.toLong(), spelled.bytes, null)
                } else {
                    Part(item.written, null, item.scratch)
                }
                if (item.address) {
                    addressesLeft -= count
                    addresses[item.step] = (addresses[item.step] ?: 0) + count
                    addressParts.getOrPut(item.step) { mutableListOf() } += part
                } else {
                    namesLeft -= count
                    textsLeft -= item.texts
                    names[item.step] = (names[item.step] ?: 0) + count
                    nameParts.getOrPut(item.step) { mutableListOf() } += part
                }
                bytesLeft -= cost
                carried++
            } else {
                missing++
                if (item.step == RouteStep.Tunnel) missingTunnel++
            }
        }

        // Every entry is written, also one with nothing in it: a configuration written for the
        // file before this one still finds what it names. The core refuses a list of no address,
        // so one that would be empty holds an address no rule of a list is asked for.
        val nowhere = GeoRecords.NOWHERE.bytes
        val entries = RouteStep.entries.flatMap { step ->
            listOf(
                ListedSets.nameCode(step) to nameParts[step].orEmpty(),
                ListedSets.addressCode(step) to
                    addressParts[step].orEmpty().ifEmpty { listOf(Part(nowhere.size.toLong(), nowhere, null)) }
            )
        }
        var size = 0L
        checkNotNull(store.sink(target)).buffered().use { out ->
            for ((code, parts) in entries) {
                val name = code.uppercase().encodeToByteArray()
                val head = ProtoWriter(name.size + 8).apply { field(1, name, 0, name.size) }.bytes()
                val inner = head.size + parts.sumOf { it.bytes }
                val outer = ProtoWriter(16).apply { head(1, inner.toInt()) }
                size += outer.length + inner
                outer.drain(out)
                out.write(head)
                for (part in parts) {
                    if (part.here != null) {
                        out.write(part.here)
                    } else {
                        checkNotNull(store.source(part.scratch!!)).buffered().use { out.transferFrom(it) }
                    }
                }
            }
        }
        check(store.size(target) == size)
        return ProviderSetsKeeper.Cut(
            bytes = size,
            names = names,
            addresses = addresses,
            carried = carried,
            missing = missing,
            missingTunnel = missingTunnel
        )
    }

    /** Takes the scratch files away, whatever became of the cut. */
    fun discard() {
        // Also one whose first write failed half way.
        for (item in items) if (item.names != null || item.ranges != null) store.delete(item.scratch)
    }

    private companion object {
        /** How much of an item waits in memory before it goes to its file. */
        const val WAITING = 16 * 1024
        const val SCRATCH = ".part"
        val ROOM_ORDER = listOf(RouteStep.Tunnel, RouteStep.Direct, RouteStep.Block)
    }
}
