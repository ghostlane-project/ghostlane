package org.olcbox.app.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import org.olcbox.app.ui.components.kit.pkScreenBackground
import org.olcbox.app.ui.render.BoardFixture
import org.olcbox.app.ui.render.Phone
import org.olcbox.app.ui.render.renderDir
import org.olcbox.app.ui.render.renderPng
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.OlcboxDarkColorScheme
import org.olcbox.app.ui.theme.inLook
import java.awt.AWTEvent
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.event.ActionEvent
import java.awt.event.FocusEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.imageio.ImageIO
import javax.swing.JPanel
import javax.swing.KeyStroke
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The title bar the app draws on Linux, laid out, drawn and pressed with no display. */
class DesktopTitleBarTest {

    private class Heard : DesktopTitleBar.Listener {
        val pressed = mutableListOf<TitleBarButton>()
        val actions = mutableListOf<BarAction>()
        override fun onButton(button: TitleBarButton) { pressed += button }
        override fun onBar(action: BarAction, event: MouseEvent) { actions += action }
    }

    private val heard = Heard()
    private val bar = DesktopTitleBar(heard)

    /** The window as it is put together: the bar above, the app's content below. */
    private fun window(
        width: Int = 430,
        height: Int = 780,
        buttons: List<TitleBarButton> = listOf(TitleBarButton.Minimize, TitleBarButton.Maximize, TitleBarButton.Close)
    ): JPanel {
        bar.show(buttons)
        return JPanel(BorderLayout()).apply {
            background = Color(0xFF07080D.toInt())
            add(bar, BorderLayout.NORTH)
            add(JPanel().apply { isOpaque = false }, BorderLayout.CENTER)
            size = Dimension(width, height)
            doLayout()
            bar.doLayout()
        }
    }

    private fun mouse(id: Int, x: Int, y: Int, clicks: Int = 1, button: Int = MouseEvent.BUTTON1, held: Boolean = true) =
        MouseEvent(bar, id, 0, if (held) MouseEvent.BUTTON1_DOWN_MASK else 0, x, y, 500 + x, 300 + y, clicks, false, button)

    @Test fun theButtonsStandOnTheRightWithCloseInTheCorner() {
        window()
        assertEquals(DesktopTitleBar.HEIGHT, bar.height)
        assertEquals(listOf(TitleBarButton.Minimize, TitleBarButton.Maximize, TitleBarButton.Close), bar.buttons.map { it.kind })
        // All the way into the corner: in a maximised window a pointer thrown there presses Close.
        assertEquals(430, bar.buttons.last().let { it.x + it.width })
        assertTrue(bar.buttons.all { it.y == 0 && it.height == DesktopTitleBar.HEIGHT })
        bar.buttons.zipWithNext { left, right -> assertEquals(left.x + left.width, right.x) }
    }

    @Test fun theMiddleButtonFollowsTheWindow() {
        window()
        bar.show(listOf(TitleBarButton.Minimize, TitleBarButton.Restore, TitleBarButton.Close))
        bar.doLayout()
        assertEquals(listOf(TitleBarButton.Minimize, TitleBarButton.Restore, TitleBarButton.Close), bar.buttons.map { it.kind })
        bar.show(listOf(TitleBarButton.Close))
        bar.doLayout()
        assertEquals(1, bar.componentCount)
        assertEquals(430, bar.buttons.single().let { it.x + it.width })
    }

    /** Showing the same buttons again leaves them be: a new one under the pointer would lose its press and its focus. */
    @Test fun theSameButtonsAreNotMadeAgain() {
        window()
        val before = bar.buttons.toList()
        bar.show(before.map { it.kind })
        before.zip(bar.buttons).forEach { (old, new) -> assertSame(old, new) }
        // And a window maximised with the keyboard's focus on the button keeps it there.
        bar.show(listOf(TitleBarButton.Minimize, TitleBarButton.Restore, TitleBarButton.Close))
        before.zip(bar.buttons).forEach { (old, new) -> assertSame(old, new) }
    }

