package org.olcbox.app.net

import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * The addresses of the hosts the app itself asks beside any proxy: a server
 * list's, the ones a list's routing names, the updates'. The system's resolver
 * is asked first, and [others] when it does not know the host or keeps silent,
 * as for a server's own name ([ServerNames.firstToKnow]): a list that is not
 * downloaded leaves the app with nothing to connect to.
 */
internal class RequestNames(
    private val others: () -> List<String> = { RoutingDefaults.PUBLIC_DNS },
    private val system: (String) -> List<String> = { InetAddress.getAllByName(it).mapNotNull { a -> a.hostAddress } },
    private val ask: (server: String, host: String) -> List<String> = { server, name -> ServerNames.ask(server, name) },
    private val slowMs: Long = ServerNames.SLOW_MS,
) {
    /** Blocks, as an HTTP client's own question does. Throws when nobody knows [host]. */
    fun lookup(host: String): List<InetAddress> = runBlocking {
        val beside = runCatching(others).getOrDefault(emptyList())
        ServerNames.firstToKnow(listOf({ system(host) }) + beside.map { server -> { ask(server, host) } }, slowMs)
    }.map { address(host, it) }.ifEmpty { throw UnknownHostException(host) }

    /** [text] as an address that carries the name it was asked by: without one, whoever prints it asks for its name. */
    private fun address(host: String, text: String): InetAddress =
        InetAddress.getByName(text).let { if ('%' in text) it else InetAddress.getByAddress(host, it.address) }
}
