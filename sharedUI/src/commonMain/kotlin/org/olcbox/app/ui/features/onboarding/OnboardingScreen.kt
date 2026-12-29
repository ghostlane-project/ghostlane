package org.olcbox.app.ui.features.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.onboarding_account_note
import multiplatform_app.sharedui.generated.resources.onboarding_account_title
import multiplatform_app.sharedui.generated.resources.onboarding_add_list_caps
import multiplatform_app.sharedui.generated.resources.onboarding_add_note
import multiplatform_app.sharedui.generated.resources.onboarding_add_title
import multiplatform_app.sharedui.generated.resources.onboarding_add_title_no_scan
import multiplatform_app.sharedui.generated.resources.onboarding_body
import multiplatform_app.sharedui.generated.resources.onboarding_later
import multiplatform_app.sharedui.generated.resources.onboarding_pick_note
import multiplatform_app.sharedui.generated.resources.onboarding_pick_title
import multiplatform_app.sharedui.generated.resources.onboarding_protocols_note
import multiplatform_app.sharedui.generated.resources.onboarding_protocols_title
import multiplatform_app.sharedui.generated.resources.onboarding_title
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.ui.components.kit.PkBalancedText
import org.olcbox.app.ui.components.kit.PkInkedBox
import org.olcbox.app.ui.components.kit.pkDisplaySp
import org.olcbox.app.ui.components.kit.pkMono
import org.olcbox.app.ui.components.kit.pkPageMargins
import org.olcbox.app.ui.components.kit.pkScreenBackground
import org.olcbox.app.ui.components.kit.pkTopBarsPadding
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette
import org.olcbox.app.update.currentUpdatePlatform

/**
 * The first screen of an app with nothing in it: whose servers these are, what
 * the app takes, and the button that adds them.
 *
 * One screen, because there is one thing to do. It used to be three, and they
 * spoke of rooms and their seats, which most people's lists have none of.
 *
 * [picksProtocol]: whether the app finds the protocol that works by itself
 * (smart connect), which the iPhone's does not. There the row says which
 * protocols there are.
 *
 * [canScanQr]: whether there is a way to read a QR code here, which a computer
 * has not. The first promise of the app has to be one it keeps.
 *
 * It is not the VPN disclosure and must never absorb it. Play requires that
 * consent stand alone, and a walkthrough that mentioned the tunnel permission in
 * passing would fail exactly the check the disclosure exists to pass.
 */
@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    onAddServerList: () -> Unit,
    modifier: Modifier = Modifier,
    picksProtocol: Boolean = currentUpdatePlatform().os != "ios",
    canScanQr: Boolean = true
) {
    val palette = LocalPkPalette.current
    Surface(
        modifier = modifier.fillMaxSize().then(pkScreenBackground()),
        color = Color.Transparent
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .pkTopBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                // Centred while it fits, scrolled when it does not.
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .pkPageMargins(24.dp, widest = WORDS_WIDTH)
                    .padding(vertical = 24.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = stringResource(Res.string.onboarding_title),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = pkDisplaySp(29),
                        lineHeight = pkDisplaySp(36),
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().semantics { heading() }
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(Res.string.onboarding_body),
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.textDim,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(36.dp))
                Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    Point(
                        if (canScanQr) PkIcons.QrCodeScanner else PkIcons.ContentPaste,
                        stringResource(if (canScanQr) Res.string.onboarding_add_title else Res.string.onboarding_add_title_no_scan),
                        stringResource(Res.string.onboarding_add_note)
                    )
                    Point(
                        PkIcons.Bolt,
                        stringResource(if (picksProtocol) Res.string.onboarding_pick_title else Res.string.onboarding_protocols_title),
                        stringResource(if (picksProtocol) Res.string.onboarding_pick_note else Res.string.onboarding_protocols_note)
                    )
                    Point(
                        PkIcons.Shield,
                        stringResource(Res.string.onboarding_account_title),
                        stringResource(Res.string.onboarding_account_note)
                    )
                }
            }

            val add = stringResource(Res.string.onboarding_add_list_caps)
            PkInkedBox(
                ink = MaterialTheme.colorScheme.onTertiary,
                modifier = Modifier
                    .pkPageMargins(24.dp, widest = WORDS_WIDTH)
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.accentFill)
                    .clickable(onClickLabel = add, role = Role.Button) {
                        // The button's promise is the add sheet, so it opens one
                        // and does not leave the person on an empty board.
                        onFinished()
                        onAddServerList()
                    }
                    // The label drawn below is not read out (PkBalancedText).
                    .semantics { contentDescription = add },
                contentAlignment = Alignment.Center
            ) {
                PkBalancedText(
                    text = add,
                    style = pkMono(13, 1.6).copy(fontWeight = FontWeight.SemiBold),
                    color = LocalContentColor.current,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                )
            }
            Box(
                modifier = Modifier
                    .padding(top = 4.dp, bottom = 12.dp)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) { onFinished() }
                    .padding(horizontal = 24.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(Res.string.onboarding_later),
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.textDim
                )
            }
        }
    }
}

/** One thing worth knowing before the first list: an icon, a name and a line. */
@Composable
private fun Point(icon: ImageVector, title: String, note: String) {
    val palette = LocalPkPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = palette.accent, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(note, style = MaterialTheme.typography.bodyMedium, color = palette.textDim)
        }
    }
}

/** A line of text stays readable on a tablet and a desktop window: 440 points of it, and the margins. */
private val WORDS_WIDTH = 488.dp