    @Test fun eachButtonSaysItsNameToAScreenReader() {
        window()
        bar.name(
            mapOf(
                TitleBarButton.Minimize to "Свернуть",
                TitleBarButton.Maximize to "Развернуть",
                TitleBarButton.Restore to "Восстановить",
                TitleBarButton.Close to "Закрыть"
            )
        )
        assertEquals(listOf("Свернуть", "Развернуть", "Закрыть"), bar.buttons.map { it.accessibleContext.accessibleName })
        assertTrue(bar.buttons.all { it.accessibleContext.accessibleRole == AccessibleRole.PUSH_BUTTON })
        bar.show(listOf(TitleBarButton.Minimize, TitleBarButton.Restore, TitleBarButton.Close))
        assertEquals("Восстановить", bar.buttons[1].accessibleContext.accessibleName)
    }

    /**
     * A screen reader walks down from the window and up from the component with
     * the focus. A part of the way that is not accessible itself hides all
     * that is in it, whatever names are in there.
     */
    @Test fun aScreenReaderFindsTheButtonsFromTheWindow() {
        fun below(context: AccessibleContext): List<AccessibleContext> =
            (0 until context.accessibleChildrenCount).map { context.getAccessibleChild(it).accessibleContext }
                .flatMap { listOf(it) + below(it) }

        val root = window()
        bar.name(mapOf(TitleBarButton.Minimize to "Minimize", TitleBarButton.Maximize to "Maximize", TitleBarButton.Close to "Close"))
        val found = below(root.accessibleContext).filter { it.accessibleRole == AccessibleRole.PUSH_BUTTON }
        assertEquals(listOf("Minimize", "Maximize", "Close"), found.map { it.accessibleName })
        // And back up from each of them to the window.
        found.forEachIndexed { index, button ->
            assertEquals(index, button.accessibleIndexInParent)
            assertSame<Any?>(bar, button.accessibleParent)
        }
        assertSame<Any?>(root, bar.accessibleContext.accessibleParent)
    }

    @Test fun aPressIsHeardAsTheButtonItWasOn() {
        window()
        bar.buttons.forEach { it.doClick(0) }
        assertEquals(listOf(TitleBarButton.Minimize, TitleBarButton.Maximize, TitleBarButton.Close), heard.pressed)
    }

    @Test fun theKeyboardPressesTheFocusedButton() {
        window()
        val close = bar.buttons.last()
        for (key in listOf(KeyEvent.VK_ENTER, KeyEvent.VK_SPACE)) {
            val name = close.inputMap.get(KeyStroke.getKeyStroke(key, 0))
            close.actionMap.get(name).actionPerformed(ActionEvent(close, ActionEvent.ACTION_PERFORMED, ""))
        }
        assertEquals(listOf(TitleBarButton.Close, TitleBarButton.Close), heard.pressed)
    }

    /** A click on a button must not take the keyboard from the field a person was typing in. */
    @Test fun aClickOnAButtonLeavesTheFocusWhereItIs() {
        window()
        assertTrue(bar.buttons.none { it.isRequestFocusEnabled })
        assertTrue(bar.buttons.all { it.isFocusable })
    }

    @Test fun aDragAndADoubleClickOnTheBarAreHeard() {
        window()
        bar.dispatchEvent(mouse(MouseEvent.MOUSE_PRESSED, 100, 10))
        bar.dispatchEvent(mouse(MouseEvent.MOUSE_DRAGGED, 130, 10, button = MouseEvent.NOBUTTON))
        bar.dispatchEvent(mouse(MouseEvent.MOUSE_RELEASED, 130, 10, held = false))
        bar.dispatchEvent(mouse(MouseEvent.MOUSE_PRESSED, 100, 10))
        bar.dispatchEvent(mouse(MouseEvent.MOUSE_RELEASED, 100, 10, held = false))
        bar.dispatchEvent(mouse(MouseEvent.MOUSE_PRESSED, 100, 10, clicks = 2))
        assertEquals(listOf(BarAction.StartMove, BarAction.ToggleMaximized), heard.actions)
    }

