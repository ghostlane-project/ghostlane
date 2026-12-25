package org.olcbox.app.desktop

import java.awt.Cursor
import java.awt.Dimension
import java.awt.Frame
import java.awt.Rectangle
import java.awt.event.MouseEvent
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the frame the app draws on Linux decides, apart from the window it does it to. */
class OwnWindowFrameTest {

    // Whose frame

    @Test fun onLinuxTheFrameIsTheAppsOwnAndElsewhereTheSystems() {
        assertTrue(OwnWindowFrame.isUsed(DesktopOs.Linux, null))
        assertFalse(OwnWindowFrame.isUsed(DesktopOs.Windows, null))
        assertFalse(OwnWindowFrame.isUsed(DesktopOs.MacOS, null))
        assertFalse(OwnWindowFrame.isUsed(DesktopOs.Other, null))
    }

    @Test fun oneVariableGivesTheSystemsFrameBack() {
        assertEquals("OLCBOX_LINUX_FRAME", OwnWindowFrame.SWITCH)
        assertFalse(OwnWindowFrame.isUsed(DesktopOs.Linux, "system"))
        assertFalse(OwnWindowFrame.isUsed(DesktopOs.Linux, " System "))
        assertTrue(OwnWindowFrame.isUsed(DesktopOs.Linux, ""))
        assertTrue(OwnWindowFrame.isUsed(DesktopOs.Linux, "app"))
        // It is about Linux and turns nothing on where the system's frame is already ours to colour.
        assertFalse(OwnWindowFrame.isUsed(DesktopOs.Windows, "app"))
    }

    // Edges and corners

    private fun edge(x: Int, y: Int) = OwnWindowFrame.edgeAt(x, y, width = 430, height = 780)

    @Test fun theFourSidesAndTheFourCorners() {
        assertEquals(FrameEdge.Left, edge(0, 400))
        assertEquals(FrameEdge.Right, edge(429, 400))
        assertEquals(FrameEdge.Top, edge(215, 0))
        assertEquals(FrameEdge.Bottom, edge(215, 779))
        assertEquals(FrameEdge.TopLeft, edge(0, 0))
        assertEquals(FrameEdge.TopRight, edge(429, 0))
        assertEquals(FrameEdge.BottomLeft, edge(0, 779))
        assertEquals(FrameEdge.BottomRight, edge(429, 779))
    }

    /** A corner is taken from a finger's width along both of its sides: the few pixels of the point alone are not found by hand. */
    @Test fun aCornerReachesAlongBothOfItsSides() {
        assertEquals(FrameEdge.TopLeft, edge(OwnWindowFrame.CORNER - 1, 0))
        assertEquals(FrameEdge.TopLeft, edge(0, OwnWindowFrame.CORNER - 1))
        assertEquals(FrameEdge.Top, edge(OwnWindowFrame.CORNER, 0))
        assertEquals(FrameEdge.Left, edge(0, OwnWindowFrame.CORNER))
        assertEquals(FrameEdge.BottomRight, edge(429, 780 - OwnWindowFrame.CORNER))
        assertEquals(FrameEdge.Right, edge(429, 779 - OwnWindowFrame.CORNER))
    }

    @Test fun theContentBeginsBehindTheEdgeAndNothingIsOutside() {
        assertNull(edge(OwnWindowFrame.EDGE, 400))
        assertEquals(FrameEdge.Left, edge(OwnWindowFrame.EDGE - 1, 400))
        assertNull(edge(429 - OwnWindowFrame.EDGE, 400))
        // Inside the corner's square and off both of its sides: the content's.
        assertNull(edge(OwnWindowFrame.EDGE, OwnWindowFrame.EDGE))
        assertNull(edge(-1, 400))
        assertNull(edge(430, 400))
        assertNull(edge(215, 780))
    }

    /** The close button is in a corner: the edge must leave all of the square that is drawn. */
    @Test fun theButtonsAreClearOfTheEdge() {
        assertTrue((DesktopTitleBar.HEIGHT - DesktopTitleBar.BUTTON) / 2 + OwnWindowFrame.BORDER >= OwnWindowFrame.EDGE)
    }

    @Test fun everyEdgeShowsItsCursorAndNamesItsDirectionToTheWindowManager() {
        assertEquals(
            mapOf(
                FrameEdge.TopLeft to (Cursor.NW_RESIZE_CURSOR to 0L),
                FrameEdge.Top to (Cursor.N_RESIZE_CURSOR to 1L),
                FrameEdge.TopRight to (Cursor.NE_RESIZE_CURSOR to 2L),
                FrameEdge.Right to (Cursor.E_RESIZE_CURSOR to 3L),
                FrameEdge.BottomRight to (Cursor.SE_RESIZE_CURSOR to 4L),
                FrameEdge.Bottom to (Cursor.S_RESIZE_CURSOR to 5L),
                FrameEdge.BottomLeft to (Cursor.SW_RESIZE_CURSOR to 6L),
                FrameEdge.Left to (Cursor.W_RESIZE_CURSOR to 7L)
            ),
            FrameEdge.entries.associateWith { it.cursor to it.direction }
        )
    }

