package org.olcbox.app.update

import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.update_allow_install
import multiplatform_app.sharedui.generated.resources.update_installing
import multiplatform_app.sharedui.generated.resources.update_not_this_app
import org.jetbrains.compose.resources.getString
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.olcbox.app.data.datasource.withProxyAuthentication
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.security.MessageDigest

class AndroidUpdateInstaller(
    context: Context,
    private val proxyProvider: () -> SubscriptionFetchProxy? = { null }
) {
    private val appContext = context.applicationContext

    fun canRequestPackageInstalls(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                appContext.packageManager.canRequestPackageInstalls()
    }

    fun unknownSourcesSettingsIntent(): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun openUnknownSourcesSettings(): Result<Unit> = runCatching {
        appContext.startActivity(unknownSourcesSettingsIntent())
    }

    suspend fun downloadAndOpen(
        asset: AppUpdateAsset,
        onProgress: (Float) -> Unit = {}
    ): Result<String> {
        return runCatching {
            if (!canRequestPackageInstalls()) {
                openUnknownSourcesSettings().getOrThrow()
                return@runCatching getString(Res.string.update_allow_install)
            }

            val file = download(asset, onProgress).getOrThrow()
            val installIntent = installIntent(file)
            try {
                appContext.startActivity(installIntent)
            } catch (error: ActivityNotFoundException) {
                val uri = uriFor(file)
                appContext.startActivity(
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, mimeType(file.name))
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                )
            }
            getString(Res.string.update_installing, asset.name)
        }
    }

    fun installIntent(file: File): Intent {
        return installIntent(uriFor(file), file.name)
    }

    fun relaunchIntent(): Intent? {
        return appContext.packageManager
            .getLaunchIntentForPackage(appContext.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    private fun installIntent(uri: Uri, name: String): Intent {
        return Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            setDataAndType(uri, mimeType(name))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun uriFor(file: File): Uri {
        return FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file
        )
    }

    suspend fun download(asset: AppUpdateAsset, onProgress: (Float) -> Unit): Result<File> = runCatching {
        val proxy = proxyProvider()
        withProxyAuthentication(proxy) {
            downloadFile(asset, onProgress, proxy)
        }
    }

    private suspend fun downloadFile(
        asset: AppUpdateAsset,
        onProgress: (Float) -> Unit,
        proxy: SubscriptionFetchProxy?
    ): File = withContext(Dispatchers.IO) {
        val directory = File(appContext.cacheDir, "updates").apply {
            mkdirs()
        }
        val fileName = ReleaseFiles.safeFileName(asset.name, listOf(".apk"))
            ?: throw UpdateRefused(getString(Res.string.update_not_this_app), forPeople = true)
        val target = File(directory, fileName)
        val connection = openReleaseFile(asset.downloadUrl) { url ->
            if (proxy == null) {
                url.openConnection()
            } else {
                url.openConnection(Proxy(Proxy.Type.SOCKS, InetSocketAddress(proxy.host, proxy.port)))
            } as HttpURLConnection
        }
        val total = connection.contentLengthLong.takeIf { it > 0L } ?: asset.sizeBytes ?: -1L
        // A half file and a refused one are removed: nothing else opens them.
        var accepted = false
        try {
            var reported = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    copyCapped(input, output, ReleaseFiles.MAX_ASSET_BYTES) { copied ->
                        if (total > 0L && copied - reported >= total / 100) {
                            reported = copied
                            val progress = (copied.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
                            reportProgress(progress, onProgress)
                        }
                    }
                }
            }
            if (refusal(target) != null) throw UpdateRefused(getString(Res.string.update_not_this_app), forPeople = true)
            accepted = true
        } finally {
            connection.disconnect()
            if (!accepted) target.delete()
        }
        reportProgress(1f, onProgress)
        target
    }

    /**
     * Android refuses another signer for the same package and an older version
     * itself, and asks the person to install anything else. So the file is read
     * first: only a build of this app reaches the installer.
     */
    private fun refusal(file: File): ApkRefusal? {
        // Some versions of Android read no signing certificates from a file the
        // newer way, so the older one is asked next; both sides the same way.
        @Suppress("DEPRECATION")
        val ways = listOfNotNull(
            PackageManager.GET_SIGNING_CERTIFICATES.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.P },
            PackageManager.GET_SIGNATURES
        )
        var last: ApkRefusal? = ApkRefusal.Unreadable
        for (way in ways) {
            val packages = appContext.packageManager
            val offered = identity(packages.getPackageArchiveInfo(file.absolutePath, way), way, withHistory = true)
            val installed = identity(packages.getPackageInfo(appContext.packageName, way), way, withHistory = false)
            last = apkRefusal(installed, offered)
            if (offered?.signers?.isNotEmpty() == true) return last
        }
        return last
    }

    @Suppress("DEPRECATION")
    private fun identity(info: PackageInfo?, way: Int, withHistory: Boolean): ApkIdentity? {
        info ?: return null
        val certificates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && way == PackageManager.GET_SIGNING_CERTIFICATES) {
            // A file that moved to a new key names the old one in its history;
            // the installed app is what it is signed with now.
            info.signingInfo?.let {
                if (withHistory && !it.hasMultipleSigners()) it.signingCertificateHistory else it.apkContentsSigners
            }
        } else {
            info.signatures
        }
        val signers = certificates.orEmpty()
            .map { certificate ->
                MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray()).joinToString("") { "%02x".format(it) }
            }
        val version = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        return ApkIdentity(info.packageName, version, signers.toSet())
    }

    private suspend fun reportProgress(progress: Float, onProgress: (Float) -> Unit) {
        withContext(Dispatchers.Main.immediate) {
            onProgress(progress)
        }
    }

    private fun mimeType(name: String): String {
        return when {
            name.endsWith(".apk", ignoreCase = true) -> "application/vnd.android.package-archive"
            else -> "application/octet-stream"
        }
    }
}
