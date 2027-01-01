package org.olcbox.app.ui.navigation

sealed interface AppScreen {
    data object Home : AppScreen
    data class LocationSettings(val locationId: String?) : AppScreen
    /** "What goes where" of the list at an address. */
    data class Sites(val address: String) : AppScreen
    /** "Your sites" of the list; Back from it goes to [Sites] where it was opened from there. */
    data class OwnSites(val address: String, val fromSites: Boolean = false) : AppScreen
}