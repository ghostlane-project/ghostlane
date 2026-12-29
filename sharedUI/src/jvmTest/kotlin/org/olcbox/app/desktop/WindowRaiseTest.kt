package org.olcbox.app.desktop

import java.io.File
import javax.swing.JButton
import javax.swing.JPanel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Who has the keyboard after a link, the tray or a second start brought the window forward. */
class WindowRaiseTest {

    @Test fun theKeyboardGoesBackToWhatHadItAndToTheWindowOnlyWhenNothingDid() {
        val window = JPanel()
        val content = JButton()
        assertSame(content, WindowRaise.keyboardTo(window, content))
        assertSame(window, WindowRaise.keyboardTo(window, null))
    }

    /** A window cannot be made here without a screen; scripts/link-click/linux.sh answers the question in a real one. */
    @Test fun theAppNeverGivesTheKeyboardToTheWindowItself() {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "desktopApp/src/main/kotlin/main.kt") }.first { it.isFile }.readText()
        assertFalse("window.requestFocus()" in main)
        assertTrue("WindowRaise.bringForward(window)" in main)
    }
}
