package org.olcbox.app.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.NativeLongByReference
import com.sun.jna.ptr.PointerByReference
import java.awt.Toolkit
import java.awt.Window
import java.lang.reflect.Method
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * What an X server is sent, laid out as Xlib reads it on a 64-bit machine (both
 * the ones the Linux app is built for). Every event is given the size of Xlib's
 * `XEvent`, which is what it copies.
 */
internal object X11Events {

    /** `XEvent` is a union padded to 24 longs. */
    const val EVENT_BYTES = 24 * 8

    /** `_NET_WM_MOVERESIZE_MOVE`; the directions of a resize are [FrameEdge.direction]. */
    const val MOVE = 8L

    private const val BUTTON_RELEASE = 5
    private const val CLIENT_MESSAGE = 33

    /** `Button1Mask`: in an event's state, that button 1 was down before it. */
    const val BUTTON_1_MASK = 1 shl 8

    /**
     * The data of `_NET_WM_MOVERESIZE` (Extended Window Manager Hints): where
     * the pointer is on the screen, the direction, the button that is held, and
     * 1 for "a normal application asks".
     */
    fun moveResize(rootX: Int, rootY: Int, direction: Long): LongArray =
        longArrayOf(rootX.toLong(), rootY.toLong(), direction, 1, 1)

    fun clientMessage(window: Long, type: Long, data: LongArray): ByteBuffer = event(CLIENT_MESSAGE).apply {
        putLong(32, window)
        putLong(40, type)
        putInt(48, 32) // The data is five numbers of 32 bits, each in a long.
        data.forEachIndexed { index, value -> putLong(56 + 8 * index, value) }
    }

    /** Button 1 let go at [x], [y] of [window]. */
    fun buttonRelease(window: Long, root: Long, x: Int, y: Int, rootX: Int, rootY: Int): ByteBuffer =
        event(BUTTON_RELEASE).apply {
            putLong(32, window)
            putLong(40, root)
            putInt(64, x)
            putInt(68, y)
            putInt(72, rootX)
            putInt(76, rootY)
            putInt(80, BUTTON_1_MASK)
            putInt(84, 1) // the button
            putInt(88, 1) // on the same screen
        }

    private fun event(type: Int): ByteBuffer =
        ByteBuffer.allocateDirect(EVENT_BYTES).order(ByteOrder.nativeOrder()).apply { putInt(0, type) }
}

/**
 * The window manager, asked through X11 for what AWT has no call for: to take a
 * drag of the window over from us, so that its snapping, its tiling and the
 * scale of each of its monitors apply to our window as to any other.
 *
 * It is a courtesy on both sides. With no X11 library, another toolkit, a flag
 * missing from the command line or a window manager that does not list the
 * request, every question is answered with "no" and the caller moves the window
 * itself.
 */
internal object X11WindowManager {

    /**
     * Hands the drag that is under way with button 1 to the window manager:
     * a move ([X11Events.MOVE]) or a resize ([FrameEdge.direction]). False when it
     * does not take such requests.
     */
    fun takeDrag(window: Window, direction: Long): Boolean = ask { x ->
        val root = x.lib.XDefaultRootWindow(x.display)
        if (x.atom("_NET_WM_MOVERESIZE") !in x.numbers(root, "_NET_SUPPORTED")) return@ask false
        val shown = x.managed(Native.getWindowID(window))
        val pointer = x.pointer(shown) ?: return@ask false
        // Let go in the meantime. The window manager would start a drag that
        // no release ends, with the window stuck to the pointer.
        if (pointer.buttons and X11Events.BUTTON_1_MASK == 0) return@ask true

        // The press made the X server give the pointer to us until it is let go,
        // and the window manager can only take it from nobody. It then gets the
        // release too, and AWT, which sends every press and move to the component
        // the drag began on until it has seen that release, would swallow the
        // first click after it. So AWT is told of a release first.
        val release = X11Events.buttonRelease(shown.toLong(), root.toLong(), pointer.x, pointer.y, pointer.rootX, pointer.rootY)
        x.lib.XSendEvent(x.display, shown, 0, NativeLong(0), release)
        x.lib.XUngrabPointer(x.display, NativeLong(0))

        val request = X11Events.clientMessage(
            shown.toLong(),
            x.atom("_NET_WM_MOVERESIZE"),
            X11Events.moveResize(pointer.rootX, pointer.rootY, direction)
        )
        x.lib.XSendEvent(x.display, root, 0, NativeLong(TO_WINDOW_MANAGER), request)
        x.lib.XFlush(x.display)
        true
    } ?: false

    /** Whether the window manager minimises windows; null when it cannot be asked. */
    fun minimizes(): Boolean? = ask { x ->
        x.atom("_NET_WM_ACTION_MINIMIZE") in x.numbers(x.lib.XDefaultRootWindow(x.display), "_NET_SUPPORTED")
    }

    /** Whether the window manager has [window] in full screen, by its own key or menu. */
    fun isFullScreen(window: Window): Boolean = ask { x ->
        x.atom("_NET_WM_STATE_FULLSCREEN") in x.numbers(x.managed(Native.getWindowID(window)), "_NET_WM_STATE")
    } ?: false

    /** SubstructureNotify and SubstructureRedirect: the events of the root window only the window manager reads. */
    private const val TO_WINDOW_MANAGER = (1L shl 19) or (1L shl 20)

