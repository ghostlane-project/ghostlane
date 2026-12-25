package org.olcbox.app.desktop

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class LinuxTrayMenuTest {

    private val open = TrayMenuRow(1, "Open")
    private val start = TrayMenuRow(2, "Start")
    private val line = TrayMenuRow(3, separator = true)

    @BeforeTest
    fun startTheGraphics() = registerSkikoComposeImplementation()

    @Test
    fun `pixels leave alpha first, whatever the machine's byte order`() {
        assertContentEquals(
            byteArrayOf(0x80.toByte(), 0x11, 0x22, 0x33, -1, 0, 0, -2),
            argbNetworkOrder(intArrayOf(0x80112233.toInt(), 0xFF0000FE.toInt()))
        )
    }

    @Test
    fun `the revision grows when rows come, go or move, and only then`() {
        val model = TrayMenuModel()
        val first = model.replace(listOf(open, start)) as TrayMenuChange.Layout
        assertEquals(TrayMenuChange.None, model.replace(listOf(open, start)))

        val stop = start.copy(text = "Stop", enabled = false)
        assertEquals(TrayMenuChange.Rows(listOf(stop)), model.replace(listOf(open, stop)))
        assertEquals(first.revision, model.snapshot().first)

        val added = model.replace(listOf(open, stop, line)) as TrayMenuChange.Layout
        assertTrue(added.revision > first.revision)
        val moved = model.replace(listOf(stop, open, line)) as TrayMenuChange.Layout
        assertTrue(moved.revision > added.revision)
    }

    @Test
    fun `a row id is above zero and used once`() {
        assertFailsWith<IllegalArgumentException> { TrayMenuModel().replace(listOf(TrayMenuRow(0, "Root"))) }
        assertFailsWith<IllegalArgumentException> { TrayMenuModel().replace(listOf(open, open)) }
    }

    @Test
    fun `the layout is the root with a row for each of ours`() {
        val model = TrayMenuModel()
        model.replace(listOf(open, start.copy(text = "a_b", enabled = false), line))
        val menu = TrayMenuObject(model, { false }, {})

        val reply = menu.GetLayout(0, -1, emptyList())
        assertEquals(model.snapshot().first.toLong(), reply.first.toLong())
        assertEquals(0, reply.second.id)
        assertEquals("submenu", reply.second.properties.getValue("children-display").value)
        val rows = reply.second.children.map { it.value as MenuLayout }
        assertEquals(listOf(1, 2, 3), rows.map { it.id })
        assertEquals("a__b", rows[1].properties.getValue("label").value)
        assertEquals(false, rows[1].properties.getValue("enabled").value)
        assertEquals("separator", rows[2].properties.getValue("type").value)

        assertTrue(menu.GetLayout(0, 0, emptyList()).second.children.isEmpty())
        assertEquals(2, menu.GetLayout(2, -1, emptyList()).second.id)
        assertEquals(
            setOf("label"),
            menu.GetGroupProperties(listOf(1), listOf("label")).single().properties.keys
        )
        assertEquals(listOf(0, 1, 2, 3), menu.GetGroupProperties(emptyList(), emptyList()).map { it.id })
    }

    @Test
    fun `only a click on a row that can be clicked reaches the app`() {
        val model = TrayMenuModel()
        model.replace(listOf(open, start.copy(enabled = false), line))
        val clicks = mutableListOf<Int>()
        val menu = TrayMenuObject(model, { false }, { clicks += it })
        val data = org.freedesktop.dbus.types.Variant(0)
        val time = org.freedesktop.dbus.types.UInt32(0)

        for (id in listOf(1, 2, 3, 9)) menu.Event(id, "clicked", data, time)
        menu.Event(1, "hovered", data, time)

        assertEquals(listOf(1), clicks)
        assertEquals(listOf(9), menu.EventGroup(listOf(MenuEvent(9, "clicked", data, time))))
        assertEquals(listOf(9), menu.AboutToShowGroup(listOf(0, 1, 9)).second)
        assertFalse(menu.AboutToShow(0))
    }

    @Test
    fun `the text direction follows the language`() {
        var rightToLeft = false
        val menu = TrayMenuObject(TrayMenuModel(), { rightToLeft }, {})
        assertEquals("ltr", menu.GetAll(MENU_INTERFACE).getValue("TextDirection").value)
        rightToLeft = true
        assertEquals("rtl", menu.GetAll(MENU_INTERFACE).getValue("TextDirection").value)
    }

    @Test
    fun `an icon is drawn at every size a panel asks for`() {
        val icons = trayIcons(ColorPainter(Color.Red))
        assertEquals(listOf(16, 22, 24, 32, 48), icons.map { it.width })
        assertTrue(icons.all { icon -> icon.argb.size == icon.width * icon.height })
        assertTrue(icons.all { icon -> icon.argb.all { it == 0xFFFF0000.toInt() } })
    }

    @Test
    fun `averaging down counts a colour by how much of it shows`() {
        // Half red, half clear: red at half strength, not a darker red.
        val clearGreen = 0x0000FF00
        val red = 0xFFFF0000.toInt()
        assertEquals(0x7FFF0000, averageDown(intArrayOf(red, clearGreen, red, clearGreen), 1, 2).single())
    }

    @Test
    fun `the session bus is a socket with a path`() {
        val there = { path: String -> path == "/run/user/1/bus" || path == "/tmp/a b" }
        fun address(vararg env: Pair<String, String>) = sessionBusAddress(mapOf(*env)::get, there)

        assertEquals(
            "unix:path=/run/user/1/bus,guid=ab",
            address("DBUS_SESSION_BUS_ADDRESS" to "unix:abstract=/tmp/x;unix:path=/run/user/1/bus,guid=ab")
        )
        assertEquals("unix:path=/tmp/a%20b", address("DBUS_SESSION_BUS_ADDRESS" to "unix:path=/tmp/a%20b"))
        assertNull(address("DBUS_SESSION_BUS_ADDRESS" to "unix:abstract=/tmp/dbus-1"))
        assertNull(address("DBUS_SESSION_BUS_ADDRESS" to "unix:path=/gone"))
        assertEquals("unix:path=/run/user/1/bus", address("XDG_RUNTIME_DIR" to "/run/user/1"))
        assertNull(address())
    }
}
