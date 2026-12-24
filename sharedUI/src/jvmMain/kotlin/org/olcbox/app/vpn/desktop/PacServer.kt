package org.olcbox.app.vpn.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.BindException
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

class PacServer(
    private val host: String = PAC_HOST,
    private val port: Int = PAC_PORT,
    private val sparePort: Int = PAC_PORT_SPARE
) {
    private var server: HttpServer? = null
    @Volatile
    private var socksTarget = SocksTarget(LOCAL_SOCKS_HOST, LOCAL_SOCKS_PORT, "", "")
    private var executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "OlcboxPacServer").apply { isDaemon = true }
    }

    val url: String
        get() = "http://$host:${server?.address?.port ?: port}/proxy.pac"

    fun start(
        socksHost: String = LOCAL_SOCKS_HOST,
        socksPort: Int = LOCAL_SOCKS_PORT,
        socksUsername: String = "",
        socksPassword: String = ""
    ) {
        updateSocksTarget(socksHost, socksPort, socksUsername, socksPassword)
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
        socksPort: Int = LOCAL_SOCKS_PORT,
        socksUsername: String = "",
        socksPassword: String = ""
    ) {
        socksTarget = SocksTarget(
            host = socksHost.ifBlank { LOCAL_SOCKS_HOST },
            port = socksPort,
            username = socksUsername,
            password = socksPassword
        )
    }

    internal fun currentPacContent(): String {
        val target = socksTarget
        return generatePac(target.host, target.port, target.username, target.password)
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
        val port: Int,
        val username: String,
        val password: String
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

        fun generatePac(
            socksHost: String = LOCAL_SOCKS_HOST,
            socksPort: Int = LOCAL_SOCKS_PORT,
            socksUsername: String = "",
            socksPassword: String = ""
        ): String {
            val target = socksProxyTarget(socksHost, socksPort, socksUsername, socksPassword)
            // SOCKS first, SOCKS5 second. "SOCKS5" is a Chrome/Firefox extension that
            // macOS's own stack (CFNetwork) does not recognise, and a system-wide PAC
            // whose first entry is unknown falls through to DIRECT instead of trying
            // the next one — the proxy reads as enabled while every request goes out
            // untunnelled. "SOCKS" is the standard token and CFNetwork speaks SOCKS5
            // behind it; browsers that prefer the explicit form still find it second.
            return """
                function FindProxyForURL(url, host) {
                  if (isPlainHostName(host)) return "DIRECT";
                  if (host == "localhost" || host == "127.0.0.1" || host == "::1") return "DIRECT";
                  if (shExpMatch(host, "127.*")) return "DIRECT";
                  return "SOCKS $target; SOCKS5 $target";
                }
            """.trimIndent()
        }

        private fun socksProxyTarget(
            socksHost: String,
            socksPort: Int,
            socksUsername: String,
            socksPassword: String
        ): String {
            val hostPort = "${socksHost.ifBlank { LOCAL_SOCKS_HOST }}:$socksPort"
            if (socksUsername.isBlank()) return hostPort

            val userInfo = buildString {
                append(socksUsername.percentEncodeUserInfo())
                if (socksPassword.isNotEmpty()) {
                    append(':')
                    append(socksPassword.percentEncodeUserInfo())
                }
            }
            return "$userInfo@$hostPort"
        }

        private fun String.percentEncodeUserInfo(): String {
            val bytes = toByteArray(StandardCharsets.UTF_8)
            return buildString(bytes.size) {
                bytes.forEach { byte ->
                    val value = byte.toInt() and 0xff
                    val char = value.toChar()
                    if (char.isUnreservedUserInfoChar()) {
                        append(char)
                    } else {
                        append('%')
                        append(value.toString(16).uppercase().padStart(2, '0'))
                    }
                }
            }
        }

        private fun Char.isUnreservedUserInfoChar(): Boolean {
            return this in 'A'..'Z' ||
                    this in 'a'..'z' ||
                    this in '0'..'9' ||
                    this == '-' ||
                    this == '.' ||
                    this == '_' ||
                    this == '~'
        }
    }
}
