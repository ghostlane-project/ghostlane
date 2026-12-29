package org.olcbox.app.ui.theme

import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The choice of a look: what it is until made, where it is kept, who hears of it. */
class LookTest {
    private val directory = createTempDirectory("look")

    @AfterTest fun restore() {
        AppLook.use(systemLookStore())
        directory.toFile().deleteRecursively()
    }

    private fun file() = FileLookStore { directory.resolve("deeper").resolve("look") }

    @Test fun itIsDarkUntilAPersonChooses() {
        AppLook.use(file())
        assertEquals(Look.Dark, AppLook.choice)
    }

    @Test fun whatIsChosenIsThereAtTheNextStart() {
        for (look in listOf(Look.Light, Look.System, Look.Dark)) {
            AppLook.use(file())
            AppLook.choose(look)
            assertEquals(look.stored, Files.readString(directory.resolve("deeper").resolve("look")))
            AppLook.use(MemoryLookStore())
            AppLook.use(file())
            assertEquals(look, AppLook.choice)
        }
    }

    @Test fun aWordNobodyKnowsIsDark() {
        AppLook.use(MemoryLookStore("sepia"))
        assertEquals(Look.Dark, AppLook.choice)
    }

    @Test fun aStoreThatFailsStopsNothing() {
        AppLook.use(object : LookStore {
            override fun read(): String = error("no disk")
            override fun write(value: String) = error("no disk")
        })
        assertEquals(Look.Dark, AppLook.choice)
        AppLook.choose(Look.Light)
        assertEquals(Look.Light, AppLook.choice, "the choice holds until the app is closed")
    }

    @Test fun aWatcherHearsTheChoiceAndEachChange() {
        AppLook.use(MemoryLookStore())
        val heard = mutableListOf<Look>()
        val stop = AppLook.watch { heard += it }
        AppLook.choose(Look.Light)
        AppLook.choose(Look.Light)
        stop()
        AppLook.choose(Look.System)
        assertEquals(listOf(Look.Dark, Look.Light), heard)
    }

    @Test fun onlyTheChoiceToFollowTheSystemAsksIt() {
        assertTrue(Look.Dark.isDark(systemDark = false))
        assertFalse(Look.Light.isDark(systemDark = true))
        assertTrue(Look.System.isDark(systemDark = true))
        assertFalse(Look.System.isDark(systemDark = false))
    }
}
