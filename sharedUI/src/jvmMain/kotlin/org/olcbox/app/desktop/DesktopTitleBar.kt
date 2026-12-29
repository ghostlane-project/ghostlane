package org.olcbox.app.desktop

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import org.olcbox.app.ui.theme.lookColorScheme
import org.olcbox.app.ui.theme.lookPalette
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.FocusTraversalPolicy
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.event.ActionEvent
import java.awt.event.FocusEvent
import java.awt.event.FocusListener
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import javax.accessibility.Accessible
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.plaf.basic.BasicButtonUI

/**
 * The title bar the app draws where the system would draw one in its own
 * colours: the app's ground with the glow of its screens, in the look the app
 * is in ([dark]), and the window's
 * buttons on the right in the kit's shapes. No title, as on a Mac: the brand is
 * the first thing below it.
 *
 * It is a component beside the Compose content and not a part of it. In the
 * content a sheet, a dialog or a menu is laid over everything and takes every
 * press outside itself, and a window that cannot be moved or closed while a
 * sheet is open reads as one that hangs.
 */
internal class DesktopTitleBar(private val listener: Listener) : JComponent(), Accessible {

    interface Listener {
        fun onButton(button: TitleBarButton)
        fun onBar(action: BarAction, event: MouseEvent)
    }

    /** From left to right. */
    var buttons: List<Button> = emptyList()
        private set

    /** A window the keyboard is not in is quieter, as the system's own frames are. */
    var isWindowActive: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    /** The look of the bar, which is the app's. Its buttons are drawn again with it. */
    var dark: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    private val colors: Colors get() = if (dark) DARK else LIGHT

    private var names: Map<TitleBarButton, String> = emptyMap()

