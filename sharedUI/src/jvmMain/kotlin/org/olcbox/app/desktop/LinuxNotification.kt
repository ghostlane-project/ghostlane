package org.olcbox.app.desktop

import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.MethodCall
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val NOTIFICATIONS = "org.freedesktop.Notifications"
private const val NOTIFICATIONS_PATH = "/org/freedesktop/Notifications"
private const val LIMIT_MS = 2_000L

/** The desktop's own notification service. It is there with a tray or without one. */
@DBusInterfaceName(NOTIFICATIONS)
internal interface FreedesktopNotifications : DBusInterface {
    @Suppress("FunctionName")
    fun Notify(
        appName: String,
        replacesId: UInt32,
        appIcon: String,
        summary: String,
        body: String,
        actions: List<String>,
        hints: Map<String, Variant<*>>,
        expireTimeout: Int
    ): UInt32
}

object LinuxNotification {

    /**
     * Shows one notification. Waits a few seconds at most, so it belongs off the
     * interface thread; false when the desktop has nobody to show it.
     */
    fun send(body: String): Boolean =
        sessionBusAddress(System::getenv) { java.io.File(it).exists() }?.let { send(it, body) } == true

    internal fun send(busAddress: String, body: String): Boolean {
        val worker = Executors.newSingleThreadExecutor { task ->
            Thread(task, "ghostlane-notification").apply { isDaemon = true }
        }
        return try {
            worker.submit<Boolean> {
                MethodCall.setDefaultTimeout(LIMIT_MS)
                DBusConnectionBuilder.forAddress(busAddress).withShared(false).build().use { bus ->
                    bus.getRemoteObject(NOTIFICATIONS, NOTIFICATIONS_PATH, FreedesktopNotifications::class.java)
                        .Notify(
                            "Ghostlane",
                            UInt32(0),
                            LinuxLinkRegistration.ICON_NAME,
                            "Ghostlane",
                            // A service may read the body as markup.
                            body.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"),
                            emptyList(),
                            emptyMap(),
                            -1
                        )
                }
                true
            }.get(2 * LIMIT_MS, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            false
        } finally {
            worker.shutdown()
        }
    }
}
