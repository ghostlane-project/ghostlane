package org.olcbox.app.desktop

import java.awt.Dimension
import java.awt.Frame
import java.awt.Rectangle
import java.awt.event.MouseEvent
import javax.swing.JPanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the frame does to the window on Linux, done to one that only writes it down. */
class FrameControlsTest {

    /** A window on a monitor of 1920 by 1080 with a panel of 27 at the top. */
    private class Told : FramedWindow {
        override var extendedState = Frame.NORMAL
        override var bounds = Rectangle(100, 100, 430, 780)
        override var screen: Rectangle? = Rectangle(0, 0, 1920, 1080)
        override val minimumSize = Dimension(350, 600)
        override var canMinimize = true
        override var canMaximize = true

        var markedFullScreen = false
        var timesAsked = 0
        override fun isMarkedFullScreen(): Boolean {
            timesAsked++
            return markedFullScreen
        }

        /** Whether the window manager takes a drag over, and the directions it was offered. */
        var takesDrags = true
        val offered = mutableListOf<Long>()
        override fun handOver(direction: Long): Boolean {
            offered += direction
            return takesDrags
        }

        override fun moveTo(x: Int, y: Int) { bounds = Rectangle(x, y, bounds.width, bounds.height) }
        override fun resizeTo(bounds: Rectangle) { this.bounds = bounds }

        var timesAskedToClose = 0
        override fun askToClose() { timesAskedToClose++ }

        fun maximize() {
            extendedState = Frame.MAXIMIZED_BOTH
            bounds = Rectangle(0, 27, 1920, 1053)
        }

        /** By the desktop's own key: the size and the mark are all that changes, a maximised window stays marked as that too. */
        fun goFullScreen() {
            bounds = Rectangle(0, 0, 1920, 1080)
            markedFullScreen = true
        }
    }

    private val window = Told()
    private val start = window.bounds
    private val controls = FrameControls(window)

    // The buttons

    /** Pressed on the bar itself, as it shows them for this window. */
    private fun press(button: TitleBarButton) {
        val bar = DesktopTitleBar(controls)
        bar.show(controls.look().buttons)
        bar.buttons.single { it.kind == button }.doClick(0)
    }

    @Test fun minimizePutsTheWindowAwayAndClosesNothing() {
        press(TitleBarButton.Minimize)
        assertEquals(Frame.ICONIFIED, window.extendedState)
        assertEquals(0, window.timesAskedToClose)
    }

    /** A maximised window comes back from the taskbar as large as it went. */
    @Test fun aMaximizedWindowIsStillMaximizedWhenMinimized() {
        window.maximize()
        press(TitleBarButton.Minimize)
        assertEquals(Frame.MAXIMIZED_BOTH or Frame.ICONIFIED, window.extendedState)
    }

    @Test fun maximizeAndRestoreGoThereAndBack() {
        press(TitleBarButton.Maximize)
        assertEquals(Frame.MAXIMIZED_BOTH, window.extendedState)
        press(TitleBarButton.Restore)
        assertEquals(Frame.NORMAL, window.extendedState)
        assertEquals(0, window.timesAskedToClose)
    }

    /** It asks, as the system's own button does: whether the app hides or quits is decided elsewhere. */
    @Test fun closeAsksTheWindowToCloseAndDoesNothingElseToIt() {
        press(TitleBarButton.Close)
        assertEquals(1, window.timesAskedToClose)
        assertEquals(Frame.NORMAL, window.extendedState)
        assertEquals(start, window.bounds)
    }

    // What there is of the frame

    @Test fun aWindowHasItsBarItsHairlineAndItsEdges() {
        assertEquals(
            FrameLook(bar = true, hairline = true, listOf(TitleBarButton.Minimize, TitleBarButton.Maximize, TitleBarButton.Close)),
            controls.look()
        )
        assertTrue(controls.hasEdges)
        // Nobody is asked about a window that does not even fill its screen.
        assertEquals(0, window.timesAsked)
    }

    @Test fun aMaximizedWindowKeepsItsBarAndNothingAroundIt() {
        window.maximize()
        assertEquals(
            FrameLook(bar = true, hairline = false, listOf(TitleBarButton.Minimize, TitleBarButton.Restore, TitleBarButton.Close)),
            controls.look()
        )
        assertFalse(controls.hasEdges)
    }

    @Test fun inFullScreenThereIsNoFrame() {
        window.goFullScreen()
        val look = controls.look()
        assertFalse(look.bar)
        assertFalse(look.hairline)
        assertFalse(controls.hasEdges)
    }

