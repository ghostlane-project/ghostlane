package org.olcbox.app.ui.render

import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.data.sets.FetchedSet
import org.olcbox.app.data.sets.GeoAnswer
import org.olcbox.app.data.sets.GeoFiles
import org.olcbox.app.data.sets.GeoRecordSink
import org.olcbox.app.data.sets.ListSetsKeeper
import org.olcbox.app.data.sets.ProviderSetsStore
import org.olcbox.app.data.sets.SetFetch
import org.olcbox.app.data.sets.SetsConverter
import java.util.concurrent.ConcurrentHashMap

/** The files of a lists' keeper, in memory. */
internal class SetsStore : ProviderSetsStore {
    private val files = ConcurrentHashMap<String, ByteArray>()
    override fun names(): List<String> = files.keys.toList()
    override fun size(name: String): Long? = files[name]?.size?.toLong()
    override fun read(name: String): ByteArray? = files[name]
    override fun write(name: String, bytes: ByteArray): Boolean = true.also { files[name] = bytes }
    override fun delete(name: String) {
        files.remove(name)
    }
    override fun sink(name: String, append: Boolean): RawSink {
        if (!append || !files.containsKey(name)) files[name] = ByteArray(0)
        return object : RawSink {
            override fun write(source: Buffer, byteCount: Long) {
                files[name] = files.getValue(name) + source.readByteArray(byteCount.toInt())
            }
            override fun flush() = Unit
            override fun close() = Unit
        }
    }
    override fun source(name: String): RawSource? = files[name]?.let { bytes -> Buffer().apply { write(bytes) } }
    override fun move(from: String, to: String): Boolean {
        files[to] = files.remove(from) ?: return false
        return true
    }
    override fun handToCore(name: String, target: String): String? = "/core".takeIf { files.containsKey(name) }
    override fun path(name: String): String = "/kept/$name"
}

/** A keeper whose every set downloads at once and converts to one name. */
internal fun setsKeeper(store: SetsStore): ListSetsKeeper {
    val fetch = SetFetch { _, _, _, _, into ->
        into().let { sink ->
            val bytes = Buffer().apply { write("example.com".encodeToByteArray()) }
            sink.write(bytes, bytes.size)
            sink.close()
        }
        FetchedSet(true, "v1", 11L)
    }
    val converter = SetsConverter { request ->
        val body = Json.parseToJsonElement(request).jsonObject
        fun JsonObject.word(key: String) = getValue(key).jsonPrimitive.content
        val report = body.getValue("sets").jsonArray.map { it.jsonObject }.joinToString(",") { set ->
            """{"code":"${set.word("code")}","names":1,"ranges":0,"rest":[],"resolve":false,"error":null}"""
        }
        store.write(body.word("report").removePrefix("/kept/"), """{"sets":[$report]}""".encodeToByteArray())
        store.write(body.word("out").removePrefix("/kept/"), byteArrayOf(1))
        true
    }
    val geo = object : GeoFiles {
        override suspend fun entries(
            url: String,
            codes: Set<String>,
            tag: String?,
            proxy: SubscriptionFetchProxy?,
            into: GeoRecordSink
        ): GeoAnswer = GeoAnswer.Unchanged
    }
    return ListSetsKeeper(store, converter, geo, fetch)
}
