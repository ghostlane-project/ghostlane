package org.olcbox.app.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.jetbrains.skiko.SystemTheme
import org.jetbrains.skiko.currentSystemTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val PORTAL = "org.freedesktop.portal.Desktop"
internal const val PORTAL_PATH = "/org/freedesktop/portal/desktop"
internal const val APPEARANCE = "org.freedesktop.appearance"
internal const val COLOR_SCHEME = "color-scheme"

/** The desktop portal's settings, which every current Linux desktop answers for. */
@DBusInterfaceName("org.freedesktop.portal.Settings")
internal interface PortalSettings : DBusInterface {
    @Suppress("FunctionName")
    fun Read(namespace: String, key: String): Variant<*>

    class SettingChanged(path: String, @JvmField val namespace: String, @JvmField val key: String, @JvmField val value: Variant<*>) :
        DBusSignal(path, namespace, key, value)
}

/**
 * The portal's color scheme on the bus at [busAddress], read once and then
 * followed. Making it waits for the first answer no longer than [waitMs], so
 * that the first frame is in the right look where the portal is quick and the
 * window is not held where it is not; a late answer redraws.
 *
 * Until a portal answers, and where there is none, it is dark: the look the app
 * has had there all along. "No preference" is light, which is what a desktop's
 * own apps make of it (GNOME says it for its light style).
 */
internal class PortalColorScheme(busAddress: String, waitMs: Long = 500) : AutoCloseable {
    /** Only says that an answer came: what is drawn with it is drawn again. */
    private val answers = mutableStateOf(Unit, neverEqualPolicy())

    /**
     * The answer itself, and not in [answers]. The choice in the settings makes
     * this object in the middle of a composition, whose view of the states is
     * older than the answer it waits for: it would be drawn dark first.
     */
    @Volatile
    private var dark = true

    val isDark: Boolean
        get() {
            answers.value
            return dark
        }

    @Volatile
    private var bus: DBusConnection? = null

    init {
        val answered = CountDownLatch(1)
        thread(name = "ghostlane-portal", isDaemon = true) {
            try {
                val connection = DBusConnectionBuilder.forAddress(busAddress).withShared(false).build()
                bus = connection
                // Heard before it is asked, so that no change falls between.
                connection.addSigHandler(
                    PortalSettings.SettingChanged::class.java,
                    DBusSigHandler { if (it.namespace == APPEARANCE && it.key == COLOR_SCHEME) take(it.value) }
                )
                take(connection.getRemoteObject(PORTAL, PORTAL_PATH, PortalSettings::class.java).Read(APPEARANCE, COLOR_SCHEME))
            } catch (_: Exception) {
                // No bus or no portal: it stays dark.
            } finally {
                answered.countDown()
            }
        }
        answered.await(waitMs, TimeUnit.MILLISECONDS)
    }

    /** `Read` wraps its answer in a variant of a variant, the signal in one. */
    private fun take(answer: Any?) {
        var value = answer
        while (value is Variant<*>) value = value.value
        val scheme = (value as? UInt32)?.toInt() ?: return
        dark = scheme == PREFERS_DARK
        answers.value = Unit
    }

    override fun close() {
        runCatching { bus?.close() }
    }

    private companion object {
        const val PREFERS_DARK = 1
    }
}

/** Kept for as long as the app runs, and made at the first question. */
private val portal: PortalColorScheme? by lazy {
    sessionBusAddress(System::getenv) { java.io.File(it).exists() }?.let { PortalColorScheme(it) }
}

/**
 * Whether the system of this computer asks for dark, outside composition. In it,
 * the Linux answer is read as state and followed.
 */
internal fun desktopSystemIsDark(): Boolean =
    if (DesktopPaths.os == DesktopOs.Linux) portal?.isDark ?: true else currentSystemTheme != SystemTheme.LIGHT
