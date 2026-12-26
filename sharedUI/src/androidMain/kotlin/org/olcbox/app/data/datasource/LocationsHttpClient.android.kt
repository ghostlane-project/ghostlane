package org.olcbox.app.data.datasource

import android.os.Build
import io.ktor.client.HttpClient
import io.ktor.client.engine.ProxyBuilder
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.net.AndroidRequestNames
import java.net.Authenticator
import java.net.InetAddress
import java.net.PasswordAuthentication
import java.net.Proxy

internal actual fun createProxyHttpClient(
    subscriptionProxy: SubscriptionFetchProxy?,
    connectTimeoutMs: Long,
    requestTimeoutMs: Long,
    socketTimeoutMs: Long,
    followRedirects: Boolean,
    ownLogin: Boolean
): HttpClient {
    return HttpClient(OkHttp) {
        expectSuccess = false
        this.followRedirects = followRedirects

        engine {
            if (subscriptionProxy != null) {
                if (ownLogin || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                    // Android 6's java.net speaks SOCKS4 alone, which carries no password, and
                    // takes no unresolved host: through a port that demands a login (every tun
                    // session's core) each request failed, and with it the check of every
                    // session. The SOCKS5 handshake is this client's own there.
                    config { ownSocks5(subscriptionProxy) }
                } else {
                    proxy = ProxyBuilder.socks(subscriptionProxy.host, subscriptionProxy.port)
                }
            } else {
                config { ownNames() }
            }
        }

        install(HttpTimeout) {
            connectTimeoutMillis = connectTimeoutMs
            requestTimeoutMillis = requestTimeoutMs
            socketTimeoutMillis = socketTimeoutMs
        }
    }
}

internal actual suspend fun <T> withProxyAuthentication(
    subscriptionProxy: SubscriptionFetchProxy?,
    block: suspend () -> T
): T {
    if (subscriptionProxy == null || subscriptionProxy.username.isBlank()) {
        return block()
    }

    return proxyAuthenticatorMutex.withLock {
        Authenticator.setDefault(subscriptionProxy.authenticator())
        try {
            block()
        } finally {
            Authenticator.setDefault(null)
        }
    }
}

/** Connects through [proxy] with sockets of the app's own, which carry the login themselves. */
internal fun OkHttpClient.Builder.ownSocks5(proxy: SubscriptionFetchProxy) {
    proxy(Proxy.NO_PROXY)
    socketFactory(Socks5SocketFactory(proxy))
    dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = Socks5SocketFactory.hostnameToProxy(hostname)
    })
}

/** Finds its hosts as [AndroidRequestNames] does. */
internal fun OkHttpClient.Builder.ownNames() {
    dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = AndroidRequestNames.names.lookup(hostname)
    })
}

private val proxyAuthenticatorMutex = Mutex()

private fun SubscriptionFetchProxy.authenticator(): Authenticator {
    val proxy = this
    return object : Authenticator() {
        override fun getPasswordAuthentication(): PasswordAuthentication? {
            val matchesProxyHost = requestingHost == null ||
                requestingHost == proxy.host ||
                requestingSite?.hostAddress == proxy.host
            if (!matchesProxyHost || requestingPort != proxy.port) {
                return null
            }
            return PasswordAuthentication(proxy.username, proxy.password.toCharArray())
        }
    }
}
