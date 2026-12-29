package org.olcbox.app.desktop

import java.awt.Cursor
import java.awt.Dimension
import java.awt.Frame
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.MouseEvent
import kotlin.math.abs

/**
 * What the frame the app draws around its window decides: whether there is one,
 * where its edges are, which buttons it has. No window and no display in this
 * file, what the frame does to the window included ([FrameControls]), so all of
 * it is tested on a machine that has neither; [LinuxWindowFrame] is what joins
 * it to the window.
 */
internal object OwnWindowFrame {

    /** The environment variable that gives the system's frame back: `OLCBOX_LINUX_FRAME=system` (docs/site/en/dev/building.md). */
    const val SWITCH = "OLCBOX_LINUX_FRAME"

    /** The hairline around the window, without which a dark window melts into a dark desktop. */
    const val BORDER = 1

    /** How far in from the side of the window a press resizes it, the hairline included. */
    const val EDGE = 5

    /** How far a corner reaches along both of its sides. */
    const val CORNER = 16

    fun isUsed(os: DesktopOs, setting: String?): Boolean =
        os == DesktopOs.Linux && !setting.orEmpty().trim().equals("system", ignoreCase = true)

    /** The edge or corner at [x], [y] of a window [width] by [height], or null where the content is. */
    fun edgeAt(x: Int, y: Int, width: Int, height: Int): FrameEdge? {
        if (x !in 0 until width || y !in 0 until height) return null
        val onLeft = x < EDGE
        val onRight = x >= width - EDGE
        val onTop = y < EDGE
        val onBottom = y >= height - EDGE
        if (!onLeft && !onRight && !onTop && !onBottom) return null
        val nearLeft = x < CORNER
        val nearRight = x >= width - CORNER
        val nearTop = y < CORNER
        val nearBottom = y >= height - CORNER
        return when {
            nearTop && nearLeft -> FrameEdge.TopLeft
            nearTop && nearRight -> FrameEdge.TopRight
            nearBottom && nearLeft -> FrameEdge.BottomLeft
            nearBottom && nearRight -> FrameEdge.BottomRight
            onTop -> FrameEdge.Top
            onBottom -> FrameEdge.Bottom
            onLeft -> FrameEdge.Left
            else -> FrameEdge.Right
        }
    }

    /** The buttons from left to right. One the window manager would ignore is left out. */
    fun buttons(canMinimize: Boolean, canMaximize: Boolean, maximized: Boolean): List<TitleBarButton> = buildList {
        if (canMinimize) add(TitleBarButton.Minimize)
        if (canMaximize) add(if (maximized) TitleBarButton.Restore else TitleBarButton.Maximize)
        add(TitleBarButton.Close)
    }

    /** Both ways, and not only one: a window snapped to half of the screen is maximised in height alone and still has its edges. */
    fun isMaximized(state: Int): Boolean = state and Frame.MAXIMIZED_BOTH == Frame.MAXIMIZED_BOTH

    fun maximizeToggled(state: Int): Int =
        if (isMaximized(state)) state and Frame.MAXIMIZED_BOTH.inv() else state or Frame.MAXIMIZED_BOTH

    /**
     * The window after [edge] was dragged [dx] and [dy] from where it stood at
     * [start]. The side opposite stays, at the smallest size as well.
     */
    fun resized(start: Rectangle, edge: FrameEdge, dx: Int, dy: Int, minimum: Dimension): Rectangle {
        val width = (start.width + dx * edge.horizontal).coerceAtLeast(minimum.width)
        val height = (start.height + dy * edge.vertical).coerceAtLeast(minimum.height)
        return Rectangle(
            if (edge.horizontal < 0) start.x + start.width - width else start.x,
            if (edge.vertical < 0) start.y + start.height - height else start.y,
            width,
            height
        )
    }
}

/**
 * The eight places a window is resized by. [horizontal] and [vertical] say which
 * way the side lies from the middle, [cursor] is what the pointer shows there and
 * [direction] is the number `_NET_WM_MOVERESIZE` has for it.
 */
internal enum class FrameEdge(val horizontal: Int, val vertical: Int, val cursor: Int, val direction: Long) {
    TopLeft(-1, -1, Cursor.NW_RESIZE_CURSOR, 0),
    Top(0, -1, Cursor.N_RESIZE_CURSOR, 1),
    TopRight(1, -1, Cursor.NE_RESIZE_CURSOR, 2),
    Right(1, 0, Cursor.E_RESIZE_CURSOR, 3),
    BottomRight(1, 1, Cursor.SE_RESIZE_CURSOR, 4),
    Bottom(0, 1, Cursor.S_RESIZE_CURSOR, 5),
    BottomLeft(-1, 1, Cursor.SW_RESIZE_CURSOR, 6),
    Left(-1, 0, Cursor.W_RESIZE_CURSOR, 7)
}

