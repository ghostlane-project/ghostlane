package org.olcbox.app.desktop

import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.junit.Assume
import java.io.File
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The tray on a bus of the test's own, with a watcher standing in for the
 * panel. `gdbus`, which shares no code with us, reads what goes over the wire.
 */
class LinuxTrayBusTest {

    private lateinit var folder: File
    private var daemon: Process? = null
    private lateinit var address: String
    private val connections = mutableListOf<DBusConnection>()
    private val trays = mutableListOf<LinuxTray>()

    private val activations = LinkedBlockingQueue<String>()
    private val clicks = LinkedBlockingQueue<Int>()
    private val shown = LinkedBlockingQueue<Boolean>()

    private val open = TrayMenuRow(1, "Open")
    private val state = TrayState(
        title = "Ghostlane",
        tooltip = "Not connected",
        icons = listOf(TrayIcon(1, 1, intArrayOf(0x80112233.toInt()))),
        menu = listOf(open, TrayMenuRow(2, separator = true), TrayMenuRow(3, "Quit"))
    )

    @BeforeTest
    fun startBus() {
        folder = Files.createTempDirectory("tray").toFile()
        // Looked for on the search path, and not fatal when it is not there.
        daemon = runCatching {
            ProcessBuilder(
                "dbus-daemon", "--session", "--nofork", "--print-address=1",
                "--address=unix:path=${File(folder, "bus").absolutePath}"
            ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        }.getOrNull()
        Assume.assumeTrue("skipped: no dbus-daemon on this machine", daemon != null)
        address = daemon!!.inputStream.bufferedReader().readLine()
    }

    @AfterTest
    fun stopBus() {
        trays.forEach { it.close() }
        connections.forEach { runCatching { it.disconnect() } }
        daemon?.destroy()
        daemon?.waitFor(5, TimeUnit.SECONDS)
        folder.deleteRecursively()
    }

    private fun connect(): DBusConnection =
        DBusConnectionBuilder.forAddress(address).withShared(false).build().also { connections += it }

    private class Watcher(@Volatile var panel: Boolean) :
        ReadOnlyProperties(WATCHER_NAME), StatusNotifierWatcher {
        val items = LinkedBlockingQueue<String>()
        override fun getObjectPath() = WATCHER_PATH
        override fun RegisterStatusNotifierItem(service: String) {
            items.put(service)
        }
        override fun properties(): Map<String, Variant<*>> =
            mapOf("IsStatusNotifierHostRegistered" to Variant(panel))
    }

    private fun startWatcher(panel: Boolean = true): Pair<DBusConnection, Watcher> {
        val bus = connect()
        val watcher = Watcher(panel)
        bus.exportObject(WATCHER_PATH, watcher)
        bus.requestBusName(WATCHER_NAME)
        return bus to watcher
    }

    private fun tray() = LinuxTray(
        onActivate = { activations.put("activated") },
        onMenu = { clicks.put(it) },
        onShownChanged = { shown.put(it) },
        busAddress = address,
        deliver = { it.run() }
    ).also { trays += it }

    private fun <T> LinkedBlockingQueue<T>.next(): T =
        poll(5, TimeUnit.SECONDS) ?: error("nothing came in 5 s")

    private fun gdbus(vararg arguments: String): String {
        val process = ProcessBuilder(listOf("gdbus") + arguments.first() + listOf("--address", address) + arguments.drop(1))
            .redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(10, TimeUnit.SECONDS), out)
        assertEquals(0, process.exitValue(), out)
        return out
    }

    private fun call(service: String, path: String, method: String, vararg arguments: String) =
        gdbus("call", "--dest", service, "--object-path", path, "--method", method, *arguments)

    @Test
    fun `with no watcher and with no panel behind it there is no tray`() {
        assertFalse(LinuxTray.isAvailable(address))
        assertFalse(tray().show(state))
        startWatcher(panel = false)
        assertFalse(LinuxTray.isAvailable(address))
    }

    @Test
    fun `without a bus show says no and nothing is thrown`() {
        val tray = LinuxTray({}, {}, {}, "unix:path=${File(folder, "nobody").absolutePath}", { it.run() })
        trays += tray
        assertFalse(tray.show(state))
        tray.update(state.copy(tooltip = "Connected"))
        assertFalse(LinuxTray.isAvailable(null as String?))
    }