    // Buttons

    @Test fun theButtonsInTheOrderTheyStand() {
        assertEquals(
            listOf(TitleBarButton.Minimize, TitleBarButton.Maximize, TitleBarButton.Close),
            OwnWindowFrame.buttons(canMinimize = true, canMaximize = true, maximized = false)
        )
        assertEquals(
            listOf(TitleBarButton.Minimize, TitleBarButton.Restore, TitleBarButton.Close),
            OwnWindowFrame.buttons(canMinimize = true, canMaximize = true, maximized = true)
        )
    }

    /** A tiling window manager does neither, and a button that does nothing is worse than none. */
    @Test fun aButtonTheWindowManagerWouldIgnoreIsNotShown() {
        assertEquals(
            listOf(TitleBarButton.Close),
            OwnWindowFrame.buttons(canMinimize = false, canMaximize = false, maximized = false)
        )
    }

    @Test fun maximizingGoesThereAndBackAndKeepsWhatElseTheStateSays() {
        assertEquals(Frame.MAXIMIZED_BOTH, OwnWindowFrame.maximizeToggled(Frame.NORMAL))
        assertEquals(Frame.NORMAL, OwnWindowFrame.maximizeToggled(Frame.MAXIMIZED_BOTH))
        assertEquals(Frame.MAXIMIZED_BOTH or Frame.ICONIFIED, OwnWindowFrame.maximizeToggled(Frame.ICONIFIED))
        // Snapped to half of the screen, the window is as tall as it can be and no more: the next step is the whole screen.
        assertEquals(Frame.MAXIMIZED_BOTH, OwnWindowFrame.maximizeToggled(Frame.MAXIMIZED_VERT))
        assertFalse(OwnWindowFrame.isMaximized(Frame.MAXIMIZED_VERT))
        assertTrue(OwnWindowFrame.isMaximized(Frame.MAXIMIZED_BOTH or Frame.ICONIFIED))
    }

    // Full screen

    private val screen = Rectangle(0, 0, 1920, 1080)

    @Test fun aWindowThatFillsTheScreenIsAskedAboutAndNoOther() {
        assertTrue(OwnWindowFrame.fillsScreen(Rectangle(0, 0, 1920, 1080), screen, maximized = false))
        assertFalse(OwnWindowFrame.fillsScreen(Rectangle(0, 27, 1920, 1053), screen, maximized = false))
        // Maximised on a screen with no panel is as large, and keeps its bar.
        assertFalse(OwnWindowFrame.fillsScreen(Rectangle(0, 0, 1920, 1080), screen, maximized = true))
        assertTrue(OwnWindowFrame.fillsScreen(Rectangle(1920, 0, 1280, 1024), Rectangle(1920, 0, 1280, 1024), maximized = false))
    }

    // Resizing without a window manager's help

    private val start = Rectangle(100, 100, 430, 780)
    private val minimum = Dimension(350, 600)

    private fun resized(edge: FrameEdge, dx: Int, dy: Int) = OwnWindowFrame.resized(start, edge, dx, dy, minimum)

    @Test fun anEdgeMovesItsOwnSideAndLeavesTheOthers() {
        assertEquals(Rectangle(100, 100, 480, 780), resized(FrameEdge.Right, 50, 70))
        assertEquals(Rectangle(100, 100, 430, 850), resized(FrameEdge.Bottom, 50, 70))
        assertEquals(Rectangle(50, 100, 480, 780), resized(FrameEdge.Left, -50, 70))
        assertEquals(Rectangle(100, 30, 430, 850), resized(FrameEdge.Top, 50, -70))
        assertEquals(Rectangle(50, 30, 480, 850), resized(FrameEdge.TopLeft, -50, -70))
        assertEquals(Rectangle(100, 100, 480, 850), resized(FrameEdge.BottomRight, 50, 70))
    }

    /** Past the smallest size the side stops, and the far side stays where it was instead of being pushed along. */
    @Test fun theSmallestSizeHoldsFromEverySide() {
        assertEquals(Rectangle(100, 100, 350, 600), resized(FrameEdge.BottomRight, -400, -700))
        assertEquals(Rectangle(180, 280, 350, 600), resized(FrameEdge.TopLeft, 400, 700))
    }

    // Moving by the bar

