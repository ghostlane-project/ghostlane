package org.olcbox.app.ui.theme

/** A store that is gone with the test. */
internal class MemoryLookStore(private var held: String? = null) : LookStore {
    override fun read(): String? = held

    override fun write(value: String) {
        held = value
    }
}

/** [block] in [look], whatever this machine has chosen, which is put back after. */
internal fun <T> inLook(look: Look, block: () -> T): T {
    AppLook.use(MemoryLookStore(look.stored))
    try {
        return block()
    } finally {
        AppLook.use(systemLookStore())
    }
}
