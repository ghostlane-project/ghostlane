@file:Suppress("FunctionName")

package org.olcbox.app.desktop

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.TypeRef
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusProperty
import org.freedesktop.dbus.annotations.DBusProperty.Access
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.errors.InvalidMethodArgument
import org.freedesktop.dbus.errors.UnknownProperty
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

/**
 * The two D-Bus objects a panel reads: `org.kde.StatusNotifierItem`, the icon,
 * and `com.canonical.dbusmenu`, its menu. The names of methods, signals and
 * properties are the protocol's.
 */

internal const val ITEM_PATH = "/StatusNotifierItem"
internal const val MENU_PATH = "/MenuBar"
internal const val ITEM_INTERFACE = "org.kde.StatusNotifierItem"
internal const val MENU_INTERFACE = "com.canonical.dbusmenu"
internal const val WATCHER_NAME = "org.kde.StatusNotifierWatcher"
internal const val WATCHER_PATH = "/StatusNotifierWatcher"

class Pixmap(
    @field:Position(0) @JvmField val width: Int,
    @field:Position(1) @JvmField val height: Int,
    @field:Position(2) @JvmField val data: ByteArray
) : Struct()

class ToolTip(
    @field:Position(0) @JvmField val iconName: String,
    @field:Position(1) @JvmField val iconPixmaps: List<@JvmSuppressWildcards Pixmap>,
    @field:Position(2) @JvmField val title: String,
    @field:Position(3) @JvmField val description: String
) : Struct()

class MenuLayout(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val properties: Map<String, @JvmSuppressWildcards Variant<*>>,
    @field:Position(2) @JvmField val children: List<@JvmSuppressWildcards Variant<*>>
) : Struct()

class MenuRowProperties(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val properties: Map<String, @JvmSuppressWildcards Variant<*>>
) : Struct()

class MenuRemovedProperties(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val names: List<String>
) : Struct()

class MenuEvent(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val eventId: String,
    @field:Position(2) @JvmField val data: Variant<*>,
    @field:Position(3) @JvmField val timestamp: UInt32
) : Struct()

/** Two values returned by one method. */
class Reply<A, B>(
    @field:Position(0) @JvmField val first: A,
    @field:Position(1) @JvmField val second: B
) : Tuple()

internal interface PixmapList : TypeRef<List<Pixmap>>
internal interface StringList : TypeRef<List<String>>

@DBusInterfaceName(ITEM_INTERFACE)
@DBusProperty(name = "Category", type = String::class, access = Access.READ)
@DBusProperty(name = "Id", type = String::class, access = Access.READ)
@DBusProperty(name = "Title", type = String::class, access = Access.READ)
@DBusProperty(name = "Status", type = String::class, access = Access.READ)
@DBusProperty(name = "WindowId", type = Int::class, access = Access.READ)
@DBusProperty(name = "IconThemePath", type = String::class, access = Access.READ)
@DBusProperty(name = "Menu", type = DBusPath::class, access = Access.READ)
@DBusProperty(name = "ItemIsMenu", type = Boolean::class, access = Access.READ)
@DBusProperty(name = "IconName", type = String::class, access = Access.READ)
@DBusProperty(name = "IconPixmap", type = PixmapList::class, access = Access.READ)
@DBusProperty(name = "OverlayIconName", type = String::class, access = Access.READ)
@DBusProperty(name = "OverlayIconPixmap", type = PixmapList::class, access = Access.READ)
@DBusProperty(name = "AttentionIconName", type = String::class, access = Access.READ)
@DBusProperty(name = "AttentionIconPixmap", type = PixmapList::class, access = Access.READ)
@DBusProperty(name = "AttentionMovieName", type = String::class, access = Access.READ)
@DBusProperty(name = "ToolTip", type = ToolTip::class, access = Access.READ)
internal interface StatusNotifierItem : DBusInterface {
    fun ContextMenu(x: Int, y: Int)
    fun Activate(x: Int, y: Int)
    fun SecondaryActivate(x: Int, y: Int)
    fun Scroll(delta: Int, orientation: String)

