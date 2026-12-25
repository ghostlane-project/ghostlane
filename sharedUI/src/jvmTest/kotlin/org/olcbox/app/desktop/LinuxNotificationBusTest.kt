package org.olcbox.app.desktop

import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.junit.Assume
import java.io.File
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The notification on a bus of the test's own, with a stand-in for the desktop's service. */
class LinuxNotificationBusTest {

    private class Service : FreedesktopNotifications {
        val said = LinkedBlockingQueue<List<String>>()
        override fun getObjectPath() = "/org/freedesktop/Notifications"
        override fun Notify(
            appName: String,
            replacesId: UInt32,
            appIcon: String,
            summary: String,
            body: String,
            actions: List<String>,
            hints: Map<String, Variant<*>>,
            expireTimeout: Int
        ): UInt32 {
            said.put(listOf(appName, appIcon, summary, body))
            return UInt32(1)
        }
    }

    @Test fun theDesktopIsToldWithTheAppsNameAndIconAndPlainText() {
        val folder = Files.createTempDirectory("notify").toFile()
        val daemon = runCatching {
            ProcessBuilder(
                "dbus-daemon", "--session", "--nofork", "--print-address=1",
                "--address=unix:path=${File(folder, "bus").absolutePath}"
            ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        }.getOrNull()
        Assume.assumeTrue("skipped: no dbus-daemon on this machine", daemon != null)
        try {
            val address = daemon!!.inputStream.bufferedReader().readLine()
            // Nobody to show it yet.
            assertFalse(LinuxNotification.send(address, "early"))
            DBusConnectionBuilder.forAddress(address).withShared(false).build().use { bus ->
                val service = Service()
                bus.exportObject(service.objectPath, service)
                bus.requestBusName("org.freedesktop.Notifications")
                assertTrue(LinuxNotification.send(address, "a <b> & c"))
                assertEquals(
                    listOf("Ghostlane", "ghostlane", "Ghostlane", "a &lt;b&gt; &amp; c"),
                    service.said.poll(5, TimeUnit.SECONDS)
                )
            }
        } finally {
            daemon?.destroy()
            daemon?.waitFor(5, TimeUnit.SECONDS)
            folder.deleteRecursively()
        }
    }
}