    @Test fun aPressThatIsHeldAndMovedMovesTheWindow() {
        val gesture = TitleBarGesture()
        assertEquals(BarAction.None, gesture.pressed(100, 10, clicks = 1))
        assertEquals(BarAction.None, gesture.dragged(102, 11))
        assertEquals(BarAction.StartMove, gesture.dragged(106, 11))
        assertEquals(BarAction.Move, gesture.dragged(140, 30))
        gesture.released()
        assertEquals(BarAction.None, gesture.dragged(160, 30))
    }

    @Test fun aSecondClickMaximizesAndTheMoveThatFollowsItIsNotOne() {
        val gesture = TitleBarGesture()
        gesture.pressed(100, 10, clicks = 1)
        gesture.released()
        assertEquals(BarAction.ToggleMaximized, gesture.pressed(101, 10, clicks = 2))
        assertEquals(BarAction.None, gesture.dragged(150, 60))
        gesture.released()
        // A third quick click is not a second double click.
        assertEquals(BarAction.None, gesture.pressed(101, 10, clicks = 3))
    }

    /** Two quick drags are two presses close together, and not a double click. */
    @Test fun aPressRightAfterAMoveIsNotADoubleClick() {
        val gesture = TitleBarGesture()
        gesture.pressed(100, 10, clicks = 1)
        assertEquals(BarAction.StartMove, gesture.dragged(130, 10))
        gesture.released()
        assertEquals(BarAction.None, gesture.pressed(130, 10, clicks = 2))
        assertEquals(BarAction.StartMove, gesture.dragged(150, 10))
    }

    // Edges over the content

    private val content = "content"
    private val bar = "bar"
    private val watch = EdgeWatch()

    private fun offer(
        id: Int,
        x: Int,
        y: Int = 400,
        button: Int = MouseEvent.NOBUTTON,
        held: Boolean = false,
        source: Any = content,
        resizable: Boolean = true
    ) = watch.next(FramePointer(id, source, x, y, button, held), width = 430, height = 780, resizable = resizable)

    @Test fun theContentIsToldThatThePointerLeftItWhenAnEdgeTakesIt() {
        assertEquals(EdgeStep(toContent = true), offer(MouseEvent.MOUSE_ENTERED, 60))
        assertEquals(EdgeStep(toContent = true), offer(MouseEvent.MOUSE_MOVED, 40))
        assertEquals(EdgeStep(toContent = false, notice = MouseEvent.MOUSE_EXITED), offer(MouseEvent.MOUSE_MOVED, 2))
        assertEquals(FrameEdge.Left, watch.over)
        // Said once.
        assertEquals(EdgeStep(toContent = false), offer(MouseEvent.MOUSE_MOVED, 1))
        assertEquals(EdgeStep(toContent = true, notice = MouseEvent.MOUSE_ENTERED), offer(MouseEvent.MOUSE_MOVED, 9))
        assertNull(watch.over)
    }

    @Test fun leavingTheWindowThroughAnEdgeIsSaidOnce() {
        offer(MouseEvent.MOUSE_MOVED, 40)
        offer(MouseEvent.MOUSE_MOVED, 2)
        assertEquals(EdgeStep(toContent = false), offer(MouseEvent.MOUSE_EXITED, -1))
        assertNull(watch.over)
        // And coming straight back in brings its own word.
        assertEquals(EdgeStep(toContent = true), offer(MouseEvent.MOUSE_ENTERED, 60))
    }

    @Test fun aPressOnAnEdgeStartsTheResizeAndTheContentNeverSeesIt() {
        offer(MouseEvent.MOUSE_MOVED, 2)
        assertEquals(EdgeStep(toContent = false, act = EdgeAct.Start), offer(MouseEvent.MOUSE_PRESSED, 2, button = 1, held = true))
        // The pointer runs ahead of the edge it drags: still the frame's.
        assertEquals(EdgeStep(toContent = false, act = EdgeAct.Drag), offer(MouseEvent.MOUSE_DRAGGED, 60, held = true))
        assertEquals(FrameEdge.Left, watch.over)
        assertEquals(EdgeStep(toContent = false), offer(MouseEvent.MOUSE_RELEASED, 60, button = 1))
        assertTrue(offer(MouseEvent.MOUSE_MOVED, 60).toContent)
    }

    @Test fun theClickThatFollowsAReleaseOnAnEdgeIsNotTheContents() {
        offer(MouseEvent.MOUSE_PRESSED, 2, button = 1, held = true)
        offer(MouseEvent.MOUSE_RELEASED, 2, button = 1)
        assertFalse(offer(MouseEvent.MOUSE_CLICKED, 2, button = 1).toContent)
    }

