package org.olcbox.app.ui.components.kit

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.olcbox.app.ui.theme.LocalPkPalette

/**
 * The one mark for what the mouse is over, what the Tab key or a remote's arrows
 * are on, and what is being pressed.
 *
 * The theme hands it to everything that can be pressed. A part that is not a
 * rounded square passes its own [shape], so that the mark follows its edge
 * instead of being cut at it.
 */
fun pkHighlight(shape: Shape = PK_HIGHLIGHT_SHAPE): IndicationNodeFactory = PkHighlight(shape)

private val PK_HIGHLIGHT_SHAPE = RoundedCornerShape(12.dp)

/** The dark line inside a focus ring, the same in both looks: it is for the lime button. */
internal val PK_FOCUS_INNER = Color(0xFF07080D)

private data class PkHighlight(private val shape: Shape) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PkHighlightNode(interactionSource, shape)
}

private class PkHighlightNode(
    private val interactionSource: InteractionSource,
    private val shape: Shape
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private var focused = false
    private var hovered = false
    private var pressed = false

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> focused = true
                    is FocusInteraction.Unfocus -> focused = false
                    is HoverInteraction.Enter -> hovered = true
                    is HoverInteraction.Exit -> hovered = false
                    is PressInteraction.Press -> pressed = true
                    is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
                    else -> return@collect
                }
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (!focused && !hovered && !pressed) return
        val accent = currentValueOf(LocalPkPalette).accent
        // The colour of the words on it: light on the dark ground, and dark on a
        // lime button (PkInkedBox), where a light veil is not seen.
        val ink = currentValueOf(LocalContentColor)
        when {
            pressed -> fill(ink.copy(alpha = 0.18f))
            hovered -> fill(ink.copy(alpha = 0.09f))
        }
        if (focused) {
            fill(accent.copy(alpha = 0.10f))
            // Thick enough for a television across a room. The dark line inside
            // it is for the lime button, where a lime ring alone is not there.
            val ring = 3.dp.toPx()
            line(accent, width = ring, from = 0f)
            line(PK_FOCUS_INNER, width = 2.dp.toPx(), from = ring)
        }
    }

    private fun DrawScope.fill(color: Color) {
        drawOutline(shape.createOutline(size, layoutDirection, this), color)
    }

    /** A line [width] wide whose outer edge is [from] inside the part's own edge. */
    private fun DrawScope.line(color: Color, width: Float, from: Float) {
        inset(from + width / 2) {
            drawOutline(shape.createOutline(size, layoutDirection, this), color, style = Stroke(width))
        }
    }
}