    @Test fun onlyTheMainButtonMovesTheWindow() {
        window()
        bar.dispatchEvent(MouseEvent(bar, MouseEvent.MOUSE_PRESSED, 0, MouseEvent.BUTTON3_DOWN_MASK, 100, 10, 1, true, MouseEvent.BUTTON3))
        bar.dispatchEvent(MouseEvent(bar, MouseEvent.MOUSE_DRAGGED, 0, MouseEvent.BUTTON3_DOWN_MASK, 160, 10, 0, false, MouseEvent.NOBUTTON))
        assertEquals(emptyList(), heard.actions)
    }

    // The keyboard's way in and out

    @Test fun tabGoesFromTheContentThroughTheButtonsAndBack() {
        val root = window()
        val content = JPanel()
        val order = TitleBarFocusOrder { bar.buttons }
        val (minimize, maximize, close) = bar.buttons
        assertSame(minimize, order.getComponentAfter(root, content))
        assertSame(maximize, order.getComponentAfter(root, minimize))
        assertSame(close, order.getComponentAfter(root, maximize))
        assertSame(content, order.getComponentAfter(root, close))
        assertSame(close, order.getComponentBefore(root, content))
        assertSame(minimize, order.getComponentBefore(root, maximize))
        assertSame(content, order.getComponentBefore(root, minimize))
        // A window that opens gives the keyboard to its content, never to the bar.
        assertNull(order.getDefaultComponent(root))
        assertNull(order.getFirstComponent(root))
        assertNull(order.getLastComponent(root))
    }

    // Edges over the content

    private class Edges(root: Component, resizable: () -> Boolean = { true }) {
        val started = mutableListOf<FrameEdge>()
        var drags = 0
        val filter = FrameEdgeFilter(root, resizable, start = { edge, _ -> started += edge }, drag = { drags++ })
        val delivered = mutableListOf<Pair<Component, Int>>()
        fun offer(component: Component, id: Int, x: Int, y: Int, held: Boolean = false, button: Int = MouseEvent.NOBUTTON) =
            filter.offer(MouseEvent(component, id, 0, if (held) MouseEvent.BUTTON1_DOWN_MASK else 0, x, y, 0, 0, 0, false, button)) {
                delivered += (it.source as Component) to it.id
            }
    }

