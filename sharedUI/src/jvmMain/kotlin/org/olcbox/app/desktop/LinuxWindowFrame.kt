package org.olcbox.app.desktop

import androidx.compose.ui.graphics.toArgb
import org.olcbox.app.ui.theme.OlcboxDarkColorScheme
import java.awt.AWTEvent
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Cursor
import java.awt.EventQueue
import java.awt.Frame
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyEvent
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.BorderFactory
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.Timer
import javax.swing.plaf.basic.BasicPanelUI

/**
 * The frame of the window on Linux, where the window manager would draw one in
 * the desktop's colours around a dark app: a title bar of the app's own
 * ([DesktopTitleBar]) above the content, a hairline around both, and edges that
 * resize.
 *
 * Moving and resizing are the window manager's as before
 * ([X11WindowManager.takeDrag]): only it knows its snapping, its tiling and its
 * monitors. Where it does not take them, the window is moved and resized here.
 */
internal class LinuxWindowFrame private constructor(private val window: JFrame) : DesktopTitleBar.Listener {

    private val bar = DesktopTitleBar(this)
    private val content = window.contentPane as JComponent
    private val hairline = BorderFactory.createLineBorder(
        Color(OlcboxDarkColorScheme.outline.toArgb()), OwnWindowFrame.BORDER
    )

    private val maximized: Boolean get() = OwnWindowFrame.isMaximized(window.extendedState)
    private var fullScreen = false
    private var canMinimize = true
    private var canMaximize = true

    /** While the app moves the window itself: the place in the window the pointer holds it by. */
    private var held: Point? = null

    /** While the app resizes the window itself. */
    private var resize: Resize? = null

    private class Resize(val edge: FrameEdge, val from: Point, val bounds: Rectangle)

    /** The screen reader's names of the buttons, in the user's language. */
    fun name(names: Map<TitleBarButton, String>) = bar.name(names)

    private fun install() {
        // The look and feel paints a panel in the desktop's colour, and that is
        // what would show wherever Compose has not drawn yet.
        (content as? JPanel)?.setUI(BasicPanelUI())
        content.background = window.background
        content.add(bar, BorderLayout.NORTH)

        val order = TitleBarFocusOrder { if (bar.isVisible) bar.buttons else emptyList() }
        content.components.filterIsInstance<Container>().filter { it !== bar && it.isFocusCycleRoot }
            .forEach { it.focusTraversalPolicy = order }
        window.focusTraversalPolicy = order

        val edges = FrameEdgeFilter(window, { !maximized && !fullScreen && window.isResizable }, ::startResize, ::goOnResizing)
        Toolkit.getDefaultToolkit().systemEventQueue.push(object : EventQueue() {
            override fun dispatchEvent(event: AWTEvent) = edges.offer(event) { super.dispatchEvent(it) }
        })

        window.addHierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L && window.isDisplayable) {
                canMinimize = X11WindowManager.minimizes() ?: true
                canMaximize = Toolkit.getDefaultToolkit().isFrameStateSupported(Frame.MAXIMIZED_BOTH)
                refresh()
            }
        }
        window.addWindowStateListener { refresh() }
        window.addWindowListener(object : WindowAdapter() {
            override fun windowActivated(event: WindowEvent) { bar.isWindowActive = true }
            override fun windowDeactivated(event: WindowEvent) { bar.isWindowActive = false }
        })
        // Full screen comes as a new size and nothing else, and the window
        // manager may write down that it is full screen a moment after it.
        val settled = Timer(SETTLED_MS) { refresh() }.apply { isRepeats = false }
        window.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) {
                refresh()
                settled.restart()
            }
        })
        refresh()
    }

    /** The bar, its buttons and the hairline, as the state of the window wants them. */
    private fun refresh() {
        fullScreen = isFullScreen()
        bar.isVisible = !fullScreen
        bar.show(OwnWindowFrame.buttons(canMinimize, canMaximize, maximized))
        val border = if (maximized || fullScreen) null else hairline
        if (content.border !== border) content.border = border
    }

    private fun isFullScreen(): Boolean {
        val screen = window.graphicsConfiguration ?: return false
        if (screen.device.fullScreenWindow === window) return true
        return OwnWindowFrame.fillsScreen(window.bounds, screen.bounds, maximized) && X11WindowManager.isFullScreen(window)
    }

    override fun onButton(button: TitleBarButton) {
        when (button) {
            TitleBarButton.Minimize -> window.extendedState = window.extendedState or Frame.ICONIFIED
            TitleBarButton.Maximize, TitleBarButton.Restore -> toggleMaximized()
            // What the system's own button sends, so closing is decided where it
            // always was (main.kt's onCloseRequest).
            TitleBarButton.Close -> window.dispatchEvent(WindowEvent(window, WindowEvent.WINDOW_CLOSING))
        }
    }

    override fun onBar(action: BarAction, event: MouseEvent) {
        when (action) {
            BarAction.None -> Unit
            BarAction.ToggleMaximized -> if (canMaximize) toggleMaximized()
            BarAction.StartMove -> {
                held = null
                if (X11WindowManager.takeDrag(window, X11Events.MOVE) || maximized) return
                held = Point(event.xOnScreen - window.x, event.yOnScreen - window.y)
            }
            BarAction.Move -> held?.let { window.setLocation(event.xOnScreen - it.x, event.yOnScreen - it.y) }
        }
    }

    private fun toggleMaximized() {
        window.extendedState = OwnWindowFrame.maximizeToggled(window.extendedState)
    }

    private fun startResize(edge: FrameEdge, event: MouseEvent) {
        resize = null
        if (X11WindowManager.takeDrag(window, edge.direction)) return
        resize = Resize(edge, event.locationOnScreen, window.bounds)
    }

    private fun goOnResizing(event: MouseEvent) {
        val resize = resize ?: return
        window.bounds = OwnWindowFrame.resized(
            resize.bounds,
            resize.edge,
            event.xOnScreen - resize.from.x,
            event.yOnScreen - resize.from.y,
            window.minimumSize
        )
        window.validate()
    }

    companion object {
        private const val KEY = "ghostlane.window-frame"
        private const val SETTLED_MS = 250

        /** Before the window has a native peer: the frame is part of what is measured when it gets one. */
        fun install(window: JFrame) {
            val frame = LinuxWindowFrame(window)
            window.rootPane.putClientProperty(KEY, frame)
            frame.install()
        }

        fun of(window: JFrame): LinuxWindowFrame? = window.rootPane.getClientProperty(KEY) as? LinuxWindowFrame
    }
}

