package org.olcbox.app.desktop

import java.awt.Component
import java.awt.Window

/** Brings the open window to the front: a link, the tray and a second start do. */
object WindowRaise {

    fun bringForward(window: Window) {
        // Asked before the window comes forward: what had the keyboard last, or
        // would be given it first.
        val had = window.mostRecentFocusOwner
        window.toFront()
        keyboardTo(window, had).requestFocus()
    }

    /**
     * Who is given the keyboard. The window itself is the wrong one: a key
     * typed then reaches nothing in it, and on Linux, where the frame is the
     * app's own, Tab goes round the buttons of the bar and never comes to a
     * question that is open. It is asked only while nothing in it can take keys.
     */
    internal fun keyboardTo(window: Component, had: Component?): Component = had ?: window
}
