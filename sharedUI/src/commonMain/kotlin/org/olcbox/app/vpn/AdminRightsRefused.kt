package org.olcbox.app.vpn

/**
 * What a desktop says when the person answered No to the system's question for
 * administrator rights. Saying no to a question nobody announced is an ordinary
 * thing to do, so it gets one sentence of its own and never the system's words,
 * which go to the log.
 *
 * Fixed English sentences, like the others the screen translates (`Notices`).
 * Windows has a proxy mode to fall back on; Linux has none, so its sentence
 * does not offer one.
 */
internal const val ADMIN_RIGHTS_REFUSED =
    "Ghostlane needs administrator rights to protect the whole computer. Press Connect and allow it, " +
        "or switch to Proxy in Settings, which needs none."

/** [ADMIN_RIGHTS_REFUSED] where there is no proxy mode (Linux). */
internal const val ADMIN_RIGHTS_REFUSED_NO_PROXY =
    "Ghostlane needs administrator rights to protect the whole computer. Press Connect and allow it."

/** Said while Linux is about to ask for the password, so that the question does not come unannounced. */
internal const val ADMIN_PASSWORD_AHEAD =
    "Your system will ask for your password. Ghostlane needs it to turn the VPN on."

/**
 * The person refused. [said] is what the system answered, for the log; the
 * message is one of the two sentences above, for the screen.
 */
internal class AdminRightsRefused(sentence: String, val said: String) : Exception(sentence)

/**
 * Whether this status is a refusal. Nothing may answer it by trying another
 * server: each try would put the same question to the person again.
 */
internal fun VpnStatus.isAdminRefusal(): Boolean =
    this is VpnStatus.Error && (message == ADMIN_RIGHTS_REFUSED || message == ADMIN_RIGHTS_REFUSED_NO_PROXY)
