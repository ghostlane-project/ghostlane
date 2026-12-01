package org.olcbox.app.vpn

import android.content.Context

/**
 * "Control from other apps": whether a broadcast from an automation app may
 * connect and disconnect the tunnel. Off until the user turns it on.
 *
 * Its own small SharedPreferences file and not the DataStore of the other
 * settings, because the receiver has to read it on the spot, without a
 * coroutine, and answer a broadcast within its few seconds.
 */
class AutomationSettings(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    fun isEnabled(): Boolean = preferences.getBoolean(KEY_ENABLED, false)

    fun setEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    companion object {
        const val PREFERENCES_NAME = "olcbox_automation_settings"
        const val KEY_ENABLED = "control_from_other_apps"
    }
}
