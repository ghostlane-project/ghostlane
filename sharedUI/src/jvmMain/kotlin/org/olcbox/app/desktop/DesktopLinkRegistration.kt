package org.olcbox.app.desktop

/** Registers this install as the opener of ghostlane:// links, on the systems that need it. */
object DesktopLinkRegistration {

    /**
     * On its own thread, because the registry and the helper programs are slow
     * and a start must not wait on them; a failure only means a link does not
     * open the app, which is how it was before.
     */
    fun registerInBackground() {
        val job: (() -> Unit)? = when (DesktopPaths.os) {
            DesktopOs.Windows -> ({ WindowsLinkRegistration.register() })
            DesktopOs.Linux -> ({ LinuxLinkRegistration.registerFromEnvironment() })
            else -> null
        }
        if (job == null) return
        Thread({ runCatching { job() } }, "link-handler-registration").apply { isDaemon = true }.start()
    }
}
