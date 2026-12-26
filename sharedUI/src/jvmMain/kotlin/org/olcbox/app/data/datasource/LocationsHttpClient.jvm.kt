package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.ProxyBuilder
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.net.RequestNames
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
            if (subscriptionProxy != null && ownLogin) {
                config { ownSocks5(subscriptionProxy) }
            } else if (subscriptionProxy != null) {
                proxy = ProxyBuilder.socks(subscriptionProxy.host, subscriptionProxy.port)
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
        val previous = Authenticator.getDefault()
        Authenticator.setDefault(subscriptionProxy.authenticator())
        try {
            block()
        } finally {
            Authenticator.setDefault(previous)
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

/** Whom a request beside any proxy asks for its host. A test puts its own in this place. */
internal var requestNames = RequestNames()

/** Finds its hosts as [requestNames] does. */
internal fun OkHttpClient.Builder.ownNames() {
    dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = requestNames.lookup(hostname)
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
