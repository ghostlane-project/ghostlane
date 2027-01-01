package org.olcbox.app.data.datasource

import java.io.File
import kotlin.test.Test

/**
 * Public Clash templates, read where `GHOSTLANE_CLASH_TEMPLATES` names a folder
 * of them and skipped otherwise: none is kept in the repository. A template is
 * what a panel fills, so the servers it would add are put in here.
 */
class ClashGroupsTemplatesTest {
    private val servers = listOf("🇩🇪 Germany", "🇳🇱 Netherlands", "🇺🇸 US", "🇫🇮 Finland")

    @Test fun everyTemplateIsRead() {
        val folder = System.getenv("GHOSTLANE_CLASH_TEMPLATES")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val files = folder.listFiles().orEmpty().filter { it.extension in setOf("yaml", "yml") }.sortedBy { it.name }
        for (file in files) {
            val text = filled(file.readText())
            val entries = ListReader.read(text, "https://lists.example.org/t")?.bundle?.locations.orEmpty()
            val names = entries.mapNotNull { it.listName }.toSet()
            val read = readClashGroups(text, names)
            if (read == null) {
                println("TEMPLATE ${file.name}: servers ${names.size}, nothing read")
                continue
            }
            assertSound(read, names)
            println(
                "TEMPLATE ${file.name}: servers ${names.size}, groups ${read.groups.size}, rules ${read.rules.size}, " +
                    "sets ${read.sets.size}, rest ${read.rest.name}, kept ${clashGroups(text, names) != null}, left out ${read.leftOut}"
            )
        }
    }

    /** What a panel does to its template: its servers under `proxies`, their names into the groups that ask. */
    private fun filled(template: String): String {
        val out = StringBuilder()
        val proxies = servers.joinToString("") { "  - {name: \"$it\", type: trojan, server: a.example.com, port: 443, password: made-up}\n" }
        var placed = false
        var item: String? = null
        for (line in template.lines()) {
            val indent = line.takeWhile { it == ' ' }
            val names = servers.joinToString("\n") { "$indent- \"$it\"" }
            val trimmed = line.trim()
            when {
                trimmed.startsWith("{%") -> Unit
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
                    out.appendLine(line.replace(Regex("\\{\\{(On\\w+)}}"), "$1").replace(Regex("\\{\\{[^}]*}}"), "x"))
                }
            }
        }
        if (!placed) out.append("proxies:\n").append(proxies)
        return out.toString()
    }
}