    @Suppress("FunctionName")
    private interface LibX11 : Library {
        fun XDefaultRootWindow(display: Pointer): NativeLong
        fun XInternAtom(display: Pointer, name: String, onlyIfExists: Int): NativeLong
        fun XGetWindowProperty(
            display: Pointer, window: NativeLong, property: NativeLong,
            offset: NativeLong, length: NativeLong, delete: Int, type: NativeLong,
            actualType: NativeLongByReference, actualFormat: IntByReference,
            items: NativeLongByReference, bytesAfter: NativeLongByReference, data: PointerByReference
        ): Int
        fun XQueryTree(
            display: Pointer, window: NativeLong, root: NativeLongByReference, parent: NativeLongByReference,
            children: PointerByReference, count: IntByReference
        ): Int
        fun XQueryPointer(
            display: Pointer, window: NativeLong, root: NativeLongByReference, child: NativeLongByReference,
            rootX: IntByReference, rootY: IntByReference, x: IntByReference, y: IntByReference, mask: IntByReference
        ): Int
        fun XUngrabPointer(display: Pointer, time: NativeLong): Int
        fun XSendEvent(display: Pointer, window: NativeLong, propagate: Int, mask: NativeLong, event: ByteBuffer): Int
        fun XFlush(display: Pointer): Int
        fun XFree(data: Pointer): Int
    }

    private class PointerPlace(val x: Int, val y: Int, val rootX: Int, val rootY: Int, val buttons: Int)

    /**
     * AWT's own connection, and not one of ours: only the client that holds the
     * pointer can let go of it. It is used under AWT's lock, as all of AWT does.
     */
    private class Connection(val lib: LibX11, val display: Pointer, val lock: Method, val unlock: Method) {

        fun atom(name: String): Long = lib.XInternAtom(display, name, 0).toLong()

        /** What a property that holds numbers holds; nothing when the window has none of that name. */
        fun numbers(window: NativeLong, property: String): LongArray = read(window, property) ?: LongArray(0)

        private fun read(window: NativeLong, property: String): LongArray? {
            val format = IntByReference()
            val items = NativeLongByReference()
            val data = PointerByReference()
            val status = lib.XGetWindowProperty(
                display, window, NativeLong(atom(property)),
                NativeLong(0), NativeLong(MOST_ITEMS), 0, NativeLong(0),
                NativeLongByReference(), format, items, NativeLongByReference(), data
            )
            val values = data.value ?: return null
            try {
                return if (status == 0 && format.value == 32) values.getLongArray(0, items.value.toInt()) else null
            } finally {
                lib.XFree(values)
            }
        }

        /**
         * The window the window manager knows [id] by. AWT may name one that lies
         * inside it; the manager marks its own with WM_STATE.
         */
        fun managed(id: Long): NativeLong {
            var window = NativeLong(id)
            repeat(4) {
                if (read(window, "WM_STATE") != null) return window
                window = parent(window) ?: return NativeLong(id)
            }
            return NativeLong(id)
        }

        private fun parent(window: NativeLong): NativeLong? {
            val root = NativeLongByReference()
            val parent = NativeLongByReference()
            val children = PointerByReference()
            if (lib.XQueryTree(display, window, root, parent, children, IntByReference()) == 0) return null
            children.value?.let { lib.XFree(it) }
            return parent.value.takeIf { it.toLong() != 0L && it.toLong() != root.value.toLong() }
        }

        /** Where the pointer is, in the server's own pixels, so that no scale has to be undone; null when it is on another screen. */
        fun pointer(window: NativeLong): PointerPlace? {
            val rootX = IntByReference()
            val rootY = IntByReference()
            val x = IntByReference()
            val y = IntByReference()
            val mask = IntByReference()
            val here = lib.XQueryPointer(
                display, window, NativeLongByReference(), NativeLongByReference(), rootX, rootY, x, y, mask
            )
            return if (here == 0) null else PointerPlace(x.value, y.value, rootX.value, rootY.value, mask.value)
        }

        private companion object {
            const val MOST_ITEMS = 4096L
        }
    }

    private val connection: Connection? by lazy { runCatching { connect() }.getOrNull() }

    private fun connect(): Connection? {
        // The layout of the events above is that of a 64-bit machine.
        if (Native.POINTER_SIZE != 8) return null
        val toolkit = Toolkit.getDefaultToolkit().javaClass
        if (toolkit.name != "sun.awt.X11.XToolkit") return null
        // Public members of packages the JDK keeps to itself: desktopApp's
        // build opens them with --add-exports, and without it this throws.
        val display = toolkit.getMethod("getDisplay").invoke(null) as Long
        if (display == 0L) return null
        val base = Class.forName("sun.awt.SunToolkit")
        return Connection(
            // By its version: the plain name is only there with the development files.
            lib = Native.load("libX11.so.6", LibX11::class.java),
            display = Pointer(display),
            lock = base.getMethod("awtLock"),
            unlock = base.getMethod("awtUnlock")
        )
    }

    private fun <T> ask(question: (Connection) -> T): T? = runCatching {
        val connection = connection ?: return null
        connection.lock.invoke(null)
        try {
            question(connection)
        } finally {
            connection.unlock.invoke(null)
        }
    }.getOrNull()
}
