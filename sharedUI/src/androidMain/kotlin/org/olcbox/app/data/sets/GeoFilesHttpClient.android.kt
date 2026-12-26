package org.olcbox.app.data.sets

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import org.olcbox.app.data.datasource.ownNames
import org.olcbox.app.data.datasource.ownSocks5
import org.olcbox.app.data.repository.SubscriptionFetchProxy

internal actual fun createGeoFilesHttpClient(proxy: SubscriptionFetchProxy?): HttpClient = HttpClient(OkHttp) {
    expectSuccess = false
    engine {
        config { if (proxy != null) ownSocks5(proxy) else ownNames() }
    }
    install(HttpTimeout) {
        connectTimeoutMillis = GEO_CONNECT_TIMEOUT_MS
        requestTimeoutMillis = GEO_REQUEST_TIMEOUT_MS
        socketTimeoutMillis = GEO_SOCKET_TIMEOUT_MS
    }
}
