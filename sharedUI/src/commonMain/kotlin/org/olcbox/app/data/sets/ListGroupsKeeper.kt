package org.olcbox.app.data.sets

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.olcbox.app.crypt.PlatformCrypto
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.net.ListAddress

/**
 * The groups of the lists that have them, a file a list beside the providers'
 * sets: rules by the thousand do not belong in the bundle that is written at
 * every change. A list is found by its address, and its file is named by a hash
 * of it, which for an encrypted list is what its link was hiding.
 *
 * Nothing here is all there is: a refresh of the list writes it again.
 */
class ListGroupsKeeper(
    private val store: ProviderSetsStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** What the list at [url] says of its groups, or null when it has none or the file cannot be read. */
    suspend fun of(url: String): ListGroups? = withContext(dispatcher) {
        store.read(name(url))?.let { bytes ->
            runCatching { JSON.decodeFromString(ListGroups.serializer(), bytes.decodeToString()) }.getOrNull()
        }
    }

    /** Keeps [groups] as what the list at [url] says now; none takes its file away. */
    suspend fun put(url: String, groups: ListGroups?): Unit = withContext(dispatcher) {
        val name = name(url)
        if (groups == null) {
            store.delete(name)
        } else {
            val bytes = JSON.encodeToString(ListGroups.serializer(), groups).encodeToByteArray()
            // Whole or not at all, as the store writes; a failed write leaves the one of before.
            if (store.read(name)?.contentEquals(bytes) != true) store.write(name, bytes)
        }
    }

    /** Drops the files of the lists that are not among [urls]. */
    suspend fun retain(urls: Collection<String>): Unit = withContext(dispatcher) {
        val kept = urls.mapTo(mutableSetOf()) { name(it) }
        for (name in store.names()) if (SUFFIX in name && name !in kept) store.delete(name)
    }

    private fun name(url: String): String =
        PlatformCrypto.sha256(ListAddress.of(url.trim()).address.encodeToByteArray()).take(16)
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') } + SUFFIX

    companion object {
        /** What marks a file of groups: the keeper of sets leaves such a file alone. */
        const val SUFFIX = ".groups"

        private val JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
    }
}
