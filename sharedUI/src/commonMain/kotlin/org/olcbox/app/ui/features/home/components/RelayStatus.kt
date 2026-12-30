package org.olcbox.app.ui.features.home.components

import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.action_dismiss
import multiplatform_app.sharedui.generated.resources.notice_what_to_do
import multiplatform_app.sharedui.generated.resources.notice_contact_provider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.olcbox.app.ui.components.kit.pkTvFocus
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette

/**
 * Why the last attempt failed, or what is blocking a start.
 *
 * Kept as its own element rather than folded into the status strip's meta line:
 * it has to survive being three lines long — an extension's own account of its
 * death is not a phrase — and that line is a single line by design.
 *
 * With [onDismiss] the whole card is the control and a close mark at the
 * trailing edge says so. A failure used to be something the user could only
 * outlive: nothing but a successful connect or a relaunch took it off the
 * screen, so a message about a room that no longer mattered sat there for the
 * rest of the session. The card rather than the mark is what takes the tap
 * because an 18dp mark is a poor target and a 48dp button would make a one-line
 * notice twice as tall as its text.
 *
 * [onGuide] opens the guide at this message and [onContact] the support of the
 * server's provider. They share a line of their own under the words, as tall as a
 * finger, and each is a control of its own: pressing it leaves the card where it
 * is.
 */
@Composable
fun RelayNotice(
    text: String,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    onGuide: (() -> Unit)? = null,
    onContact: (() -> Unit)? = null
) {
    val pk = LocalPkPalette.current
    val shape = RoundedCornerShape(14.dp)
    val color = MaterialTheme.colorScheme.errorContainer
    val border = BorderStroke(1.dp, pk.danger)
    if (onDismiss != null) {
        Surface(
            onClick = onDismiss,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = color,
            border = border
        ) {
            NoticeBody(text, dismissible = true, onGuide = onGuide, onContact = onContact)
        }
    } else {
        Surface(modifier = modifier.fillMaxWidth(), shape = shape, color = color, border = border) {
            NoticeBody(text, dismissible = false, onGuide = onGuide, onContact = onContact)
        }
    }
}

@Composable
private fun NoticeBody(text: String, dismissible: Boolean, onGuide: (() -> Unit)?, onContact: (() -> Unit)?) {
    val links = onGuide != null || onContact != null
    Column {
        NoticeWords(text, dismissible, Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = if (links) 0.dp else 12.dp))
        // The words stand 28dp in, after the mark: the links start with them, and the
        // space around them is the room the card keeps below its text. Side by side,
        // and one under the other where the two do not fit.
        if (links) FlowRow(
            modifier = Modifier.padding(start = 34.dp, end = 14.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (onGuide != null) NoticeLink(stringResource(Res.string.notice_what_to_do), PkIcons.OpenInNew, onGuide)
            if (onContact != null) NoticeLink(stringResource(Res.string.notice_contact_provider), PkIcons.Send, onContact)
        }
    }
}

@Composable
private fun NoticeLink(label: String, icon: ImageVector, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onErrorContainer
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .pkTvFocus()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = color,
            modifier = Modifier.weight(1f, fill = false)
        )
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun NoticeWords(text: String, dismissible: Boolean, modifier: Modifier) {
    val pk = LocalPkPalette.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = PkIcons.PriorityHigh,
            contentDescription = null,
            tint = pk.danger,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.weight(1f)
        )
        if (dismissible) {
            // Same box as the mark on the left, so the two sit on the first line
            // together and a one-line notice is no taller for being dismissible.
            Icon(
                imageVector = PkIcons.Close,
                contentDescription = stringResource(Res.string.action_dismiss),
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * `MM:SS` under an hour, `H:MM:SS` above it — the leading unit is never padded,
 * so a session does not read as `01:02:03` on its second hour.
 *
 * A negative span means the clock moved backwards under us (a manual time
 * change, an NTP correction); it shows as zero rather than as a minus sign.
 *
 * Rendered in mono, because a proportional face makes the digits jump sideways
 * every time a 1 becomes a 2 — on a number that changes every second, that reads
 * as the whole screen twitching.
 */
internal fun formatSessionDuration(millis: Long): String {
    val seconds = (millis / 1000).coerceAtLeast(0L)
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hours > 0) {
        "$hours:${minutes.padded()}:${secs.padded()}"
    } else {
        "${minutes.padded()}:${secs.padded()}"
    }
}

private fun Long.padded(): String = if (this < 10) "0$this" else toString()
