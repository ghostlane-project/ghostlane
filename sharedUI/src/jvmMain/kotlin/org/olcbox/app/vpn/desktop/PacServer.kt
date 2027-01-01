package org.olcbox.app.vpn.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.BindException
import java.net.InetSocketAddress
import java.util.concurrent.Executors

class PacServer(
    private val host: String = PAC_HOST,
    private val port: Int = PAC_PORT,
    private val sparePort: Int = PAC_PORT_SPARE
) {
    private var server: HttpServer? = null
    @Volatile
    private var socksTarget = SocksTarget(LOCAL_SOCKS_HOST, LOCAL_SOCKS_PORT)
    private var executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "OlcboxPacServer").apply { isDaemon = true }
    }

    val url: String
        get() = "http://$host:${server?.address?.port ?: port}/proxy.pac"

    fun start(
        socksHost: String = LOCAL_SOCKS_HOST,
        socksPort: Int = LOCAL_SOCKS_PORT
    ) {
        updateSocksTarget(socksHost, socksPort)
        if (server != null) return
        executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "OlcboxPacServer").apply { isDaemon = true }
        }
        server = listen().also { httpServer ->
            // Answered only to a request that names this server by its own address: a page that reaches
            // the port through a name it controls (a rebound one) sends that name, and gets nothing.
            val bound = httpServer.address.port
            httpServer.createContext("/proxy.pac") { exchange ->
                if (hostAllowed(exchange.requestHeaders.getFirst("Host"), bound)) exchange.respond(currentPacContent())
                else exchange.refuse()
            }
            httpServer.createContext("/") { exchange ->
                if (hostAllowed(exchange.requestHeaders.getFirst("Host"), bound)) exchange.respond(currentPacContent())
                else exchange.refuse()
            }
            httpServer.executor = executor
            httpServer.start()
        }
    }

    /** On [port], or on [sparePort] while another program holds it. */
    private fun listen(): HttpServer = try {
        HttpServer.create(InetSocketAddress(host, port), 0)
    } catch (taken: BindException) {
        try {
            HttpServer.create(InetSocketAddress(host, sparePort), 0)
        } catch (alsoTaken: BindException) {
            throw BindException(
                "ports $port and $sparePort are held by other programs; quit the other VPN or proxy and connect again"
            ).apply { initCause(alsoTaken) }
        }
    }

    fun updateSocksTarget(
        socksHost: String = LOCAL_SOCKS_HOST,
        socksPort: Int = LOCAL_SOCKS_PORT
    ) {
        socksTarget = SocksTarget(
            host = socksHost.ifBlank { LOCAL_SOCKS_HOST },
            port = socksPort
        )
    }

    internal fun currentPacContent(): String {
        val target = socksTarget
        return generatePac(target.host, target.port)
    }

    fun stop() {
        server?.stop(0)
        server = null
        executor.shutdownNow()
    }

    private fun HttpExchange.respond(body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        responseHeaders.add("Content-Type", "application/x-ns-proxy-autoconfig; charset=utf-8")
        sendResponseHeaders(200, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    /** 403 and no body. */
    private fun HttpExchange.refuse() {
        sendResponseHeaders(403, -1)
        close()
    }

    private data class SocksTarget(
        val host: String,
        val port: Int
    )

    companion object {
        const val PAC_HOST = "127.0.0.1"
        const val PAC_PORT = 10809

        /** Where the server goes while another program holds [PAC_PORT]; ours too when it is found left behind. */
        const val PAC_PORT_SPARE = 20809
        const val LOCAL_SOCKS_HOST = "127.0.0.1"
        const val LOCAL_SOCKS_PORT = 10808

        /** Whether [header], a request's Host, is `127.0.0.1:<port>` or `localhost:<port>` for this server's [port]. */
        internal fun hostAllowed(header: String?, port: Int): Boolean {
            val host = header?.trim()?.lowercase() ?: return false
            return host == "127.0.0.1:$port" || host == "localhost:$port"
        }

        /** The file has no login: a room is put behind a front ([org.olcbox.app.vpn.desktop.engine.RoomEngine.frontInRoomFor]). */
        fun generatePac(socksHost: String = LOCAL_SOCKS_HOST, socksPort: Int = LOCAL_SOCKS_PORT): String {
            val target = "${socksHost.ifBlank { LOCAL_SOCKS_HOST }}:$socksPort"
            // SOCKS5 first, for Chrome, Edge and Firefox: they send the name with it. WinINET does
            // not know "SOCKS5", passes over it and takes "PROXY": the port speaks HTTP CONNECT as
            // well, which carries the name too. "SOCKS" is version 4, for which a program asks the
            // network's own resolver for every name itself (ghostlane-project/ghostlane#413), so it
            // is last, for what knows neither of the others. Every listener named here therefore
            // speaks all three: a line's core does, and a room stands behind a front that does.
            // Only Windows reads this file: macOS, whose own stack gives up at a word it does not
            // know, is set a SOCKS proxy of its own ([MacOsProxyController]).
            return """
                function FindProxyForURL(url, host) {
                  if (isPlainHostName(host)) return "DIRECT";
                  if (host == "localhost" || host == "127.0.0.1" || host == "::1") return "DIRECT";
                  if (shExpMatch(host, "127.*")) return "DIRECT";
                  return "SOCKS5 $target; PROXY $target; SOCKS $target";
                }
            """.trimIndent()
        }
    }
}