    @Test
    fun `a panel reads the item and the menu, and its clicks come back`() {
        val (_, watcher) = startWatcher()
        assertTrue(LinuxTray.isAvailable(address))
        assertTrue(tray().show(state))
        val service = watcher.items.next()
        assertEquals("org.kde.StatusNotifierItem-${ProcessHandle.current().pid()}-1", service)

        val properties = call(service, ITEM_PATH, "org.freedesktop.DBus.Properties.GetAll", ITEM_INTERFACE)
        assertTrue("'Id': <'ghostlane'>" in properties, properties)
        assertTrue("'ItemIsMenu': <false>" in properties, properties)
        assertTrue("'IconName': <''>" in properties, properties)
        assertTrue("'IconPixmap': <[(1, 1, [byte 0x80, 0x11, 0x22, 0x33])]>" in properties, properties)
        assertTrue("'Menu': <objectpath '$MENU_PATH'>" in properties, properties)
        assertTrue("'ToolTip': <('', @a(iiay) [], 'Ghostlane', 'Not connected')>" in properties, properties)
        val introspection = gdbus("introspect", "--dest", service, "--object-path", ITEM_PATH)
        assertTrue("Activate(in  i" in introspection, introspection)
        assertTrue("a(iiay) IconPixmap" in introspection, introspection)

        val layout = call(service, MENU_PATH, "$MENU_INTERFACE.GetLayout", "0", "int32 -1", "@as []")
        assertTrue(layout.startsWith("(uint32 "), layout)
        assertTrue("<(1, {'label': <'Open'>, 'enabled': <true>}, @av [])>" in layout, layout)
        assertTrue("'type': <'separator'>" in layout, layout)
        val menuProperties = call(service, MENU_PATH, "org.freedesktop.DBus.Properties.GetAll", MENU_INTERFACE)
        assertTrue("'Version': <uint32 3>" in menuProperties, menuProperties)
        assertTrue("'TextDirection': <'ltr'>" in menuProperties, menuProperties)

        call(service, ITEM_PATH, "$ITEM_INTERFACE.Activate", "0", "0")
        activations.next()
        call(service, ITEM_PATH, "$ITEM_INTERFACE.SecondaryActivate", "0", "0")
        call(service, MENU_PATH, "$MENU_INTERFACE.Event", "3", "clicked", "<0>", "0")
        assertEquals(3, clicks.next())
        call(service, MENU_PATH, "$MENU_INTERFACE.EventGroup", "[(1, 'clicked', <0>, uint32 0)]")
        assertEquals(1, clicks.next())
        call(service, MENU_PATH, "$MENU_INTERFACE.AboutToShowGroup", "[0]")
        // The middle click did nothing.
        assertTrue(activations.isEmpty())
    }

    @Test
    fun `a change is announced, with a new revision only for a new layout`() {
        val (panel, watcher) = startWatcher()
        val tray = tray()
        assertTrue(tray.show(state))
        watcher.items.next()

        val signals = LinkedBlockingQueue<Any>()
        panel.addSigHandler(StatusNotifierItem.NewIcon::class.java, DBusSigHandler { signals.put("icon") })
        panel.addSigHandler(StatusNotifierItem.NewToolTip::class.java, DBusSigHandler { signals.put("tooltip") })
        panel.addSigHandler(
            DbusMenu.ItemsPropertiesUpdated::class.java,
            DBusSigHandler { signals.put(it.updated.map { row -> row.id to row.properties["label"]?.value }) }
        )
        panel.addSigHandler(
            DbusMenu.LayoutUpdated::class.java,
            DBusSigHandler { signals.put(it.revision) }
        )
        fun heard(count: Int) = List(count) { signals.next() }.toSet()

        tray.update(
            state.copy(
                tooltip = "Connected",
                icons = listOf(TrayIcon(1, 1, intArrayOf(-1))),
                menu = listOf(open.copy(text = "Show")) + state.menu.drop(1)
            )
        )
        assertEquals(setOf("icon", "tooltip", listOf(1 to "Show")), heard(3))

        tray.update(state.copy(menu = listOf(open)))
        val first = heard(3).filterIsInstance<UInt32>().single()
        tray.update(state)
        val second = signals.next() as UInt32
        assertTrue(second.toLong() > first.toLong())
    }

    @Test
    fun `a panel that comes late or starts again gets the item`() {
        val tray = tray()
        assertFalse(tray.show(state))

        val (bus, first) = startWatcher()
        first.items.next()
        assertEquals(true, shown.next())

        bus.disconnect()
        assertEquals(false, shown.next())

        val (_, second) = startWatcher()
        second.items.next()
        assertEquals(true, shown.next())
    }

    @Test
    fun `a bus that goes away takes the icon and nothing else`() {
        startWatcher()
        val tray = tray()
        assertTrue(tray.show(state))

        daemon!!.destroy()

        assertEquals(false, shown.next())
        tray.update(state.copy(tooltip = "Connected"))
        tray.close()
        tray.close()
    }

    /**
     * The packaged app has only the modules `desktopApp/build.gradle.kts` names,
     * and must write nothing to the console. A JVM of its own, held to the
     * modules the tray needs, shows both; it also ends by itself, so no thread of
     * the bus holds the app open.
     */
    @Test
    fun `the packaged app's modules are enough and nothing is printed`() {
        startWatcher()
        val java = File(System.getProperty("java.home"), "bin/java").absolutePath
        val process = ProcessBuilder(
            java, "--limit-modules", "java.base,java.desktop,java.xml,jdk.net,jdk.security.auth",
            "-Djava.awt.headless=true", "-cp", System.getProperty("java.class.path"),
            LinuxTrayProcess::class.java.name, address
        ).redirectErrorStream(true).start()
        val ended = process.waitFor(30, TimeUnit.SECONDS)
        if (!ended) process.destroyForcibly()
        assertTrue(ended, "the program did not end")
        assertEquals("shown=true", process.inputStream.bufferedReader().readText().trim())
    }
}

/** The program of the last test: shows a tray, closes it and returns. */
object LinuxTrayProcess {
    @JvmStatic
    fun main(arguments: Array<String>) {
        val tray = LinuxTray({}, {}, {}, arguments.single(), { it.run() })
        println("shown=" + tray.show(TrayState("Ghostlane", "", emptyList(), emptyList())))
        tray.close()
    }
}
