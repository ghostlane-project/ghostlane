package org.olcbox.app.desktop

import androidx.compose.runtime.snapshots.Snapshot
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.junit.Assume
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Like the system" on Linux, against a stand-in for the desktop's portal on a bus of the test's own. */
class DesktopSystemLookBusTest {

    private class Portal(private val scheme: Int) : PortalSettings {
        override fun getObjectPath() = PORTAL_PATH
        override fun Read(namespace: String, key: String): Variant<*> = Variant(Variant(UInt32(scheme.toLong())), "v")
    }

    private fun until(holds: () -> Boolean): Boolean {
        repeat(100) {
            if (holds()) return true
            Thread.sleep(50)
        }
        return holds()
    }

    @Test fun thePortalsSchemeIsReadAndFollowed() {
        val folder = Files.createTempDirectory("portal").toFile()
        val daemon = runCatching {
            ProcessBuilder(
                "dbus-daemon", "--session", "--nofork", "--print-address=1",
                "--address=unix:path=${File(folder, "bus").absolutePath}"
            ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        }.getOrNull()
        Assume.assumeTrue("skipped: no dbus-daemon on this machine", daemon != null)
        try {
            val address = daemon!!.inputStream.bufferedReader().readLine()
            // A desktop with no portal.
            PortalColorScheme(address, 5_000).use { assertTrue(it.isDark) }
            DBusConnectionBuilder.forAddress(address).withShared(false).build().use { bus ->
                // "No preference", which is how GNOME says light.
                val service = Portal(0)
                bus.exportObject(service.objectPath, service)
                bus.requestBusName("org.freedesktop.portal.Desktop")
                // Made as a composition makes it, which is where a press in the settings
                // does: the answer it waited for is the one it draws with.
                val composition = Snapshot.takeMutableSnapshot()
                try {
                    composition.enter { PortalColorScheme(address, 5_000).use { assertFalse(it.isDark) } }
                } finally {
                    composition.dispose()
                }
                PortalColorScheme(address, 5_000).use { look ->
                    assertFalse(look.isDark)
                    fun say(namespace: String, key: String, scheme: Int) = bus.sendMessage(
                        PortalSettings.SettingChanged(PORTAL_PATH, namespace, key, Variant(UInt32(scheme.toLong())))
                    )
                    say(APPEARANCE, COLOR_SCHEME, 1)
                    assertTrue(until { look.isDark })
                    // Another setting's number is not ours to take.
                    say(APPEARANCE, "contrast", 0)
                    say(APPEARANCE, COLOR_SCHEME, 2)
                    assertTrue(until { !look.isDark })
                }
            }
        } finally {
            daemon?.destroy()
            daemon?.waitFor(5, TimeUnit.SECONDS)
            folder.deleteRecursively()
        }
    }
}
