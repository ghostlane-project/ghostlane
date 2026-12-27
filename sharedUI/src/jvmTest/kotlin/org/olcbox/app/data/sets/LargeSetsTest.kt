package org.olcbox.app.data.sets

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A site list as large as the largest public one, from its download to the file for the core. */
class LargeSetsTest {
    /**
     * A geosite file of one entry, `big`, of [count] names `n0000000.example`
     * and on, made while it is read and never held.
     */
    private class Generated(private val count: Int) : ByteStream {
        // Field 2 of the entry: the type, then the name.
        private val record = byteArrayOf(0x12, 20, 0x08, 0x02, 0x12, 16) + "n0000000.example".encodeToByteArray()
        private val head: ByteArray = run {
            val name = ProtoWriter(8).apply { field(1, "BIG".encodeToByteArray(), 0, 3) }.bytes()
            ProtoWriter(16).apply { head(1, name.size + count * record.size) }.bytes() + name
        }
        private var headAt = 0
        private var made = 0
        private var recordAt = record.size

        override suspend fun read(into: ByteArray, offset: Int, length: Int): Int {
            var filled = 0
            if (headAt < head.size) {
                filled = minOf(length, head.size - headAt)
                head.copyInto(into, offset, headAt, headAt + filled)
                headAt += filled
            }
            while (filled < length) {
                if (recordAt == record.size) {
                    if (made == count) break
                    number(made++)
                    recordAt = 0
                }
                val part = minOf(length - filled, record.size - recordAt)
                record.copyInto(into, offset + filled, recordAt, recordAt + part)
                filled += part
                recordAt += part
            }
            return if (filled == 0) -1 else filled
        }

        private fun number(value: Int) {
            var left = value
            for (digit in 6 downTo 0) {
                record[DIGITS + digit] = ('0'.code + left % 10).toByte()
                left /= 10
            }
        }

        private companion object {
            const val DIGITS = 7
        }
    }

    @Test fun anEntryOfMillionsOfNamesGoesThroughAsAStream() {
        val count = 1_800_000
        val scratch: File = Files.createTempDirectory("large-sets").toFile()
        val store = FileProviderSetsStore(scratch.resolve("sets"), scratch.resolve("geodata"))
        val files = object : GeoFiles {
            override suspend fun entries(
                url: String,
                codes: Set<String>,
                tag: String?,
                proxy: SubscriptionFetchProxy?,
                into: GeoRecordSink
            ): GeoAnswer {
                GeoCutter(codes, into).read(Generated(count), canJump = false)
                return GeoAnswer.Entries("\"1\"")
            }
        }
        val sets = ProviderSets(tunnel = listOf("geosite:big"))
        val bundle = LocationBundleV4(
            locations = listOf(
                LocationEntry(
                    storageId = "s",
                    subscriptionUrl = "https://provider.example/sub",
                    metadata = LocationMetadata(subscription = SubscriptionMetadata(routing = ProviderRoutingPlan(sets = sets)))
                )
            )
        )
        // Everything on this thread, so that what it allocates is what the way costs.
        val keeper = ProviderSetsKeeper(store, files, { 1L }, SetsRoom(), Dispatchers.Unconfined)
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        @Suppress("DEPRECATION")
        val thread = Thread.currentThread().id
        try {
            val started = System.nanoTime()
            val before = threads.getThreadAllocatedBytes(thread)
            runBlocking { keeper.keep(bundle) }
            val allocated = threads.getThreadAllocatedBytes(thread) - before
            val millis = (System.nanoTime() - started) / 1_000_000
            println("$count names: $millis ms, $allocated bytes allocated (${allocated / count} a name)")
            assertTrue(allocated < 20L * count, "$allocated bytes allocated for $count names")

            val cut = Json { ignoreUnknownKeys = true }.decodeFromString(
                ProviderSetsKeeper.Cut.serializer(),
                store.read(sets.key() + ".json")!!.decodeToString()
            )
            assertEquals(mapOf(RouteStep.Tunnel to count), cut.names)
            assertEquals(1, keeper.ready(sets)?.carried)
            assertEquals(setOf(sets.key() + ".dat", sets.key() + ".json"), store.names().toSet())
            check(store.read(sets.key() + ".dat")!!, count)
        } finally {
            scratch.deleteRecursively()
        }
    }

    /** The file is a geodata file, and its list for the tunnel has the first, the middle and the last name. */
    private fun check(file: ByteArray, count: Int) {
        val wanted = mapOf(0 to "n0000000.example", count / 2 to "n0900000.example", count - 1 to "n1799999.example")
        val codes = mutableListOf<String>()
        var names = 0
        val list = ProtoReader(file)
        while (list.next()) {
            assertTrue(list.field == 1 && list.isBytes)
            val entry = ProtoReader(file, list.start, list.end)
            var code = ""
            while (entry.next()) {
                if (entry.field == 1) code = file.decodeToString(entry.start, entry.end).also { codes += it }
                if (entry.field != 2 || code != "TUNNEL") continue
                val record = ProtoReader(file, entry.start, entry.end)
                wanted[names]?.let { name ->
                    while (record.next()) if (record.field == 2) assertEquals(name, file.decodeToString(record.start, record.end))
                }
                names++
            }
        }
        assertEquals(listOf("BLOCK", "BLOCK-IP", "TUNNEL", "TUNNEL-IP", "DIRECT", "DIRECT-IP"), codes)
        assertEquals(count, names)
    }
}
