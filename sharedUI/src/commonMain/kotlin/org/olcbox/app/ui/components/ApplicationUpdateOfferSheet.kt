package org.olcbox.app.ui.components

import multiplatform_app.sharedui.generated.resources.version_named
import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.action_download
import multiplatform_app.sharedui.generated.resources.action_hide
import multiplatform_app.sharedui.generated.resources.action_later
import multiplatform_app.sharedui.generated.resources.update_available
import multiplatform_app.sharedui.generated.resources.update_downloading_percent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.olcbox.app.ui.components.kit.PkBottomSheet
import org.olcbox.app.ui.components.kit.PkEvenRow
import org.olcbox.app.ui.components.kit.pkTvFocus
import org.olcbox.app.ui.features.home.components.PkSheetButton
import org.olcbox.app.ui.theme.LocalPkPalette
import org.olcbox.app.update.AppUpdateInfo

/**
 * A newer version, and what to do about it. The file's name is not said: it means
 * nothing to the person who is asked, and the version and the size do.
 *
 * While it downloads the one button hides the sheet and the download goes on, so
 * that a slow line does not hold the app behind a sheet with dead buttons.
 */
@Composable
fun ApplicationUpdateOfferSheet(
    info: AppUpdateInfo,
    downloadProgress: Float?,
    onLater: () -> Unit,
    onDownload: () -> Unit,
    /** Why the download did not happen, said where the person pressed for it. */
    problem: String? = null
) {
    PkBottomSheet(
        title = stringResource(Res.string.update_available),
        subtitle = null,
        onDismiss = onLater
    ) {
        ApplicationUpdateOfferBody(info, downloadProgress, onLater, onDownload, problem)
    }
}

/** The sheet's contents, separately so a test can render them. */
@Composable
internal fun ApplicationUpdateOfferBody(
    info: AppUpdateInfo,
    downloadProgress: Float?,
    onLater: () -> Unit,
    onDownload: () -> Unit,
    problem: String? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val version = stringResource(Res.string.version_named, info.version)
            Text(
                text = listOfNotNull(version, info.asset.sizeBytes?.formatBytes()).joinToString(" · "),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (downloadProgress != null) {
                val done = downloadProgress.coerceIn(0f, 1f)
                Text(
                    text = stringResource(Res.string.update_downloading_percent, (done * 100).toInt()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LinearProgressIndicator(
                    progress = { done },
                    color = LocalPkPalette.current.accent,
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (problem != null) {
                Text(
                    text = problem,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        if (downloadProgress == null) {
            PkEvenRow(gap = 9.dp) {
                PkSheetButton(
                    label = stringResource(Res.string.action_later),
                    onClick = onLater,
                    modifier = Modifier.pkTvFocus()
                )
                PkSheetButton(
                    label = stringResource(Res.string.action_download),
                    onClick = onDownload,
                    primary = true,
                    modifier = Modifier.pkTvFocus()
                )
            }
        } else {
            PkSheetButton(
                label = stringResource(Res.string.action_hide),
                onClick = onLater,
                modifier = Modifier.pkTvFocus()
            )
        }
    }
}

private fun Long.formatBytes(): String {
    val mb = this / (1024.0 * 1024.0)
    return if (mb >= 1.0) "${(mb + 0.5).toInt()} MB" else "${this / 1024L} KB"
}