/** The buttons of the title bar, each by what a press on it does. */
internal enum class TitleBarButton { Minimize, Maximize, Restore, Close }

/** What the pointer on the bar asks of the window. */
internal enum class BarAction {
    None,

    /** The press has become a drag: the window moves from here on. */
    StartMove,

    /** The drag goes on. */
    Move,
    ToggleMaximized
}

/**
 * The presses on the title bar, told apart: a drag moves the window, a double
 * click maximises it. Coordinates are any that stay put while the bar is still.
 */
internal class TitleBarGesture {

    private var origin: Pair<Int, Int>? = null
    private var moving = false

    /** Whether the press before this one moved the window, so that a press soon after it is not its second click. */
    private var lastWasMove = false

    fun pressed(x: Int, y: Int, clicks: Int): BarAction {
        val second = clicks > 0 && clicks % 2 == 0 && !lastWasMove
        moving = false
        lastWasMove = false
        // The drag that begins with the second click would pull the window out
        // of the state the click has just put it in.
        origin = if (second) null else x to y
        return if (second) BarAction.ToggleMaximized else BarAction.None
    }

    fun dragged(x: Int, y: Int): BarAction {
        val (fromX, fromY) = origin ?: return BarAction.None
        if (moving) return BarAction.Move
        // A hand that clicks is not quite still.
        if (abs(x - fromX) <= SLOP && abs(y - fromY) <= SLOP) return BarAction.None
        moving = true
        lastWasMove = true
        return BarAction.StartMove
    }

    fun released() {
        origin = null
        moving = false
    }

    private companion object {
        const val SLOP = 4
    }
}

/** One event of the mouse at [x], [y] of the window; [source] is the component it was meant for. */
internal data class FramePointer(
    val id: Int,
    val source: Any,
    val x: Int,
    val y: Int,
    val button: Int = MouseEvent.NOBUTTON,
    /** Whether a button is down once the event has happened. */
    val held: Boolean = false
)

internal enum class EdgeAct { Start, Drag }

/**
 * What becomes of one event: whether it goes on [toContent], the [notice]
 * (`MOUSE_EXITED` or `MOUSE_ENTERED`) the content is given before it, and what
 * the edge does.
 */
internal data class EdgeStep(val toContent: Boolean, val notice: Int? = null, val act: EdgeAct? = null)

/**
 * Tells the mouse at the window's edges from the mouse in its content. The
 * content fills the window to its last pixel, so the edges lie over it, and what
 * happens on them must not reach it: a press that resizes the window would also
 * press the button that is drawn there.
 */
internal class EdgeWatch {

    /** The edge the pointer is on, or the one it is dragging. */
    var over: FrameEdge? = null
        private set

    private enum class Owner { Content, Frame }

    /** Who has the press that is still held. */
    private var press: Owner? = null

    /** The component that was told the pointer left it, while it is on an edge of the window over it. */
    private var away: Any? = null

    fun next(event: FramePointer, width: Int, height: Int, resizable: Boolean): EdgeStep {
        if (event.id == MouseEvent.MOUSE_WHEEL) return EdgeStep(toContent = true)
        when (press) {
            // Text selected past the edge of the window is still being selected.
            Owner.Content -> {
                if (event.held) return EdgeStep(toContent = true)
                press = null
                if (event.id == MouseEvent.MOUSE_RELEASED) return EdgeStep(toContent = true)
            }
            Owner.Frame -> {
                val pressedAgain = event.id == MouseEvent.MOUSE_PRESSED && event.button == MouseEvent.BUTTON1
                if (event.held && !pressedAgain) {
                    return EdgeStep(toContent = false, act = EdgeAct.Drag.takeIf { event.id == MouseEvent.MOUSE_DRAGGED })
                }
                press = null
                if (event.id == MouseEvent.MOUSE_RELEASED) return EdgeStep(toContent = false)
            }
            null -> Unit
        }
        val edge = if (resizable && event.id != MouseEvent.MOUSE_EXITED) {
            OwnWindowFrame.edgeAt(event.x, event.y, width, height)
        } else null
        val wasAway = away == event.source
        over = edge
        if (edge == null) {
            away = null
            if (event.id == MouseEvent.MOUSE_EXITED) return EdgeStep(toContent = !wasAway)
            if (event.id == MouseEvent.MOUSE_PRESSED) press = Owner.Content
            val back = wasAway && event.id != MouseEvent.MOUSE_ENTERED
            return EdgeStep(toContent = true, notice = MouseEvent.MOUSE_ENTERED.takeIf { back })
        }
        away = event.source
        val pressed = event.id == MouseEvent.MOUSE_PRESSED
        if (pressed) press = Owner.Frame
        return EdgeStep(
            toContent = false,
            notice = MouseEvent.MOUSE_EXITED.takeIf { !wasAway },
            act = EdgeAct.Start.takeIf { pressed && event.button == MouseEvent.BUTTON1 }
        )
    }
}