    init {
        preferredSize = Dimension(0, HEIGHT)
        isOpaque = true
        // The window's own buffer is off (Compose draws in its own surface), and
        // without one a button would flicker through the ground behind it.
        isDoubleBuffered = true
        val gesture = TitleBarGesture()
        val mouse = object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1) say(gesture.pressed(event.x, event.y, event.clickCount), event)
            }

            override fun mouseDragged(event: MouseEvent) = say(gesture.dragged(event.x, event.y), event)

            override fun mouseReleased(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1) gesture.released()
            }

            private fun say(action: BarAction, event: MouseEvent) {
                if (action != BarAction.None) listener.onBar(action, event)
            }
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
    }

    /** Shows [kinds]. A button already there stays, and with it its press and its focus. */
    fun show(kinds: List<TitleBarButton>) {
        if (buttons.map { it.kind } == kinds) return
        val before = buttons
        buttons = kinds.map { kind ->
            (before.firstOrNull { it.place == kind.place } ?: Button(kind)).also { it.kind = kind }
        }
        before.filter { it !in buttons }.forEach { remove(it) }
        buttons.filter { it.parent == null }.forEach { add(it) }
        nameButtons()
        revalidate()
        repaint()
    }

    /** What a screen reader calls each button, in the user's language. */
    fun name(names: Map<TitleBarButton, String>) {
        if (this.names == names) return
        this.names = names
        nameButtons()
    }

    private fun nameButtons() = buttons.forEach { it.accessibleContext.accessibleName = names[it.kind] ?: it.kind.name }

    /**
     * A bare JComponent is not there for a screen reader, and neither is
     * anything in it: the buttons would have their names and no way to them.
     */
    override fun getAccessibleContext(): AccessibleContext {
        if (accessibleContext == null) accessibleContext = AccessibleBar()
        return accessibleContext
    }

    private inner class AccessibleBar : AccessibleJComponent() {
        override fun getAccessibleRole(): AccessibleRole = AccessibleRole.PANEL
    }

    /** On the right in every language, right to left ones too: the place is the desktop's and not the text's. */
    override fun doLayout() {
        var right = width
        for (button in buttons.asReversed()) {
            // The last one reaches into the corner of the window.
            val wide = if (button === buttons.last()) SLOT + CORNER_GAP else SLOT
            right -= wide
            button.setBounds(right, 0, wide, height)
        }
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        try {
            g.color = colors.ground
            g.fillRect(0, 0, width, height)
            if (width == 0) return
            paintGlow(g)
        } finally {
            g.dispose()
        }
    }

    /**
     * The background of the screens (the kit's `pkScreenBackground`), carried on
     * upwards from the content's first row, so that there is no line where the
     * bar ends and the app begins.
     */
    private fun paintGlow(g: Graphics2D) {
        // From the lit ground to the plain one, both opaque: a tenth of a colour
        // laid over the ground is a few steps of eight bits, and Java rounds each
        // of them on its own, which showed as bands of other hues.
        val around = parent
        val below = if (around == null) 0 else around.height - around.insets.top - around.insets.bottom - height
        g.paint = RadialGradientPaint(
            width / 2f, height - below * 0.1f, width * 0.9f,
            floatArrayOf(0f, 1f),
            arrayOf(colors.glow, colors.ground)
        )
        g.fillRect(0, 0, width, height)
        g.color = colors.grid
        // One pixel of the screen, whatever its scale, as Compose draws it.
        val line = 1.0 / g.transform.scaleX
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        for (x in 0..width step GRID_STEP) g.fill(Rectangle2D.Double(x - line / 2, 0.0, line, height.toDouble()))
    }

    /** One of the window's buttons: a square of the kit that shows itself under the pointer. */
    inner class Button(kind: TitleBarButton) : JButton() {

        var kind: TitleBarButton = kind
            set(value) {
                field = value
                repaint()
            }

        /** Which of the bar's three places the button has; the middle one's two kinds share theirs. */
        val place: Int = kind.place

        /** Whether the ring of the keyboard's focus is drawn. */
        var showsFocus: Boolean = false
            set(value) {
                field = value
                repaint()
            }

        init {
            // Everything is drawn here: the system's look, which Compose installs
            // for the menus, would put its own button behind the glyph.
            isOpaque = false
            isContentAreaFilled = false
            isBorderPainted = false
            isFocusPainted = false
            isRolloverEnabled = true
            // A click leaves the keyboard where it was; Tab comes here.
            isRequestFocusEnabled = false
            for (key in listOf(KeyEvent.VK_ENTER, KeyEvent.VK_SPACE)) getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), PRESS)
            actionMap.put(PRESS, object : AbstractAction() {
                override fun actionPerformed(event: ActionEvent) = doClick(0)
            })
            addActionListener {
                // The window minimises or changes its size under the pointer, and
                // no event says that the pointer is not on the button any more.
                model.isRollover = false
                listener.onButton(this.kind)
            }
            addFocusListener(object : FocusListener {
                override fun focusGained(event: FocusEvent) { showsFocus = true }
                override fun focusLost(event: FocusEvent) { showsFocus = false }
            })
        }

        override fun updateUI() = setUI(BasicButtonUI())

        override fun paintComponent(graphics: Graphics) {
            val g = graphics.create() as Graphics2D
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
                g.translate((SLOT - BUTTON) / 2, (height - BUTTON) / 2)
                val closing = kind == TitleBarButton.Close
                val hovered = model.isRollover
                if (hovered) {
                    val down = model.isPressed && model.isArmed
                    val shape = square(0.5)
                    g.color = when {
                        closing -> colors.danger.withAlpha(if (down) 0.32f else 0.20f)
                        down -> colors.outline
                        else -> colors.raised
                    }
                    g.fill(shape)
                    g.color = if (closing) colors.danger.withAlpha(0.45f) else colors.outline
                    g.stroke = BasicStroke(1f)
                    g.draw(shape)
                }
                if (showsFocus) {
                    g.color = colors.accent
                    g.stroke = BasicStroke(1.5f)
                    g.draw(square(0.75))
                }
                g.color = when {
                    hovered || showsFocus -> colors.text
                    isWindowActive -> colors.textDim
                    else -> colors.textMuted
                }
                g.stroke = BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                paintGlyph(g)
            } finally {
                g.dispose()
            }
        }

        private fun square(inset: Double) =
            RoundRectangle2D.Double(inset, inset, BUTTON - 2 * inset, BUTTON - 2 * inset, 16.0 - 2 * inset, 16.0 - 2 * inset)

        /** In a box of ten in the middle of the square. */
        private fun paintGlyph(g: Graphics2D) {
            val from = (BUTTON - GLYPH) / 2.0
            val to = from + GLYPH
            when (kind) {
                TitleBarButton.Minimize -> g.draw(Line2D.Double(from, BUTTON / 2.0, to, BUTTON / 2.0))
                TitleBarButton.Maximize ->
                    g.draw(RoundRectangle2D.Double(from + 0.5, from + 0.5, GLYPH - 1.0, GLYPH - 1.0, 3.0, 3.0))
                TitleBarButton.Restore -> {
                    // The window in front, and what shows of the one behind it.
                    g.draw(RoundRectangle2D.Double(from, from + 2.5, GLYPH - 2.5, GLYPH - 2.5, 3.0, 3.0))
                    g.draw(Path2D.Double().apply {
                        moveTo(from + 3, from)
                        lineTo(to - 1.5, from)
                        quadTo(to, from, to, from + 1.5)
                        lineTo(to, to - 3)
                    })
                }
                TitleBarButton.Close -> {
                    g.draw(Line2D.Double(from + 0.5, from + 0.5, to - 0.5, to - 0.5))
                    g.draw(Line2D.Double(from + 0.5, to - 0.5, to - 0.5, from + 0.5))
                }
            }
        }
    }

    companion object {
        const val HEIGHT = 38

        /** The square that is drawn; what can be pressed is [SLOT] wide and as high as the bar. */
        const val BUTTON = 28
        private const val SLOT = 34

        /** What the square of the last button keeps from the corner, on top of its slot. */
        private const val CORNER_GAP = 4
        private const val GLYPH = 10
        private const val GRID_STEP = 48
        private const val PRESS = "window-button"

        private val DARK = Colors(dark = true)
        private val LIGHT = Colors(dark = false)

        private fun Color.withAlpha(alpha: Float) = Color(red, green, blue, (alpha * 255).toInt())

        /** Maximize and Restore are one button that changes, and keeps the pointer and the focus it has. */
        private val TitleBarButton.place: Int
            get() = when (this) {
                TitleBarButton.Minimize -> 0
                TitleBarButton.Maximize, TitleBarButton.Restore -> 1
                TitleBarButton.Close -> 2
            }
    }
}

