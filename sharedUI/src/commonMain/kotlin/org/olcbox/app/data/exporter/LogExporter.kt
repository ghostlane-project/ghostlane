package org.olcbox.app.data.exporter

/** The person closed the picker or the share sheet. Their own choice, so no screen answers it. */
class ExportCancelled : Exception()

interface LogExporter {
    suspend fun writeLogs(target: Any, content: String): Result<String>
    suspend fun shareLogs(content: String): Result<String> {
        return Result.failure(UnsupportedOperationException("Log sharing is not available on this platform"))
    }
}
