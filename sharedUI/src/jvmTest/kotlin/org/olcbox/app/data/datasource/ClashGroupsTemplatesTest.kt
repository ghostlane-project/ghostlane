package org.olcbox.app.data.datasource

import kotlinx.coroutines.runBlocking
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.ListGroupsLimits
import org.olcbox.app.data.sets.FileProviderSetsStore
import org.olcbox.app.data.sets.GeoAnswer
import org.olcbox.app.data.sets.GeoFiles
import org.olcbox.app.data.sets.GeoFixtures
import org.olcbox.app.data.sets.GeoRecordSink
import org.olcbox.app.data.sets.ListSetsKeeper
import org.olcbox.app.data.sets.SetsConverter
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.core.CoreInbound
import org.olcbox.app.net.core.GroupsInput
import org.olcbox.app.net.core.ProgramSupport
import org.olcbox.app.net.core.SetEntry
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import java.io.File
import kotlin.test.Test

/**
 * Public Clash templates, read where `GHOSTLANE_CLASH_TEMPLATES` names a folder
 * of them and skipped otherwise: none is kept in the repository. A template is
 * what a panel fills, so the servers it would add are put in here.
 *
 * Where `GHOSTLANE_CLASH_CONFIGS` names a folder too, the config of a session
 * is written for each template the app goes by, `<template>/core.json`, for the
 * core to be asked about (`panels.yml`, the job `templates`), and what was read
 * to `report.txt`. The sets and the country lists are stand-ins.
 */
class ClashGroupsTemplatesTest {
    /** What HiddifyPanel's template variables stand for. */
    private val VARIABLES = mapOf("OnProxyIssue" to "REJECT", "OnIranSites" to "DIRECT", "OnNotFilteredSites" to "PROXY")

    private val servers = listOf("🇩🇪 Germany", "🇳🇱 Netherlands", "🇺🇸 US", "🇫🇮 Finland")

    @Test fun everyTemplateIsRead() {
        val folder = System.getenv("GHOSTLANE_CLASH_TEMPLATES")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val files = folder.listFiles().orEmpty().filter { it.extension in setOf("yaml", "yml") }.sortedBy { it.name }
        val out = System.getenv("GHOSTLANE_CLASH_CONFIGS")?.let(::File)?.also { it.mkdirs() }
        val report = mutableListOf<String>()
        fun say(line: String) {
            println(line)
            report += line
        }
        for (file in files) {
            val text = filled(file.readText())
            val entries = ListReader.read(text, "https://lists.example.org/t")?.bundle?.locations.orEmpty()
            val names = entries.mapNotNull { it.listName }.toSet()
            val read = readClashGroups(text, names)
            if (read == null) {
                say("TEMPLATE ${file.name}: servers ${names.size}, nothing read")
                continue
            }
            assertSound(read, names)
            say(
                "TEMPLATE ${file.name}: servers ${names.size}, groups ${read.groups.size}, rules ${read.rules.size}, " +
                    "sets ${read.sets.size}, rest ${read.rest.name}, kept ${clashGroups(text, names) != null}, left out ${read.leftOut}"
            )
            val kept = clashGroups(text, names) ?: continue
            if (out == null) continue
            val dialled = entries.mapNotNull { entry ->
                val name = entry.listName ?: return@mapNotNull null
                entry.rawLink?.let(LinkParser::parse)?.let { name to it }
            }.toMap()
            // A refusal is what the app would tell the user, and no config to ask the core about.
            val made = runCatching { session(kept, dialled, File(out, file.nameWithoutExtension)) }
            say("SESSION ${file.name}: " + made.getOrElse { "none, ${it.message}" })
        }
        out?.let { File(it, "report.txt").writeText(report.joinToString("\n", postfix = "\n")) }
    }

