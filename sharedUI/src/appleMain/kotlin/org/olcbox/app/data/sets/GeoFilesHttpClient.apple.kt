package org.olcbox.app.data.sets

import io.ktor.client.HttpClient
import org.olcbox.app.data.datasource.createProxyHttpClient
import org.olcbox.app.data.repository.SubscriptionFetchProxy

/** The client the lists are fetched with: it keeps no login for the whole process to wait for. */
internal actual fun createGeoFilesHttpClient(proxy: SubscriptionFetchProxy?): HttpClient = createProxyHttpClient(
    subscriptionProxy = proxy,
    connectTimeoutMs = GEO_CONNECT_TIMEOUT_MS,
    requestTimeoutMs = GEO_REQUEST_TIMEOUT_MS,
    socketTimeoutMs = GEO_SOCKET_TIMEOUT_MS
)
