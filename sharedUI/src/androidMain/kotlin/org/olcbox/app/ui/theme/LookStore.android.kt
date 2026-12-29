package org.olcbox.app.ui.theme

import android.content.Context

/** The look in preferences of its own, which are read on the spot, before anything is drawn. */
class AndroidLookStore(context: Context) : LookStore {
    private val preferences = context.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    override fun read(): String? = preferences.getString(KEY, null)

    override fun write(value: String) {
        preferences.edit().putString(KEY, value).apply()
    }

    private companion object {
        const val KEY = "look"
    }
}

/** Nothing until the process hands in an [AndroidLookStore], which it does as it starts. */
internal actual fun systemLookStore(): LookStore = object : LookStore {
    override fun read(): String? = null

    override fun write(value: String) = Unit
}
