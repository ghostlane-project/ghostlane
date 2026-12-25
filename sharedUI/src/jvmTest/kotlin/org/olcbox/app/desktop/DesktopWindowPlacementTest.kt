package org.olcbox.app.desktop

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopWindowPlacementTest {

    private fun open(saved: DesktopBounds?, vararg screens: DesktopBounds): DesktopBounds =
        DesktopWindowPlacement.opening(saved, screens.toList(), screens.first())

    private val large = DesktopBounds(0, 0, 1920, 1040)

    /** 1366x768 and 1920x1080 at 150 %, each less its taskbar. */
    private val small = listOf(DesktopBounds(0, 0, 1366, 720), DesktopBounds(0, 0, 1280, 672))

    @Test fun theWindowOpensAtItsOwnSizeInTheMiddleOfALargeScreen() {
        assertEquals(DesktopBounds(745, 130, 430, 780), open(null, large))
    }

    @Test fun onALaptopItIsNeverTallerThanWhatTheTaskbarLeaves() {
        for (screen in small) {
            val window = open(null, screen)
            assertTrue(window.y >= screen.y && window.bottom <= screen.bottom, "$window on $screen")
            assertEquals(screen.height - 16, window.height)
            assertEquals(430, window.width)
        }
    }

    @Test fun onAScreenLowerThanTheLeastItFillsIt() {
        val tiny = DesktopBounds(0, 0, 800, 440)
        val window = open(null, tiny)
        assertEquals(440, window.height)
        assertEquals(440, DesktopWindowPlacement.minimumSize(tiny).height)
        assertEquals(480, DesktopWindowPlacement.minimumSize(large).height)
    }

    @Test fun itComesBackWhereItWasLeft() {
        val left = DesktopBounds(100, 50, 500, 700)
        assertEquals(left, open(left, large))
    }

    @Test fun aPlaceOnAScreenThatIsGoneIsNotUsedButItsSizeIs() {
        val onTheOtherScreen = DesktopBounds(2500, 100, 500, 700)
        assertEquals(DesktopBounds(710, 170, 500, 700), open(onTheOtherScreen, large))
        // With that screen there, it goes back to it.
        assertEquals(onTheOtherScreen, open(onTheOtherScreen, large, DesktopBounds(1920, 0, 1920, 1040)))
    }

    @Test fun aWindowWhoseTitleBarCannotBeReachedIsCentred() {
        for (lost in listOf(DesktopBounds(100, -200, 430, 780), DesktopBounds(1900, 100, 430, 780))) {
            assertEquals(745, open(lost, large).x, "$lost")
        }
    }

    @Test fun aSavedSizeTooTallForThisScreenIsShortenedAndMovedUpIntoIt() {
        val window = open(DesktopBounds(20, 300, 430, 900), small.first())
        assertEquals(704, window.height)
        assertEquals(16, window.y)
        assertEquals(20, window.x)
    }

    @Test fun theStoreKeepsFourNumbersAndShrugsOffAnythingElse() {
        withTempDir { dir ->
            val store = WindowBoundsStore(dir.resolve("window_bounds"))
            assertNull(store.load())
            store.save(DesktopBounds(-8, 3, 430, 780))
            assertEquals(DesktopBounds(-8, 3, 430, 780), store.load())
            for (broken in listOf("", "1 2 3", "1 2 0 4", "a b c d", "1 2 3 4 5")) {
                Files.writeString(dir.resolve("window_bounds"), broken)
                assertNull(store.load(), broken)
            }
        }
    }
}