    /** Text selected with the mouse runs past the edge of the window, and the content must hear the end of it. */
    @Test fun aPressThatBeganInTheContentStaysTheContents() {
        assertTrue(offer(MouseEvent.MOUSE_PRESSED, 60, button = 1, held = true).toContent)
        assertEquals(EdgeStep(toContent = true), offer(MouseEvent.MOUSE_DRAGGED, 2, held = true))
        assertNull(watch.over)
        assertEquals(EdgeStep(toContent = true), offer(MouseEvent.MOUSE_RELEASED, 2, button = 1))
        assertFalse(offer(MouseEvent.MOUSE_MOVED, 2).toContent)
    }

    /** The window manager that takes a move over also takes the release: the next event with no button down says so. */
    @Test fun aReleaseThatNeverCameDoesNotKeepTheWindow() {
        offer(MouseEvent.MOUSE_PRESSED, 60, y = 20, button = 1, held = true, source = bar)
        assertFalse(offer(MouseEvent.MOUSE_MOVED, 2).toContent)

        offer(MouseEvent.MOUSE_PRESSED, 2, button = 1, held = true)
        assertTrue(offer(MouseEvent.MOUSE_MOVED, 60).toContent)

        offer(MouseEvent.MOUSE_PRESSED, 2, button = 1, held = true)
        assertTrue(offer(MouseEvent.MOUSE_PRESSED, 60, button = 1, held = true).toContent)
    }

    @Test fun aMaximizedWindowHasNoEdges() {
        assertEquals(EdgeStep(toContent = true), offer(MouseEvent.MOUSE_MOVED, 0, resizable = false))
        assertEquals(EdgeStep(toContent = true), offer(MouseEvent.MOUSE_PRESSED, 0, button = 1, held = true, resizable = false))
    }

    @Test fun anotherButtonOnAnEdgeResizesNothingAndPressesNothing() {
        val step = offer(MouseEvent.MOUSE_PRESSED, 2, button = 3, held = true)
        assertFalse(step.toContent)
        assertNull(step.act)
    }

    @Test fun theWheelTurnsTheListWhereverThePointerIs() {
        offer(MouseEvent.MOUSE_MOVED, 2)
        assertEquals(EdgeStep(toContent = true), offer(MouseEvent.MOUSE_WHEEL, 2))
        assertEquals(FrameEdge.Left, watch.over)
    }

    // What is said to the window manager

    /** The five fields of _NET_WM_MOVERESIZE: where the pointer is, which way, which button, and that a normal application asks. */
    @Test fun theMoveMessageIsWhatTheSpecificationSays() {
        assertEquals(listOf(812L, 340L, 8L, 1L, 1L), X11Events.moveResize(812, 340, X11Events.MOVE).toList())
        assertEquals(listOf(-5L, 3L, 4L, 1L, 1L), X11Events.moveResize(-5, 3, FrameEdge.BottomRight.direction).toList())
    }

    /** Xlib's XClientMessageEvent on a 64-bit machine, field by field. */
    @Test fun theMessageLiesInMemoryAsXlibReadsIt() {
        val event = X11Events.clientMessage(window = 0x4200007, type = 311, data = longArrayOf(812, 340, 8, 1, 1))
        assertTrue(event.isDirect)
        assertEquals(X11Events.EVENT_BYTES, event.capacity())
        assertEquals(ByteOrder.nativeOrder(), event.order())
        assertEquals(33, event.getInt(0))
        assertEquals(0x4200007, event.getLong(32))
        assertEquals(311, event.getLong(40))
        assertEquals(32, event.getInt(48))
        assertEquals(listOf(812L, 340L, 8L, 1L, 1L), (0 until 5).map { event.getLong(56 + 8 * it) })
    }

    /**
     * XButtonEvent, the release AWT is told of before the window manager takes
     * the pointer. It has to say that button 1 was the one held (the state's
     * bit 8) and the one let go, or AWT goes on sending every press and move
     * to the component the drag began on.
     */
    @Test fun theReleaseLiesInMemoryAsXlibReadsIt() {
        val event = X11Events.buttonRelease(window = 0x4200007, root = 0x1e3, x = 200, y = 12, rootX = 812, rootY = 340)
        assertEquals(X11Events.EVENT_BYTES, event.capacity())
        assertEquals(5, event.getInt(0))
        assertEquals(0x4200007, event.getLong(32))
        assertEquals(0x1e3, event.getLong(40))
        assertEquals(listOf(200, 12, 812, 340), listOf(64, 68, 72, 76).map { event.getInt(it) })
        assertEquals(256, event.getInt(80))
        assertEquals(1, event.getInt(84))
        assertEquals(1, event.getInt(88))
    }
}