    /** The config of a session with [groups], written into [folder] with what it reads; what it does without. */
    private fun session(
        groups: ListGroups,
        servers: Map<String, OutboundSpec>,
        folder: File,
    ): String = runBlocking {
        val keeper = ListSetsKeeper(
            FileProviderSetsStore(File(folder, "kept"), folder), SetsConverter { false }, countryFiles,
            fetch = { _, _, _, _, _ -> error("no set is asked for") }
        )
        val url = "https://lists.example.org/t"
        // The country lists alone: a set's stand-in is a line of its own, as a classical set's rest is.
        val countries = groups.copy(sets = emptyList())
        keeper.keep(url, countries)
        val standIn = GroupRule(GroupTarget.Direct(), names = listOf("domain:set.example.org"))
        val input = GroupsInput(
            groups, servers, listOf("127.0.0.1"), ProgramSupport.BY_PATH, ListGroupsLimits.MEMBERS,
            sets = groups.sets.associate { it.name to SetEntry(rest = listOf(standIn)) },
            geo = keeper.ready(url, countries).geo,
        )
        val made = CoreInbound.groups(input, CoreInbound.Plan(CoreInbound.Proxy(2080, SocksLogin("tunnel", "made-up"))))
        folder.mkdirs()
        File(folder, "core.json").writeText(made.config)
        "servers ${made.servers}, left out ${made.leftOut}"
    }

    private val countryFiles = object : GeoFiles {
        override suspend fun entries(
            url: String,
            codes: Set<String>,
            tag: String?,
            proxy: SubscriptionFetchProxy?,
            into: GeoRecordSink
        ): GeoAnswer {
            for (code in codes) {
                // By the file asked: names for `geosite:`, a range for `geoip:`.
                val record = if ("geoip" in url.lowercase()) GeoFixtures.range("192.0.2.0", 24)
                else GeoFixtures.name(GeoFixtures.Name(2, "geo.example.com"))
                into.record(code, record, 0, record.size)
            }
            return GeoAnswer.Entries(null)
        }
    }

    /** What a panel does to its template: its servers under `proxies`, their names into the groups that ask. */
    private fun filled(template: String): String {
        val out = StringBuilder()
        val proxies = servers.withIndex().joinToString("") { (at, it) ->
            "  - {name: \"$it\", type: trojan, server: s$at.example.com, port: 443, password: made-up}\n"
        }
        var placed = false
        var item: String? = null
        val lines = template.lines()
        for ((at, line) in lines.withIndex()) {
            val indent = line.takeWhile { it == ' ' }
            val names = servers.joinToString("\n") { "$indent- \"$it\"" }
            val trimmed = line.trim()
            when {
                trimmed.startsWith("{%") -> Unit
                // Remnawave adds a list to a group that asks for one and has none.
                trimmed.startsWith("remnawave:") && lines.getOrNull(at + 1)?.trim() == "include-proxies: true" -> {
                    out.appendLine("$indent" + "proxies:")
                    out.appendLine(servers.joinToString("\n") { "$indent  - \"$it\"" })
                    out.appendLine(line)
                }
                // Top level: the panel's own servers.
                line.startsWith("proxies:") -> {
                    out.append("proxies:\n").append(proxies)
                    placed = true
                }
                "get_all_clash_configs" in line || "conf.get(\"proxies\"" in line -> {
                    if (!placed) out.append("proxies:\n").append(proxies)
                    placed = true
                }
                "clash_config_names" in line || "proxy_remarks" in line -> out.appendLine(names)
                trimmed.startsWith("{{") && "OnProxyIssue" !in line -> Unit
                // Where a panel adds to a list of its own: beside the items it has, whatever the comment's place.
                indent.isNotEmpty() && trimmed.startsWith("#") && "LEAVE THIS LINE" in line ->
                    out.appendLine(servers.joinToString("\n") { "${item ?: indent}- \"$it\"" })
                // A group the panel fills.
                indent.isNotEmpty() && trimmed.startsWith("proxies:") && "LEAVE THIS LINE" in line -> {
                    out.appendLine("$indent" + "proxies:")
                    out.appendLine(servers.joinToString("\n") { "$indent  - \"$it\"" })
                }
                // HiddifyPanel's variables stand for its groups; the rest is a country's code.
                else -> {
                    if (trimmed.startsWith("- ")) item = indent else if (trimmed.endsWith(":")) item = null
                    val named = VARIABLES.entries.fold(line) { text, (name, value) -> text.replace("{{$name}}", value) }
                    out.appendLine(named.replace(Regex("\\{\\{[^}]*}}"), "x"))
                }
            }
        }
        if (!placed) out.append("proxies:\n").append(proxies)
        return out.toString()
    }
}
