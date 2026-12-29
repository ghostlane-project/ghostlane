package org.olcbox.app

import android.app.Application
import android.content.Context
import org.olcbox.app.net.AndroidRequestNames
import org.olcbox.app.ui.theme.AndroidLookStore
import org.olcbox.app.ui.theme.AppLook
import org.olcbox.app.vpn.service.ExternalModuleHost

class App : Application() {
    companion object {
        lateinit var appContext: Context
    }

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        // Before any activity: the first frame is already in the chosen look.
        AppLook.use(AndroidLookStore(this))
        AndroidRequestNames.install(this)
        // The service runs in this process: the build's external module, when the package
        // carries one, is known to the app before any screen or service asks about a provider.
        ExternalModuleHost.install()
    }
}
