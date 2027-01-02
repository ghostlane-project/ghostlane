package org.olcbox.app.net

import it.krzeminski.snakeyaml.engine.kmp.api.LoadSettings
import it.krzeminski.snakeyaml.engine.kmp.api.lowlevel.Parse
import it.krzeminski.snakeyaml.engine.kmp.events.AliasEvent
import it.krzeminski.snakeyaml.engine.kmp.events.CollectionEndEvent
import it.krzeminski.snakeyaml.engine.kmp.events.DocumentEndEvent
import it.krzeminski.snakeyaml.engine.kmp.events.MappingStartEvent
import it.krzeminski.snakeyaml.engine.kmp.events.NodeEvent
import it.krzeminski.snakeyaml.engine.kmp.events.ScalarEvent
import it.krzeminski.snakeyaml.engine.kmp.events.SequenceStartEvent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One entry of a YAML mapping as JSON, for the readers that take JSON.
 *
 * Every scalar keeps the text it was written with: a Reality short id of
 * `60e12` or `0123` is an id, not a number. Anchors, aliases and merge keys
 * (`<<`) are followed. The file is somebody else's, so what one entry may grow
 * to through its aliases and merges is bounded, and so is its depth.
 *
 * The CLI's twin is `cli/crates/gl-links`, `yaml.rs`.
 */
internal object YamlTree {
    private const val MAX_NODES = 300_000
    private const val MAX_DEPTH = 16
    private const val MAX_CHARS = 16 * 1024 * 1024
    private val NULLS = setOf("", "~", "null", "Null", "NULL")

    /** The entry [key] of the mapping [text] is, or null: no YAML, no such entry, or too much of it. */
    fun entry(text: String, key: String): JsonElement? = entries(text, setOf(key), listOf(key))?.get(key)

    /** Those of the entries [keys] the mapping [text] has, or null when it has none of [needed]. */
    fun entries(text: String, needed: Set<String>, keys: List<String>): JsonObject? {
        // Every list of links comes by here: what cannot hold such an entry is not parsed.
        val named = text.lineSequence().any { line ->
            val name = line.trimStart('"', '\'')
            needed.any { name.startsWith(it) && name.drop(it.length).trimStart('"', '\'', ' ', '\t').startsWith(':') }
        }
        if (!named || text.length > MAX_CHARS) return null
        return runCatching {
            val root = read(text) as? Mapping ?: return null
            val reader = Reader()
            val found = keys.mapNotNull { key ->
                root.entries.lastOrNull { (name, _) -> (name as? Scalar)?.text == key }?.let { key to reader.json(it.second, 0) }
            }.toMap()
            if (needed.any { it in found }) JsonObject(found) else null
        }.getOrNull()
    }

    private sealed interface Node

    private class Scalar(val text: String, val plain: Boolean) : Node

    private sealed interface Collection : Node {
        fun add(node: Node)
    }

    private class Sequence : Collection {
        val items = mutableListOf<Node>()

        override fun add(node: Node) {
            items += node
        }
    }

    private class Mapping : Collection {
        val entries = mutableListOf<Pair<Node, Node>>()
        private var key: Node? = null

        override fun add(node: Node) {
            val name = key
            if (name == null) {
                key = node
            } else {
                entries += name to node
                key = null
            }
        }
    }

    /** The first document of [text], from the parser's events: an alias is the node it names, not a copy. */
    private fun read(text: String): Node? {
        val anchors = mutableMapOf<String, Node>()
        val open = ArrayDeque<Collection>()
        var root: Node? = null
        for (event in Parse(LoadSettings(codePointLimit = MAX_CHARS, useMarks = false)).parse(text)) {
            val node = when (event) {
                is AliasEvent -> anchors[event.alias.value] ?: return null
                is ScalarEvent -> Scalar(event.value, event.plain)
                is SequenceStartEvent -> Sequence()
                is MappingStartEvent -> Mapping()
                is CollectionEndEvent -> {
                    open.removeLast()
                    continue
                }
                is DocumentEndEvent -> return root
                else -> continue
            }
            if (event !is AliasEvent) (event as NodeEvent).anchor?.let { anchors[it.value] = node }
            if (open.isEmpty()) root = node else open.last().add(node)
            if (event !is AliasEvent && node is Collection) open.addLast(node)
        }
        return root
    }

    private class Reader {
        private var left = MAX_NODES
        /** The text of the scalars, counted each time an alias brings one again. */
        private var chars = MAX_CHARS

        private fun take(depth: Int) {
            check(--left >= 0 && depth <= MAX_DEPTH) { "too much YAML" }
        }

        fun json(node: Node, depth: Int): JsonElement {
            take(depth)
            return when (node) {
                is Scalar -> {
                    chars -= node.text.length
                    check(chars >= 0) { "too much YAML" }
                    if (node.plain && node.text in NULLS) JsonNull else JsonPrimitive(node.text)
                }
                is Sequence -> JsonArray(node.items.map { json(it, depth + 1) })
                is Mapping -> JsonObject(entries(node, depth).mapValues { (_, value) -> json(value, depth + 1) })
            }
        }

        /** A mapping's own entries, then those it merges in: what is written nearer wins. */
        private fun entries(mapping: Mapping, depth: Int): Map<String, Node> {
            val merged = mutableListOf<Node>()
            val all = LinkedHashMap<String, Node>()
            for ((key, value) in mapping.entries) {
                take(depth)
                if (key !is Scalar) continue
                if (key.plain && key.text == "<<") {
                    // Each mapping merged in is work, whether it brings a key or not.
                    for (item in (value as? Sequence)?.items ?: listOf(value)) {
                        take(depth)
                        merged += item
                    }
                } else {
                    all[key.text] = value
                }
            }
            for (from in merged.filterIsInstance<Mapping>()) {
                for ((key, value) in entries(from, depth + 1)) if (key !in all) all[key] = value
            }
            return all
        }
    }
}
