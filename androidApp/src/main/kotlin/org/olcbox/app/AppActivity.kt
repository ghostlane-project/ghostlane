package org.olcbox.app

import org.olcbox.app.vpn.ownRequestWay
import org.olcbox.app.ui.tv.TelevisionAware
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.MutableStateFlow
import org.olcbox.app.data.datasource.AndroidLocations
import org.olcbox.app.data.exporter.AndroidLogExporter
import org.olcbox.app.data.importer.AndroidConfigImporter
import org.olcbox.app.data.sets.AndroidProviderSets
import org.olcbox.app.ui.activities.AndroidMainScreen
import org.olcbox.app.ui.features.home.HomeScreenViewModel
import org.olcbox.app.ui.features.locations.LocationViewModel
import org.olcbox.app.ui.theme.AppLook
import org.olcbox.app.ui.theme.AppTheme
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.dressForLook
import org.olcbox.app.update.AppUpdateService
import org.olcbox.app.vpn.AndroidVpnManager
import org.olcbox.app.vpn.LaunchLink

class AppActivity : ComponentActivity() {

    // The import link or shared text the system handed us, until the screen takes
    // it. Launch mode is singleTask, so what arrives while running comes through
    // onNewIntent.
    private val pendingImportLink = MutableStateFlow<String?>(null)
    private val pendingSharedText = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val vpnManager = AndroidVpnManager(this)
        // The process's one repository: the VPN service writes through it too.
        val locationsRepository = AndroidLocations.repository(this)
        val configImporter = AndroidConfigImporter(this)
        val logExporter = AndroidLogExporter(this)
        // Null where the store owns updates (the `play` flavor): the screen then
        // neither polls the release feed nor shows the Updates section, and the
        // manifest of that flavor carries no REQUEST_INSTALL_PACKAGES to use.
        val updateService = if (resources.getBoolean(R.bool.store_self_update)) {
            AppUpdateService()
        } else {
            null
        }

        // False in the `play` flavor: a seller's block under its list keeps its
        // words and has no button there (src/main/res/values/store.xml).
        val sellerButtons = resources.getBoolean(R.bool.store_seller_buttons)

        val viewModel = HomeScreenViewModel(
            vpnManager = vpnManager,
            locationsRepository = locationsRepository,
            configImporter = configImporter,
            logExporter = logExporter,
            providerSets = AndroidProviderSets.keeper(applicationContext),
            listSets = AndroidProviderSets.listSets(applicationContext)
        )
        val locationViewModel = LocationViewModel(
            locationsRepository = locationsRepository,
            ownRequestWay = { vpnManager.ownRequestWay() }
        )

        // The bars and the window in the chosen look; the theme keeps them so.
        dressForLook()
        setContent {
            val look = AppLook.choice
            LaunchedEffect(look) { dressNextStart(look) }
            AppTheme {
                TelevisionAware {
                    AndroidMainScreen(
                        viewModel = viewModel,
                        locationViewModel = locationViewModel,
                        vpnManager = vpnManager,
                        appUpdateService = updateService,
                        pendingImportLink = pendingImportLink,
                        pendingSharedText = pendingSharedText,
                        sellerButtons = sellerButtons
                    )
                }
            }
        }
        val fresh = LaunchLink.isFresh(
            restored = savedInstanceState != null,
            fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        )
        if (fresh) takeImport(intent)
    }

    /**
     * The splash of the next start is drawn by the system before any code of
     * ours runs, so it is told now. Older Androids have no way to be told.
     */
    private fun dressNextStart(look: Look) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        splashScreen.setSplashScreenTheme(
            when (look) {
                Look.Dark -> R.style.Theme_Ghostlane
                Look.Light -> R.style.Theme_Ghostlane_Light
                Look.System -> R.style.Theme_Ghostlane_System
            }
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeImport(intent)
    }

    /** Takes what [intent] asks to add, once: the intent is left without it. */
    private fun takeImport(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { pendingSharedText.value = it.toString() }
        } else {
            intent.dataString?.let { pendingImportLink.value = it }
        }
        setIntent(Intent(intent).setData(null).apply { removeExtra(Intent.EXTRA_TEXT) })
    }
}
