package org.olcbox.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_back
import multiplatform_app.sharedui.generated.resources.action_open_settings
import multiplatform_app.sharedui.generated.resources.camera_none
import multiplatform_app.sharedui.generated.resources.camera_off
import multiplatform_app.sharedui.generated.resources.camera_or_paste
import multiplatform_app.sharedui.generated.resources.qr_scan_hint
import multiplatform_app.sharedui.generated.resources.qr_scan_title
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.ui.components.kit.PkScreenHeader
import org.olcbox.app.ui.components.kit.pkPageMargins
import org.olcbox.app.ui.features.home.components.PkSheetButton
import org.olcbox.app.ui.theme.LocalPkPalette

/** Why there is no picture to aim with. */
enum class CameraProblem { Refused, Unusable }

/**
 * The Android scanner's page, apart from its camera: [preview] draws the picture.
 * Here rather than beside the activity, so that it can be looked at and tested.
 *
 * With a [problem] the page stays and says what to do. A toast and a closed
 * screen left a button that seemed broken: after a second No Android asks no
 * more, and only its settings can change the answer.
 */
@Composable
fun QrScannerLayout(
    problem: CameraProblem?,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    preview: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .safeDrawingPadding()
            // The header too: the arrow stands in the one column with the rest.
            .pkPageMargins(24.dp)
    ) {
        PkScreenHeader(title = stringResource(Res.string.qr_scan_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (problem == null) {
                // A square as wide as the column, or as tall as the words under
                // it leave of a phone held sideways.
                Surface(
                    modifier = Modifier.weight(1f, fill = false).aspectRatio(1f),
                    shape = RoundedCornerShape(16.dp),
                    // A camera's picture stands here, under lime corners: black
                    // in both looks, before the first frame as well.
                    color = Color.Black,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))) {
                        preview()
                        QrCornerFrame(Modifier.fillMaxSize().padding(36.dp))
                    }
                }
                Words(stringResource(Res.string.qr_scan_hint))
            } else {
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (problem == CameraProblem.Refused) {
                        Words(stringResource(Res.string.camera_off))
                        Words(stringResource(Res.string.camera_or_paste))
                    } else {
                        Words(stringResource(Res.string.camera_none))
                    }
                }
                if (problem == CameraProblem.Refused) {
                    PkSheetButton(
                        label = stringResource(Res.string.action_open_settings),
                        onClick = onOpenSettings,
                        primary = true
                    )
                }
                PkSheetButton(label = stringResource(Res.string.action_back), onClick = onBack)
            }
        }
    }
}

@Composable
private fun Words(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )
}

/** The four corners that say "put the code here". */
@Composable
private fun QrCornerFrame(modifier: Modifier = Modifier) {
    // Over the camera's picture, not on the page: lime in both looks.
    val color: Color = LocalPkPalette.current.accentFill
    Canvas(modifier) {
        val arm = size.minDimension * 0.18f
        val stroke = 4.dp.toPx()
        for ((x, dx) in listOf(0f to 1f, size.width to -1f)) {
            for ((y, dy) in listOf(0f to 1f, size.height to -1f)) {
                drawLine(color, Offset(x, y), Offset(x + dx * arm, y), stroke, StrokeCap.Round)
                drawLine(color, Offset(x, y), Offset(x, y + dy * arm), stroke, StrokeCap.Round)
            }
        }
    }
}
