package org.olcbox.app.desktop

import org.freedesktop.dbus.connections.IDisconnectCallback
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.messages.MethodCall
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities

/**
 * The tray icon on Linux, as KDE, XFCE, Cinnamon, MATE, Budgie, LXQt and GNOME
 * with the AppIndicator extension draw it: `org.kde.StatusNotifierItem` with a
 * `com.canonical.dbusmenu` menu. `java.awt.TrayIcon` speaks the old XEmbed
 * protocol there, which some of these answer with no click at all.
 *
 * All work on the bus is on a thread of its own and every call on it has a time
 * limit, so a stuck or vanished bus costs the caller a few seconds at [show]
 * and nothing afterwards. The callbacks arrive on the interface thread.
 *
 * - [onActivate]: a left click on the icon.
 * - [onMenu]: a menu row was chosen; its [TrayMenuRow.id].
 * - [onShownChanged]: after [show] has answered, the icon appeared (the panel
 *   came late) or went (the panel or the bus is gone). The caller puts its
 *   fallback away or brings it back.
 */
class LinuxTray internal constructor(
    private val onActivate: () -> Unit,
    private val onMenu: (Int) -> Unit,
    private val onShownChanged: (Boolean) -> Unit,
    private val busAddress: String?,
    private val deliver: (Runnable) -> Unit
) : AutoCloseable {

    constructor(
        onActivate: () -> Unit,
        onMenu: (Int) -> Unit,
        onShownChanged: (Boolean) -> Unit = {}
    ) : this(onActivate, onMenu, onShownChanged, desktopSessionBus(), { SwingUtilities.invokeLater(it) })

    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "ghostlane-tray").apply { isDaemon = true }
    }

    private val menu = TrayMenuModel()

    @Volatile
    private var state = TrayState("", "", emptyList(), emptyList())

    // The worker's alone.
    private var connection: DBusConnection? = null
    private var service = ""

    // Under the lock of `this`: whether a panel has the icon, and what the
    // caller was last told (null before show has answered).
    private var shown = false
    private var told: Boolean? = null

    @Volatile
    private var closed = false

    /**
     * Puts the icon in the tray. False when it is not there now: no session bus,
     * no `org.kde.StatusNotifierWatcher`, or no panel behind it; the caller then
     * takes another way. With a session bus the item stays ready and
     * [onShownChanged] says when a panel takes it; [close] gives that up.
     * Waits at most a few seconds.
     */
    fun show(state: TrayState): Boolean {
        if (closed) return false
        update(state)
        onWorker { connect() }?.let { task ->
            runCatching { task.get(SHOW_LIMIT_SECONDS, TimeUnit.SECONDS) }
        }
        return synchronized(this) { shown.also { told = it } }
    }

    /** What the tray says from now on. Returns at once. */
    fun update(state: TrayState) {
        onWorker { apply(state) }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { worker.submit { disconnect() } }
        worker.shutdown()
        runCatching { worker.awaitTermination(CLOSE_LIMIT_SECONDS, TimeUnit.SECONDS) }
    }

    private fun onWorker(task: () -> Unit) = try {
        // Nothing of the bus may reach the caller: a tray is never worth a crash.
        worker.submit { runCatching(task) }
    } catch (_: RejectedExecutionException) {
        null
    }

    private fun apply(next: TrayState) {
        val old = state
        val change = menu.replace(next.menu)
        state = next
        val bus = connection?.takeIf { it.isConnected } ?: return
        if (old.icons != next.icons) bus.sendMessage(StatusNotifierItem.NewIcon(ITEM_PATH))
        if (old.title != next.title) bus.sendMessage(StatusNotifierItem.NewTitle(ITEM_PATH))
        if (old.title != next.title || old.tooltip != next.tooltip) {
            bus.sendMessage(StatusNotifierItem.NewToolTip(ITEM_PATH))
        }
        if (old.rightToLeft != next.rightToLeft) {
            val direction: Map<String, Variant<*>> =
                mapOf("TextDirection" to Variant(if (next.rightToLeft) "rtl" else "ltr"))
            bus.sendMessage(Properties.PropertiesChanged(MENU_PATH, MENU_INTERFACE, direction, emptyList()))
        }
        when (change) {
            TrayMenuChange.None -> Unit
            is TrayMenuChange.Layout -> bus.sendMessage(
                DbusMenu.LayoutUpdated(MENU_PATH, UInt32(change.revision.toLong()), 0)
            )
            is TrayMenuChange.Rows -> bus.sendMessage(
                DbusMenu.ItemsPropertiesUpdated(
                    MENU_PATH,
                    change.changed.map { MenuRowProperties(it.id, trayMenuProperties(it)) },
                    emptyList()
                )
            )
        }
    }

    private fun connect() {
        if (connection?.isConnected == true) return
        val address = busAddress ?: return
        val bus = openBus(address) {
            onWorker { setShown(false) }
        }
        try {
            bus.exportObject(ITEM_PATH, TrayItemObject({ state }) { deliver(Runnable { onActivate() }) })
            bus.exportObject(
                MENU_PATH,
                TrayMenuObject(menu, { state.rightToLeft }) { id -> deliver(Runnable { onMenu(id) }) }
            )
            val name = "$ITEM_INTERFACE-${ProcessHandle.current().pid()}-1"
            // A bus that refuses the name still knows us by the connection's own.
            service = runCatching { bus.requestBusName(name); name }.getOrElse { bus.uniqueName }
            connection = bus
            listen(bus)
            register()
        } catch (failure: Exception) {
            disconnect()
            throw failure
        }
    }

    /** A panel may start after us, or crash and start again. */
    private fun listen(bus: DBusConnection) {
        val watcher = DBusMatchRuleBuilder.create()
            .withType(DBus.NameOwnerChanged::class.java)
            .withArg0123(0, WATCHER_NAME)
            .build()
        bus.addSigHandler(watcher, DBusSigHandler<DBus.NameOwnerChanged> { signal ->
            if (signal.name == WATCHER_NAME) {
                onWorker { if (signal.newOwner.isEmpty()) setShown(false) else register() }
            }
        })
        // Registering again is harmless, and asks once more whether there is a panel.
        bus.addSigHandler(
            StatusNotifierWatcher.StatusNotifierHostRegistered::class.java,
            DBusSigHandler { onWorker { register() } }
        )
        bus.addSigHandler(
            StatusNotifierWatcher.StatusNotifierHostUnregistered::class.java,
            DBusSigHandler { onWorker { register() } }
        )
    }

    private fun register() {
        val bus = connection ?: return
        val registered = runCatching {
            if (!hasWatcher(bus)) return@runCatching false
            bus.getRemoteObject(WATCHER_NAME, WATCHER_PATH, StatusNotifierWatcher::class.java, false)
                .RegisterStatusNotifierItem(service)
            hasPanel(bus)
        }.getOrDefault(false)
        setShown(registered)
    }

    private fun disconnect() {
        val bus = connection
        connection = null
        runCatching { bus?.disconnect() }
        setShown(false)
    }

    private fun setShown(now: Boolean) {
        val news = synchronized(this) {
            shown = now
            val before = told
            if (before == null || before == now || closed) {
                false
            } else {
                told = now
                true
            }
        }
        if (news) deliver(Runnable { onShownChanged(now) })
    }

    companion object {
        private const val SHOW_LIMIT_SECONDS = 3L
        private const val CLOSE_LIMIT_SECONDS = 2L
        private const val CALL_LIMIT_MS = 2_000L

        /**
         * Whether a tray that [show] would work with is there now, without
         * showing anything. Waits at most a few seconds.
         */
        fun isAvailable(): Boolean = isAvailable(desktopSessionBus())

        internal fun isAvailable(busAddress: String?): Boolean {
            val address = busAddress ?: return false
            val worker = Executors.newSingleThreadExecutor { task ->
                Thread(task, "ghostlane-tray-probe").apply { isDaemon = true }
            }
            return try {
                worker.submit<Boolean> {
                    val bus = openBus(address) {}
                    try {
                        hasWatcher(bus) && hasPanel(bus)
                    } finally {
                        bus.disconnect()
                    }
                }.get(SHOW_LIMIT_SECONDS, TimeUnit.SECONDS)
            } catch (_: Exception) {
                false
            } finally {
                worker.shutdown()
            }
        }

        private fun openBus(address: String, lost: () -> Unit): DBusConnection {
            // The library is written against a logging interface that says on the
            // console that it has no logger behind it. This app has none.
            if (System.getProperty(SLF4J_VERBOSITY) == null) System.setProperty(SLF4J_VERBOSITY, "ERROR")
            MethodCall.setDefaultTimeout(CALL_LIMIT_MS)
            return DBusConnectionBuilder.forAddress(address)
                .withShared(false)
                .withDisconnectCallback(object : IDisconnectCallback {
                    override fun disconnectOnError(_ex: IOException) = lost()
                    override fun clientDisconnect() = lost()
                })
                .transportConfig().withTimeout(CALL_LIMIT_MS.toInt()).back()
                .build()
        }

        private const val SLF4J_VERBOSITY = "slf4j.internal.verbosity"

        private fun hasWatcher(bus: DBusConnection): Boolean =
            bus.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
                .NameHasOwner(WATCHER_NAME)

        private fun hasPanel(bus: DBusConnection): Boolean = runCatching {
            bus.getRemoteObject(WATCHER_NAME, WATCHER_PATH, Properties::class.java, false)
                .Get<Boolean>(WATCHER_NAME, "IsStatusNotifierHostRegistered")
        }.getOrDefault(false)
    }
}

private fun desktopSessionBus(): String? =
    if (DesktopPaths.os != DesktopOs.Linux) null else sessionBusAddress(System::getenv) { File(it).exists() }

/**
 * The session bus this program can reach. Only a socket with a path: the JDK
 * cannot open the abstract sockets some older sessions use.
 */
internal fun sessionBusAddress(env: (String) -> String?, exists: (String) -> Boolean): String? {
    val named = env("DBUS_SESSION_BUS_ADDRESS")
    if (!named.isNullOrBlank()) {
        return named.split(';').firstOrNull { address ->
            address.startsWith("unix:") &&
                address.removePrefix("unix:").split(',').any { part ->
                    part.startsWith("path=") && exists(URLDecoder.decode(part.removePrefix("path="), "UTF-8"))
                }
        }
    }
    // What systemd sets up, for a program started without the variable.
    val socket = env("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() }?.let { "$it/bus" } ?: return null
    return if (exists(socket)) "unix:path=$socket" else null
}
