package org.olcbox.app.ui.components

import org.olcbox.app.ui.theme.LocalPkPalette
import org.olcbox.app.ui.features.home.components.PkSheetButton
import multiplatform_app.sharedui.generated.resources.version_named
import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.action_download
import multiplatform_app.sharedui.generated.resources.action_later
import multiplatform_app.sharedui.generated.resources.update_available
import multiplatform_app.sharedui.generated.resources.update_size_unknown
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.olcbox.app.ui.components.kit.pkTvFocus
import org.olcbox.app.ui.components.kit.PK_COLUMN_WIDTH
import org.olcbox.app.ui.components.kit.PkEvenRow
import org.olcbox.app.update.AppUpdateInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApplicationUpdateOfferSheet(
    info: AppUpdateInfo,
    downloadProgress: Float?,
    onLater: () -> Unit,
    onDownload: () -> Unit,
    /** Why the download did not happen, said where the person pressed for it. */
    problem: String? = null
) {
    // rememberModalBottomSheetState is deprecated in favour of
    // rememberBottomSheetState, which is itself alpha in the material3 this
    // project pins. Suppressed rather than migrated: swapping a sheet API
    // blind, mid-release, on a build nobody here can compile is a worse
    // trade than a warning. Migrate all four together, deliberately.
    @Suppress("DEPRECATION")
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onLater,
        sheetState = sheetState,
        sheetMaxWidth = PK_COLUMN_WIDTH,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(Res.string.update_available),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(Res.string.version_named, info.version),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = info.asset.name,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = info.asset.sizeBytes?.formatBytes() ?: stringResource(Res.string.update_size_unknown),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                    if (downloadProgress != null) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { downloadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = LocalPkPalette.current.accent
                        )
                    }
                }
            }

            if (problem != null) {
                Text(
                    text = problem,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }

            PkEvenRow(gap = 12.dp) {
                PkSheetButton(
                    label = stringResource(Res.string.action_later),
                    onClick = onLater,
                    modifier = Modifier.pkTvFocus(),
                    enabled = downloadProgress == null
                )
                PkSheetButton(
                    label = stringResource(Res.string.action_download),
                    onClick = onDownload,
                    modifier = Modifier.pkTvFocus(),
                    primary = downloadProgress == null,
                    enabled = downloadProgress == null
                )
            }
        }
    }
}

private fun Long.formatBytes(): String {
    val mb = this.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        "${(mb * 10).toInt() / 10.0} MB"
    } else {
        "${this / 1024L} KB"
    }
}