    /** Window managers leave the mark of a maximised window on it when it goes into full screen from there. */
    @Test fun aMaximizedWindowPutIntoFullScreenHasNoFrameEither() {
        window.maximize()
        assertTrue(controls.look().bar)
        window.goFullScreen()
        assertEquals(Frame.MAXIMIZED_BOTH, window.extendedState)
        assertFalse(controls.look().bar)
        assertFalse(controls.look().hairline)
        // And back to where it came from.
        window.markedFullScreen = false
        window.maximize()
        assertTrue(controls.look().bar)
    }

    /** On a monitor with no panel a maximised window is as large as one in full screen, and must keep the buttons that restore it. */
    @Test fun aMaximizedWindowOnAScreenWithNoPanelKeepsItsBar() {
        window.maximize()
        window.bounds = Rectangle(0, 0, 1920, 1080)
        assertTrue(controls.look().bar)
        assertFalse(controls.look().hairline)
    }

    @Test fun fullScreenIsTheMonitorTheWindowIsOn() {
        window.markedFullScreen = true
        window.screen = Rectangle(1920, 0, 1280, 1024)
        window.bounds = Rectangle(1920, 0, 1280, 1024)
        assertFalse(controls.look().bar)
        window.screen = null
        assertTrue(controls.look().bar)
    }

    // Moving by the bar

    private fun mouse(x: Int, y: Int) =
        MouseEvent(JPanel(), MouseEvent.MOUSE_DRAGGED, 0, MouseEvent.BUTTON1_DOWN_MASK, 0, 0, x, y, 1, false, MouseEvent.NOBUTTON)

    @Test fun aMoveIsTheWindowManagersWhereItTakesIt() {
        controls.onBar(BarAction.StartMove, mouse(200, 110))
        controls.onBar(BarAction.Move, mouse(260, 150))
        assertEquals(listOf(X11Events.MOVE), window.offered)
        assertEquals(start, window.bounds)
    }

    @Test fun whereItDoesNotTheWindowFollowsThePointerByThePlaceItIsHeld() {
        window.takesDrags = false
        controls.onBar(BarAction.StartMove, mouse(200, 110))
        controls.onBar(BarAction.Move, mouse(260, 150))
        assertEquals(Rectangle(160, 140, 430, 780), window.bounds)
        controls.onBar(BarAction.Move, mouse(200, 110))
        assertEquals(start, window.bounds)
        // The next one is taken: what is left of the last must not move the window beside it.
        window.takesDrags = true
        controls.onBar(BarAction.StartMove, mouse(200, 110))
        controls.onBar(BarAction.Move, mouse(400, 400))
        assertEquals(start, window.bounds)
    }

    /** The window manager restores a maximised window that is dragged; the app has no way to, and leaves it where it is. */
    @Test fun aMaximizedWindowIsMovedByTheWindowManagerOrNotAtAll() {
        window.takesDrags = false
        window.maximize()
        val filled = window.bounds
        controls.onBar(BarAction.StartMove, mouse(200, 40))
        controls.onBar(BarAction.Move, mouse(260, 150))
        assertEquals(listOf(X11Events.MOVE), window.offered)
        assertEquals(filled, window.bounds)
    }

    @Test fun aDoubleClickOnTheBarMaximizesWhereThereIsAButtonForIt() {
        controls.onBar(BarAction.ToggleMaximized, mouse(200, 110))
        assertEquals(Frame.MAXIMIZED_BOTH, window.extendedState)
        controls.onBar(BarAction.ToggleMaximized, mouse(200, 110))
        assertEquals(Frame.NORMAL, window.extendedState)
        window.canMaximize = false
        controls.onBar(BarAction.ToggleMaximized, mouse(200, 110))
        assertEquals(Frame.NORMAL, window.extendedState)
    }

    // Resizing by the edges

    @Test fun aResizeIsTheWindowManagersWhereItTakesIt() {
        for (edge in FrameEdge.entries) controls.startResize(edge, mouse(530, 880))
        controls.goOnResizing(mouse(600, 900))
        assertEquals(FrameEdge.entries.map { it.direction }, window.offered)
        assertEquals(start, window.bounds)
    }

    @Test fun whereItDoesNotTheEdgeFollowsThePointer() {
        window.takesDrags = false
        controls.startResize(FrameEdge.BottomRight, mouse(529, 879))
        controls.goOnResizing(mouse(579, 899))
        assertEquals(Rectangle(100, 100, 480, 800), window.bounds)
        // Counted from where the drag began and not from the last step, or a stop at the smallest size would be lost.
        controls.goOnResizing(mouse(0, 0))
        assertEquals(Rectangle(100, 100, 350, 600), window.bounds)
        controls.goOnResizing(mouse(529, 879))
        assertEquals(start, window.bounds)
        // The next one is taken: what is left of the last must not resize the window beside it.
        window.takesDrags = true
        controls.startResize(FrameEdge.Left, mouse(100, 400))
        controls.goOnResizing(mouse(50, 400))
        assertEquals(start, window.bounds)
    }
}