/**
 * Stands between the mouse and the window ([root]) and keeps for the frame what
 * happens on its edges ([EdgeWatch]).
 *
 * It works on the events before they are dispatched: Compose takes the mouse
 * straight from its canvas and knows no event that somebody else has used, so a
 * listener could see a press on the edge and not keep it from the content.
 */
internal class FrameEdgeFilter(
    private val root: Component,
    private val resizable: () -> Boolean,
    private val start: (FrameEdge, MouseEvent) -> Unit,
    private val drag: (MouseEvent) -> Unit
) {
    private val watch = EdgeWatch()

    /** The component that shows a resize cursor, and the cursor of its own it had; null for one it took from its parent. */
    private var shownOn: Component? = null
    private var ownCursor: Cursor? = null

    fun offer(event: AWTEvent, dispatch: (AWTEvent) -> Unit) {
        val place = (event as? MouseEvent)?.let { placeInRoot(it) }
        if (place == null) {
            dispatch(event)
            return
        }
        val component = event.component
        val step = watch.next(
            FramePointer(event.id, component, place.x, place.y, event.button, event.modifiersEx and ANY_BUTTON != 0),
            root.width, root.height, resizable()
        )
        // The content is told first and the cursor set after it, and the other
        // way about on the way back: it sets a cursor of its own on both.
        if (step.notice == MouseEvent.MOUSE_EXITED) dispatch(event.noticed(MouseEvent.MOUSE_EXITED))
        showCursor(component, watch.over)
        if (step.notice == MouseEvent.MOUSE_ENTERED) dispatch(event.noticed(MouseEvent.MOUSE_ENTERED))
        if (step.toContent) dispatch(event)
        when (step.act) {
            EdgeAct.Start -> watch.over?.let { start(it, event) }
            EdgeAct.Drag -> drag(event)
            null -> Unit
        }
    }

    /** Where in the window it happened; null when it was in another window (a dialog's owner is its parent, so the way up stops at a window). */
    private fun placeInRoot(event: MouseEvent): Point? {
        val place = Point(event.x, event.y)
        var component: Component = event.component ?: return null
        while (component !== root) {
            if (component is Window) return null
            place.translate(component.x, component.y)
            component = component.parent ?: return null
        }
        return place
    }

    /**
     * The notice names no button. The content is only told when none of its own
     * is held, and Compose would take the one that presses the edge for a press
     * on what it draws there.
     */
    private fun MouseEvent.noticed(id: Int) =
        MouseEvent(component, id, `when`, modifiersEx and ANY_BUTTON.inv(), x, y, xOnScreen, yOnScreen, 0, false, MouseEvent.NOBUTTON)

    private fun showCursor(component: Component, edge: FrameEdge?) {
        val before = shownOn
        if (before != null && (edge == null || before !== component)) {
            before.cursor = ownCursor
            shownOn = null
        }
        if (edge == null) return
        if (shownOn == null) {
            ownCursor = if (component.isCursorSet) component.cursor else null
            shownOn = component
        }
        // Again on every move: the content may answer the notice a little later.
        if (component.cursor.type != edge.cursor) component.cursor = Cursor.getPredefinedCursor(edge.cursor)
    }

    private companion object {
        const val ANY_BUTTON = MouseEvent.BUTTON1_DOWN_MASK or MouseEvent.BUTTON2_DOWN_MASK or MouseEvent.BUTTON3_DOWN_MASK
    }
}