/** The theme's colours of one look, as Swing takes them. */
private class Colors(dark: Boolean) {
    private val scheme = lookColorScheme(dark)
    private val palette = lookPalette(dark)

    val ground = Color(scheme.background.toArgb())
    val glow = Color(scheme.primary.copy(alpha = 0.10f).compositeOver(scheme.background).toArgb())
    val grid = Color(palette.gridLine.toArgb(), true)

    // A card of the light look is white, which on its pale ground is hardly
    // seen under the pointer: there the button is the shade a step under it.
    val raised = Color((if (dark) scheme.surfaceContainerHigh else scheme.surfaceContainerHighest).toArgb())
    val outline = Color(scheme.outline.toArgb())
    val text = Color(scheme.onSurface.toArgb())
    val textDim = Color(palette.textDim.toArgb())
    val textMuted = Color(palette.textMuted.toArgb())
    val accent = Color(palette.accent.toArgb())
    val danger = Color(palette.danger.toArgb())
}

/**
 * Where Tab goes at the ends of the app's content: into the buttons of the bar,
 * through them and back into the content. The content comes first: a window that
 * opens has the keyboard in the app and not on its Close button.
 */
internal class TitleBarFocusOrder(private val buttons: () -> List<Component>) : FocusTraversalPolicy() {

    /** The component that holds the app's content; it is the one that asks where to go from itself. */
    private var content: Component? = null

    override fun getComponentAfter(root: Container?, component: Component?): Component? = beyond(component, buttons())

    override fun getComponentBefore(root: Container?, component: Component?): Component? = beyond(component, buttons().asReversed())

    private fun beyond(component: Component?, row: List<Component>): Component? {
        val at = row.indexOf(component)
        if (at < 0) {
            content = component
            return row.firstOrNull()
        }
        return row.getOrNull(at + 1) ?: content
    }

    override fun getFirstComponent(root: Container?): Component? = null
    override fun getLastComponent(root: Container?): Component? = null
    override fun getDefaultComponent(root: Container?): Component? = null
}
