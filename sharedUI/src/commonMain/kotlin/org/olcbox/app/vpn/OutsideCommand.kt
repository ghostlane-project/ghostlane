package org.olcbox.app.vpn

/** What Shortcuts, Siri and the Action button of an iPhone can ask of the app. */
enum class OutsideCommand { Connect, Disconnect, Toggle }

/** How a command given outside the app ended. */
sealed interface CommandOutcome {
    data object Connected : CommandOutcome
    data object Disconnected : CommandOutcome

    /** On its way, and not there within the time a command may take: the app goes on with it. */
    data object Connecting : CommandOutcome

    /** Nothing came of it, and why, in a sentence for a person. */
    data class Refused(val reason: String) : CommandOutcome
}