    @Test fun thePointerOnAnEdgeShowsTheResizeCursorOverTheContentAndGivesTheContentsBack() {
        val root = window()
        val content = root.getComponent(1).also { it.cursor = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR) }
        val edges = Edges(root)
        edges.offer(content, MouseEvent.MOUSE_MOVED, 100, 300)
        edges.offer(content, MouseEvent.MOUSE_MOVED, 1, 300)
        assertEquals(Cursor.W_RESIZE_CURSOR, content.cursor.type)
        edges.offer(content, MouseEvent.MOUSE_PRESSED, 1, 300, held = true, button = 1)
        edges.offer(content, MouseEvent.MOUSE_DRAGGED, 50, 300, held = true)
        edges.offer(content, MouseEvent.MOUSE_RELEASED, 50, 300, button = 1)
        assertEquals(listOf(FrameEdge.Left), edges.started)
        assertEquals(1, edges.drags)
        edges.offer(content, MouseEvent.MOUSE_MOVED, 100, 300)
        assertEquals(Cursor.TEXT_CURSOR, content.cursor.type)
        assertEquals(
            listOf(MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_EXITED, MouseEvent.MOUSE_ENTERED, MouseEvent.MOUSE_MOVED).map { content to it },
            edges.delivered
        )
    }

    /** The place is the window's and not the component's: below the bar, the content's own top is no edge. */
    @Test fun anEdgeIsMeasuredInTheWindow() {
        val root = window()
        val content = root.getComponent(1)
        val edges = Edges(root)
        edges.offer(content, MouseEvent.MOUSE_MOVED, 200, 0)
        assertEquals(listOf(content to MouseEvent.MOUSE_MOVED), edges.delivered)
        edges.offer(content, MouseEvent.MOUSE_PRESSED, 429, content.height - 1, held = true, button = 1)
        assertEquals(listOf(FrameEdge.BottomRight), edges.started)
    }

    /** Compose reads from every event which buttons are down, and would take one it hears of with the notice for a press on what is drawn there. */
    @Test fun thePressOnAnEdgeIsNotInTheNoticeThatThePointerLeft() {
        val root = window()
        val heard = mutableListOf<MouseEvent>()
        val filter = FrameEdgeFilter(root, { true }, start = { _, _ -> }, drag = { })
        val press = MouseEvent(root.getComponent(1), MouseEvent.MOUSE_PRESSED, 0, MouseEvent.BUTTON1_DOWN_MASK, 1, 300, 1, false, MouseEvent.BUTTON1)
        filter.offer(press) { heard += it as MouseEvent }
        assertEquals(listOf(MouseEvent.MOUSE_EXITED), heard.map { it.id })
        assertEquals(0, heard.single().modifiersEx and MouseEvent.BUTTON1_DOWN_MASK)
    }

    @Test fun aCursorTheContentNeverSetIsUnsetAgain() {
        val root = window()
        val content = root.getComponent(1)
        val edges = Edges(root)
        edges.offer(content, MouseEvent.MOUSE_MOVED, 1, 300)
        assertTrue(content.isCursorSet)
        edges.offer(content, MouseEvent.MOUSE_EXITED, -1, 300)
        assertEquals(false, content.isCursorSet)
    }

    @Test fun whatIsNotTheWindowsMouseGoesByUntouched() {
        val root = window()
        val edges = Edges(root)
        val elsewhere = JPanel()
        edges.offer(elsewhere, MouseEvent.MOUSE_PRESSED, 0, 0, held = true, button = 1)
        var other: AWTEvent? = null
        val focus = FocusEvent(root, FocusEvent.FOCUS_GAINED)
        edges.filter.offer(focus) { other = it }
        assertEquals(listOf<Pair<Component, Int>>(elsewhere to MouseEvent.MOUSE_PRESSED), edges.delivered)
        assertSame(focus, other)
        assertEquals(emptyList(), edges.started)
    }

    // The picture

    private fun draw(root: JPanel, scale: Int = 2): BufferedImage {
        val image = BufferedImage(root.width * scale, root.height * scale, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.scale(scale.toDouble(), scale.toDouble())
        root.paint(g)
        g.dispose()
        return image
    }

    private fun Int.near(other: Int, by: Int = 3): Boolean =
        listOf(16, 8, 0).all { abs(((this shr it) and 0xFF) - ((other shr it) and 0xFF)) <= by }

    /** The app's first screen as it stands below the bar: its background alone, or all of it. */
    private fun below(width: Int, height: Int, content: @Composable () -> Unit): BufferedImage =
        ImageIO.read(ByteArrayInputStream(renderPng(Phone("window", width, height - DesktopTitleBar.HEIGHT), content)))

    /** One surface from the top of the window down: the bar's last row is the screen's first, and no line lies between them. */
    @Test fun theBarIsTheAppsOwnGroundAndGoesOverIntoTheScreenBelowIt() {
        for (width in listOf(430, 1000)) {
            val bar = draw(window(width = width))
            val screen = below(width, 780) { Box(Modifier.fillMaxSize().then(pkScreenBackground())) }
            // The screen's row 0 is the grid's first line.
            val differ = (0 until width * 2).filter { x -> !bar.getRGB(x, DesktopTitleBar.HEIGHT * 2 - 1).near(screen.getRGB(x, 1)) }
            assertEquals(emptyList(), differ, "at $width the bar and the screen part here")
        }
        // Both could be wrong together: it is dark.
        val corner = draw(window()).getRGB(0, 0)
        assertTrue(corner.near(0x07080D, by = 16), "the corner is ${Integer.toHexString(corner)}")
    }

    /** The bar is told the look while the window is open, and is then the light screen's ground. */
    @Test fun theBarGoesOverIntoTheLightScreenToo() = inLook(Look.Light) {
        val root = window()
        bar.dark = false
        val drawn = draw(root)
        val screen = below(430, 780) { Box(Modifier.fillMaxSize().then(pkScreenBackground())) }
        val differ = (0 until 860).filter { x -> !drawn.getRGB(x, DesktopTitleBar.HEIGHT * 2 - 1).near(screen.getRGB(x, 1)) }
        assertEquals(emptyList(), differ, "the bar and the screen part here")
        assertTrue(drawn.getRGB(0, 0).near(0xF4F5F9, by = 16), "the corner is ${Integer.toHexString(drawn.getRGB(0, 0))}")
        // And its buttons are seen on it.
        val close = bar.buttons.last()
        val darkest = (0 until close.width * 2).minOf { x ->
            (0 until DesktopTitleBar.HEIGHT * 2).minOf { y -> (drawn.getRGB(close.x * 2 + x, y) shr 8) and 0xFF }
        }
        assertTrue(darkest < 0x90, "no glyph on the light bar, the darkest green is $darkest")
    }

    @Test fun aButtonLooksDifferentUnderThePointerAndWithTheFocus() {
        val root = window()
        val close = bar.buttons.last()
        fun square() = draw(root).getSubimage(close.x * 2, 0, close.width * 2, close.height * 2).let { shown ->
            (0 until shown.height).flatMap { y -> (0 until shown.width).map { x -> shown.getRGB(x, y) } }
        }
        val resting = square()
        close.model.isRollover = true
        val hovered = square()
        close.model.isRollover = false
        close.showsFocus = true
        val focused = square()
        assertNotEquals(resting, hovered)
        assertNotEquals(resting, focused)
        assertNotEquals(hovered, focused)
    }

    /** Pictures of the bar for a person to look at, when a directory for them is named. */
    @Test fun picturesOfTheBar() {
        val dir = renderDir() ?: return
        fun save(name: String, root: JPanel, scale: Int = 2, height: Int = 120) {
            val image = draw(root, scale)
            ImageIO.write(image.getSubimage(0, 0, image.width, height * scale), "png", File(dir, "title-bar-$name.png"))
        }
        val root = window()
        save("resting", root)
        save("resting-1x", root, scale = 1)
        bar.buttons[1].model.isRollover = true
        save("hover", root)
        bar.buttons[1].model.isRollover = false
        bar.buttons.last().model.isRollover = true
        save("hover-close", root)
        bar.buttons.last().model.isRollover = false
        bar.buttons.first().showsFocus = true
        save("focus", root)
        bar.buttons.first().showsFocus = false
        save("maximized", window(width = 1000, buttons = listOf(TitleBarButton.Minimize, TitleBarButton.Restore, TitleBarButton.Close)))
        bar.isWindowActive = false
        save("inactive", window())
        bar.isWindowActive = true
        ImageIO.write(onADesktop(), "png", File(dir, "title-bar-window.png"))
        bar.dark = false
        save("light", window())
        bar.buttons[1].model.isRollover = true
        save("light-hover", window())
        bar.buttons[1].model.isRollover = false
    }

    /** The whole window as it stands on a desktop, dark on one side and light on the other, with the hairline around it. */
    private fun onADesktop(): BufferedImage {
        val margin = 40
        val line = OwnWindowFrame.BORDER
        val bar = draw(window(width = 430 - 2 * line, height = 780 - 2 * line))
        val screen = below(430 - 2 * line, 780 - 2 * line) { BoardFixture.Home(BoardFixture.Scene(connected = true)) }
        val picture = BufferedImage((430 + 2 * margin) * 2, (780 + 2 * margin) * 2, BufferedImage.TYPE_INT_RGB)
        val g = picture.createGraphics()
        g.color = Color(0x10, 0x10, 0x12)
        g.fillRect(0, 0, picture.width, picture.height)
        g.color = Color(0xD8, 0xDC, 0xE4)
        g.fillRect(picture.width / 2, 0, picture.width / 2, picture.height)
        g.color = Color(OlcboxDarkColorScheme.outline.toArgb())
        g.fillRect(margin * 2, margin * 2, 430 * 2, 780 * 2)
        g.drawImage(bar, (margin + line) * 2, (margin + line) * 2, null)
        g.drawImage(screen, (margin + line) * 2, (margin + line + DesktopTitleBar.HEIGHT) * 2, null)
        g.dispose()
        return picture
    }
}
