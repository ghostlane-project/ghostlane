package org.olcbox.app.data.exporter

import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.olcbox.app.ios.IosMessageCallback
import org.olcbox.app.ios.IosPlatformBridge

class IosLogExporter(
    private val platformBridge: IosPlatformBridge
) : LogExporter {
    override suspend fun writeLogs(target: Any, content: String): Result<String> {
        val defaultName = (target as? String)?.ifBlank { DEFAULT_LOG_FILE_NAME } ?: DEFAULT_LOG_FILE_NAME
        return platformBridge.awaitMessage { callback ->
            saveLogs(defaultName, content, callback)
        }
    }

    override suspend fun shareLogs(content: String): Result<String> {
        return platformBridge.awaitMessage { callback ->
            shareLogs(DEFAULT_LOG_FILE_NAME, content, callback)
        }
    }

    private suspend fun IosPlatformBridge.awaitMessage(
        block: IosPlatformBridge.(IosMessageCallback) -> Unit
    ): Result<String> = suspendCancellableCoroutine { continuation ->
        fun answer(result: Result<String>) {
            if (continuation.isActive) continuation.resume(result)
        }
        block(object : IosMessageCallback {
            // No path to name and nothing to add: the screen has its own words.
            override fun onSuccess() = answer(Result.success(""))

            override fun onError() = answer(Result.failure(IllegalStateException()))

            override fun onCancelled() = answer(Result.failure(ExportCancelled()))
        })
    }

    private companion object {
        const val DEFAULT_LOG_FILE_NAME = "ghostlane-logs.txt"
    }
}
