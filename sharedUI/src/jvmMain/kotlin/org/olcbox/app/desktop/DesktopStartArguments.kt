package org.olcbox.app.desktop

import org.olcbox.app.net.ImportLink

/**
 * What a desktop start reads from its command line.
 *
 * A URL handler passes text an outsider chose (a button on a seller's page) to
 * this program as an argument, and the program reads at least one switch from
 * its arguments. So one rule holds for the whole entry point: when any argument
 * is a link, or begins like one, the start is a link start and no other
 * argument is read, so a page cannot write a switch after its link.
 */
class DesktopStartArguments(args: Array<String>) {

    /** The first argument that is an import link, or null. */
    val link: String? = args.firstOrNull { ImportLink.payloadOf(it) != null }

    val isLinkStart: Boolean = link != null || args.any { looksLikeLink(it) }

    private val readable: List<String> = if (isLinkStart) emptyList() else args.toList()

    /** Whether the command line carries [switch]; never true on a link start. */
    fun has(switch: String): Boolean = switch in readable

    companion object {
        /** A scheme of ours in any letter case, even where the rest is no valid list. */
        fun looksLikeLink(argument: String): Boolean {
            val text = argument.trimStart().lowercase()
            return text.startsWith("${ImportLink.GHOSTLANE_SCHEME}:") || text.startsWith("${ImportLink.SCHEME}:")
        }

        /**
         * The arguments a restart of this process gets. A link start hands none
         * on: what follows a link may be text a page put there (a quote in the
         * URL can split what the system passes), and the restart is not a link
         * start, so it would read it as switches. The link was taken at the
         * first start. Without a link the list is unchanged.
         */
        fun forRestart(args: List<String>): List<String> =
            if (args.any { ImportLink.payloadOf(it) != null || looksLikeLink(it) }) emptyList() else args
    }
}
