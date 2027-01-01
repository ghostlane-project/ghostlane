package org.olcbox.app.data.sets

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.olcbox.app.vpn.desktop.engine.host.HostAssets
import org.olcbox.app.vpn.desktop.engine.host.HostEvent
import org.olcbox.app.vpn.desktop.engine.host.HostEvents
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** The converter as the computers have it: `ghostlane-engine convert-sets`. */
internal class EngineSetsConverter(private val program: () -> Path = HostAssets::resolve) : SetsConverter {
    override suspend fun convert(request: String): Boolean = withContext(Dispatchers.IO) {
        val file = Files.createTempFile("ghostlane-sets-", ".json")
        val output = Files.createTempFile("ghostlane-sets-", ".log")
        try {
            Files.writeString(file, request)
            // Into a file: a full pipe would hold the program while it is waited for.
            val process = ProcessBuilder(program().toString(), "convert-sets", "--session", file.toString())
                .redirectOutput(output.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (!process.waitFor(WAIT_MINUTES, TimeUnit.MINUTES)) {
                process.destroyForcibly()
                return@withContext false
            }
            Files.readAllLines(output).any { (HostEvents.parse(it) as? HostEvent.SetsConverted)?.ok == true }
        } catch (_: Exception) {
            false
        } finally {
            Files.deleteIfExists(file)
            Files.deleteIfExists(output)
        }
    }

    private companion object {
        const val WAIT_MINUTES = 5L
    }
}
