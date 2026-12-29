package org.olcbox.app.ui.theme

import platform.Foundation.NSUserDefaults

private const val KEY = "look"

private object DefaultsLookStore : LookStore {
    override fun read(): String? = NSUserDefaults.standardUserDefaults.stringForKey(KEY)

    override fun write(value: String) {
        NSUserDefaults.standardUserDefaults.setObject(value, KEY)
    }
}

internal actual fun systemLookStore(): LookStore = DefaultsLookStore