    class NewTitle(path: String) : DBusSignal(path)
    class NewIcon(path: String) : DBusSignal(path)
    class NewToolTip(path: String) : DBusSignal(path)
    class NewStatus(path: String, @JvmField val status: String) : DBusSignal(path, status)
}

@DBusInterfaceName(MENU_INTERFACE)
@DBusProperty(name = "Version", type = UInt32::class, access = Access.READ)
@DBusProperty(name = "TextDirection", type = String::class, access = Access.READ)
@DBusProperty(name = "Status", type = String::class, access = Access.READ)
@DBusProperty(name = "IconThemePath", type = StringList::class, access = Access.READ)
internal interface DbusMenu : DBusInterface {
    fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): Reply<UInt32, MenuLayout>
    fun GetGroupProperties(ids: List<Int>, propertyNames: List<String>): List<MenuRowProperties>
    fun GetProperty(id: Int, name: String): Variant<*>
    fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32)
    fun EventGroup(events: List<MenuEvent>): List<Int>
    fun AboutToShow(id: Int): Boolean
    fun AboutToShowGroup(ids: List<Int>): Reply<List<Int>, List<Int>>

    class LayoutUpdated(path: String, @JvmField val revision: UInt32, @JvmField val parent: Int) :
        DBusSignal(path, revision, parent)

    class ItemsPropertiesUpdated(
        path: String,
        @JvmField val updated: List<MenuRowProperties>,
        @JvmField val removed: List<MenuRemovedProperties>
    ) : DBusSignal(path, updated, removed)
}

@DBusInterfaceName(WATCHER_NAME)
internal interface StatusNotifierWatcher : DBusInterface {
    fun RegisterStatusNotifierItem(service: String)

    class StatusNotifierHostRegistered(path: String) : DBusSignal(path)
    class StatusNotifierHostUnregistered(path: String) : DBusSignal(path)
}

/** `org.freedesktop.DBus.Properties` over a fixed set of read-only properties. */
internal abstract class ReadOnlyProperties(private val interfaceName: String) : Properties {
    protected abstract fun properties(): Map<String, Variant<*>>

    override fun <A : Any?> Get(_interfaceName: String, _propertyName: String): A {
        val value = GetAll(_interfaceName)[_propertyName]
            ?: throw UnknownProperty("no property $_propertyName")
        @Suppress("UNCHECKED_CAST")
        return value as A
    }

    override fun <A : Any?> Set(_interfaceName: String, _propertyName: String, _value: A) {
        throw UnknownProperty("$_propertyName cannot be set")
    }

    override fun GetAll(_interfaceName: String): Map<String, Variant<*>> =
        if (_interfaceName.isEmpty() || _interfaceName == interfaceName) properties() else emptyMap()
}

/** The icon. [state] is read at every question, so an answer is never stale. */
internal class TrayItemObject(
    private val state: () -> TrayState,
    private val activate: () -> Unit
) : ReadOnlyProperties(ITEM_INTERFACE), StatusNotifierItem {

    override fun getObjectPath(): String = ITEM_PATH

    override fun Activate(x: Int, y: Int) = activate()

    // The panel draws the menu itself from the menu object, and a middle click
    // or a wheel over the icon mean nothing here.
    override fun ContextMenu(x: Int, y: Int) = Unit
    override fun SecondaryActivate(x: Int, y: Int) = Unit
    override fun Scroll(delta: Int, orientation: String) = Unit

    override fun properties(): Map<String, Variant<*>> {
        val now = state()
        val pixmaps = now.icons.map { Pixmap(it.width, it.height, argbNetworkOrder(it.argb)) }
        val none = Variant(emptyList<Pixmap>(), "a(iiay)")
        return mapOf(
            "Category" to Variant("Communications"),
            "Id" to Variant("ghostlane"),
            "Title" to Variant(now.title),
            "Status" to Variant("Active"),
            "WindowId" to Variant(0),
            "IconThemePath" to Variant(""),
            "Menu" to Variant(DBusPath(MENU_PATH)),
            "ItemIsMenu" to Variant(false),
            "IconName" to Variant(""),
            "IconPixmap" to Variant(pixmaps, "a(iiay)"),
            "OverlayIconName" to Variant(""),
            "OverlayIconPixmap" to none,
            "AttentionIconName" to Variant(""),
            "AttentionIconPixmap" to none,
            "AttentionMovieName" to Variant(""),
            "ToolTip" to Variant(ToolTip("", emptyList(), now.title, now.tooltip))
        )
    }
}

