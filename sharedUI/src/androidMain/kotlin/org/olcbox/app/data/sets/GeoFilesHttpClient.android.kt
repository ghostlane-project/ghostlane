package org.olcbox.app.data.sets

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import org.olcbox.app.data.datasource.ownSocks5
import org.olcbox.app.data.repository.SubscriptionFetchProxy

internal actual fun createGeoFilesHttpClient(proxy: SubscriptionFetchProxy?): HttpClient = HttpClient(OkHttp) {
    expectSuccess = false
    engine {
        if (proxy != null) config { ownSocks5(proxy) }
    }
    install(HttpTimeout) {
        connectTimeoutMillis = GEO_CONNECT_TIMEOUT_MS
        requestTimeoutMillis = GEO_REQUEST_TIMEOUT_MS
        socketTimeoutMillis = GEO_SOCKET_TIMEOUT_MS
    }
}
