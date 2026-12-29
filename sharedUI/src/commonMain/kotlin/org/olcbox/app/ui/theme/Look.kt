package org.olcbox.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The look a person picks in the settings: how the app is lit. */
enum class Look(
    /** The word it is kept under. */
    val stored: String
) {
    Dark("dark"),
    Light("light"),
    System("system");

    /** Whether this look draws on the dark ground, [systemDark] being what the system asks for. */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        Dark -> true
        Light -> false
        System -> systemDark
    }

    companion object {
        /** Anything that is not one of the three words is the look everyone started with. */
        fun of(stored: String?): Look = entries.firstOrNull { it.stored == stored } ?: Dark
    }
}

/**
 * Where the choice is kept: each system's own place for a small thing that is
 * read before the first frame. Either call may throw; [AppLook] takes that.
 */
interface LookStore {
    fun read(): String?

    fun write(value: String)
}

/** The store of this system. On Android it needs a context and is handed in at start instead. */
internal expect fun systemLookStore(): LookStore

/**
 * The one look of the whole process.
 *
 * [choice] is Compose state, so what draws with it is drawn again when it
 * changes. A part that is not composed (a window of the system's, the status
 * bar of another toolkit) reads [choice] and asks [watch] to be told.
 */
object AppLook {
    private var store: LookStore = systemLookStore()
    private val watchers = mutableListOf<(Look) -> Unit>()

    /** Read at once, not from a flow: the first frame is already in the chosen look. */
    var choice: Look by mutableStateOf(stored())
        private set

    fun choose(look: Look) {
        // Kept for the next start; a store that cannot be written does not stop this one.
        runCatching { store.write(look.stored) }
        take(look)
    }

    /** Hands in the store and takes what it holds. Android does this as the process starts. */
    fun use(store: LookStore) {
        this.store = store
        take(stored())
    }

    /**
     * Calls [watcher] with the choice now and again at each change, on the thread
     * that changed it, until what is returned is called.
     */
    fun watch(watcher: (Look) -> Unit): () -> Unit {
        watchers += watcher
        watcher(choice)
        return { watchers -= watcher }
    }

    private fun stored(): Look = Look.of(runCatching { store.read() }.getOrNull())

    private fun take(look: Look) {
        if (look == choice) return
        choice = look
        watchers.toList().forEach { it(look) }
    }
}

/** Whether the app is on its dark ground now: the choice, and the system where the choice is to follow it. */
@Composable
fun lookIsDark(): Boolean = AppLook.choice.isDark(systemDark = systemIsDark())