/**
 * The window, as far as its frame needs one. AWT makes no window without a
 * display, so what the frame does is written against this and a test hands it a
 * window that only writes down what it was told.
 */
internal interface FramedWindow {

    /** As [Frame.getExtendedState] has it. */
    var extendedState: Int

    val bounds: Rectangle

    /** The whole monitor the window is on, its panels included; null while it is on none. */
    val screen: Rectangle?

    val minimumSize: Dimension

    /** What the window manager does at all: one that tiles may do neither. */
    val canMinimize: Boolean
    val canMaximize: Boolean

    /** Whether the window is marked as being in full screen, which is a question to the X server. */
    fun isMarkedFullScreen(): Boolean

    /** Gives the drag that is under way to the window manager; false when it does not take it. */
    fun handOver(direction: Long): Boolean

    fun moveTo(x: Int, y: Int)

    fun resizeTo(bounds: Rectangle)

    /** What the system's own close button does. Whether the window hides or the app quits is not the frame's to say. */
    fun askToClose()
}

/** What there is of the frame to see: the title bar, the hairline around the window, and the bar's buttons. */
internal data class FrameLook(val bar: Boolean, val hairline: Boolean, val buttons: List<TitleBarButton>)

/**
 * What the parts of the frame do to the [window], and which of them there are.
 *
 * A move or a resize is offered to the window manager first. Where it does not
 * take it, the window follows the pointer from here.
 */
internal class FrameControls(private val window: FramedWindow) : DesktopTitleBar.Listener {

    private val maximized: Boolean get() = OwnWindowFrame.isMaximized(window.extendedState)
    private var fullScreen = false

    /** While the app moves the window itself: the place in the window the pointer holds it by. */
    private var held: Point? = null

    /** While the app resizes the window itself. */
    private var resize: Resize? = null

    private class Resize(val edge: FrameEdge, val from: Point, val bounds: Rectangle)

    /** Whether the window is resized by its edges. Asked at every move of the mouse, so full screen is as [look] last found it. */
    val hasEdges: Boolean get() = !maximized && !fullScreen

    /** The frame as the window wants it now. */
    fun look(): FrameLook {
        // Its size alone does not say it: a maximised window is as large where
        // there is no panel. Nor does being maximised speak against it: a
        // window put into full screen from there is marked as both.
        fullScreen = window.bounds == window.screen && window.isMarkedFullScreen()
        return FrameLook(
            bar = !fullScreen,
            hairline = !maximized && !fullScreen,
            buttons = OwnWindowFrame.buttons(window.canMinimize, window.canMaximize, maximized)
        )
    }

    override fun onButton(button: TitleBarButton) {
        when (button) {
            TitleBarButton.Minimize -> window.extendedState = window.extendedState or Frame.ICONIFIED
            TitleBarButton.Maximize, TitleBarButton.Restore -> toggleMaximized()
            TitleBarButton.Close -> window.askToClose()
        }
    }

    override fun onBar(action: BarAction, event: MouseEvent) {
        when (action) {
            BarAction.None -> Unit
            BarAction.ToggleMaximized -> if (window.canMaximize) toggleMaximized()
            BarAction.StartMove -> {
                held = null
                if (window.handOver(X11Events.MOVE) || maximized) return
                val at = window.bounds
                held = Point(event.xOnScreen - at.x, event.yOnScreen - at.y)
            }
            BarAction.Move -> held?.let { window.moveTo(event.xOnScreen - it.x, event.yOnScreen - it.y) }
        }
    }

    private fun toggleMaximized() {
        window.extendedState = OwnWindowFrame.maximizeToggled(window.extendedState)
    }

    fun startResize(edge: FrameEdge, event: MouseEvent) {
        resize = null
        if (window.handOver(edge.direction)) return
        resize = Resize(edge, event.locationOnScreen, window.bounds)
    }

    fun goOnResizing(event: MouseEvent) {
        val resize = resize ?: return
        window.resizeTo(
            OwnWindowFrame.resized(
                resize.bounds,
                resize.edge,
                event.xOnScreen - resize.from.x,
                event.yOnScreen - resize.from.y,
                window.minimumSize
            )
        )
    }
}