/** The menu. A click is passed on only for a row that can be clicked. */
internal class TrayMenuObject(
    private val model: TrayMenuModel,
    private val rightToLeft: () -> Boolean,
    private val clicked: (Int) -> Unit
) : ReadOnlyProperties(MENU_INTERFACE), DbusMenu {

    override fun getObjectPath(): String = MENU_PATH

    override fun properties(): Map<String, Variant<*>> = mapOf(
        "Version" to Variant(UInt32(3)),
        "TextDirection" to Variant(if (rightToLeft()) "rtl" else "ltr"),
        "Status" to Variant("normal"),
        "IconThemePath" to Variant(emptyList<String>(), "as")
    )

    override fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): Reply<UInt32, MenuLayout> {
        val (revision, rows) = model.snapshot()
        fun leaf(row: TrayMenuRow) = MenuLayout(row.id, trayMenuProperties(row, propertyNames), emptyList())
        val layout = if (parentId == 0) {
            val children = if (recursionDepth == 0) emptyList() else rows.map { Variant(leaf(it)) }
            MenuLayout(0, rootProperties(propertyNames), children)
        } else {
            leaf(rows.firstOrNull { it.id == parentId } ?: throw InvalidMethodArgument("no menu row $parentId"))
        }
        return Reply(UInt32(revision.toLong()), layout)
    }

    override fun GetGroupProperties(ids: List<Int>, propertyNames: List<String>): List<MenuRowProperties> {
        val rows = model.snapshot().second
        // No ids means every row and the menu itself.
        val wanted = ids.ifEmpty { listOf(0) + rows.map { it.id } }
        return wanted.mapNotNull { id ->
            val properties = if (id == 0) {
                rootProperties(propertyNames)
            } else {
                rows.firstOrNull { it.id == id }?.let { trayMenuProperties(it, propertyNames) }
            }
            properties?.let { MenuRowProperties(id, it) }
        }
    }

    override fun GetProperty(id: Int, name: String): Variant<*> {
        val properties = if (id == 0) rootProperties(emptyList()) else model.row(id)?.let { trayMenuProperties(it) }
        return properties?.get(name) ?: throw InvalidMethodArgument("no property $name of menu row $id")
    }

    override fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32) {
        if (eventId != "clicked") return
        val row = model.row(id) ?: return
        if (row.enabled && !row.separator) clicked(id)
    }

    override fun EventGroup(events: List<MenuEvent>): List<Int> {
        events.forEach { Event(it.id, it.eventId, it.data, it.timestamp) }
        return events.map { it.id }.filter { it != 0 && model.row(it) == null }
    }

    override fun AboutToShow(id: Int): Boolean = false

    override fun AboutToShowGroup(ids: List<Int>): Reply<List<Int>, List<Int>> =
        Reply(emptyList(), ids.filter { it != 0 && model.row(it) == null })

    private fun rootProperties(names: List<String>): Map<String, Variant<*>> =
        if (names.isEmpty() || "children-display" in names) {
            mapOf("children-display" to Variant("submenu"))
        } else {
            emptyMap()
        }
}
