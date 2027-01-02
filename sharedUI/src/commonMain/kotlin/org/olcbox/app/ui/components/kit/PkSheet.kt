package org.olcbox.app.ui.components.kit

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_close
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette

/**
 * Sheets and the rows inside them.
 *
 * One shape for every sheet the app has, so the add sheet, the log, the update
 * offer and the disclosure all read as the same object arriving from the same
 * place — rather than four dialogs that happen to share a colour scheme.
 */

/**
 * Lets the sheet this is called in go, as a swipe does. A sheet of ways to choose calls it after
 * a choice: with the choice made it has nothing more to say. Nothing where no sheet is up.
 */
val LocalCloseSheet = staticCompositionLocalOf<() -> Unit> { {} }

/** What stays free over the tallest sheet: a press there is a way out too. */
private val SheetStrip = 24.dp

/**
 * The house style of a sheet: a grab handle, a title, a mono subtitle, content.
 *
 * Split from [PkBottomSheet] so it can be rendered on its own. `ModalBottomSheet`
 * puts itself in a separate platform window, which a headless `ImageComposeScene`
 * does not capture — so with the two fused, every sheet in the app was a layout
 * nobody could look at until it was on a phone.
 */
@Composable
fun PkSheetSurface(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    showHandle: Boolean = true,
    /** A control at the title's end, for a sheet that does something to what it names. */
    action: (@Composable () -> Unit)? = null,
    /** What stands before the title: a picture of what the sheet is of, the way back to the one before. */
    lead: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalPkPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        if (showHandle) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .size(width = 40.dp, height = 4.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(MaterialTheme.colorScheme.outline)
                )
            }
        } else {
            Spacer(Modifier.height(22.dp))
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // The sheet is told to ignore window insets so its own surface
                // runs to the bottom edge; its content still has to clear the
                // home indicator, and the last thing on every sheet is a button.
                .navigationBarsPadding()
                // And the keyboard, where a field of the sheet has it up: what was typed for stands behind it otherwise.
                .imePadding()
                .padding(horizontal = 18.dp)
        ) {
            val heading: @Composable () -> Unit = {
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = pkDisplaySp(22),
                            lineHeight = pkDisplaySp(28),
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = pkTied(subtitle.uppercase()),
                            style = pkMono(10, 1.0),
                            color = palette.textDim,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                lead?.invoke()
                Box(Modifier.weight(1f)) {
                    if (action == null) {
                        heading()
                    } else {
                        // Beside the title where both are whole, under it where they are not.
                        PkNameLine(name = heading, end = action, modifier = Modifier.fillMaxWidth(), nameLines = 3)
                    }
                }
                // A remote has Back, and would stop on this before the first row.
                if (showHandle && !LocalTelevision.current) CloseButton(LocalCloseSheet.current)
            }
            Spacer(Modifier.height(16.dp))
            // What is left of the screen's height, and no more. A sheet is as tall
            // as what is in it until that is taller than the screen; from there on
            // it is the content that gives — scrolls, in a sheet that says which
            // part of it does — and never the title above it or the margin below.
            // Without this a sheet with large text ran off the bottom of the phone
            // and took its buttons with it, and on two of them a button is the
            // only way out.
            Column(modifier = Modifier.weight(1f, fill = false), content = content)
            Spacer(Modifier.height(28.dp))
        }
    }
}

/** The way out that is seen, beside the ones that are known: the swipe, a press above the sheet, Back. */
@Composable
private fun CloseButton(onClick: () -> Unit) {
    val words = stringResource(Res.string.action_close)
    PkTooltip(words) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(
                    interactionSource = null,
                    indication = pkHighlight(CircleShape),
                    role = Role.Button,
                    onClickLabel = words,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = PkIcons.Close,
                contentDescription = words,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** [PkSheetSurface], presented as a modal sheet over whatever is behind it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PkBottomSheet(
    title: String,
    subtitle: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * False for a sheet whose only way out is a button in it: the camera notice,
     * which App Review wants answered before the system's own question.
     */
    dismissible: Boolean = true,
    /** See [PkSheetSurface]. */
    action: (@Composable () -> Unit)? = null,
    lead: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    // A sheet that may not be waved away must not move at all. Material hides
    // the sheet first and asks the caller afterwards: a caller that only said no
    // then was left with a sheet out of sight and its modal layer still over the
    // whole app, where nothing could be pressed until the app was killed.
    @Suppress("DEPRECATION")
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { dismissible || it != SheetValue.Hidden }
    )
    val dismiss by rememberUpdatedState(onDismiss)
    val scope = rememberCoroutineScope()
    val close: () -> Unit = remember(sheetState) {
        { scope.launch { sheetState.hide() }.invokeOnCompletion { dismiss() } }
    }
    // Under a finger a field behind would keep its cursor, and the keyboard over the sheet.
    val focus = LocalFocusManager.current
    val byTouch = LocalInputModeManager.current.inputMode == InputMode.Touch
    LaunchedEffect(Unit) { if (byTouch) focus.clearFocus() }
    val pull = rememberSheetPull(close)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // The sheet follows a finger by the app's own rule ([SheetPull]).
        sheetGesturesEnabled = false,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = dismissible,
            shouldDismissOnClickOutside = dismissible
        ),
        sheetState = sheetState,
        // Ahead of the sheet's own anchors in the chain, so a tall sheet (the
        // log) stops under a macOS window's title bar instead of running up
        // behind the traffic lights, and on a phone under the clock.
        modifier = modifier.padding(
            top = LocalWindowTitleBarInset.current + SheetStrip +
                WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        ).graphicsLayer { translationY = pull.by },
        sheetMaxWidth = PK_COLUMN_WIDTH,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        // The handle lives in the surface, so the surface is complete on its own.
        dragHandle = null
    ) {
        PkWindowBars()
        CompositionLocalProvider(LocalCloseSheet provides close) {
            PkSheetSurface(
                title = title,
                subtitle = subtitle,
                // Not on a television, where a remote's step to the first row of a
                // sheet pulled the whole sheet down (see the board's refresh circle).
                modifier = if (dismissible && !LocalTelevision.current) Modifier.pkSheetPull(pull) else Modifier,
                showHandle = dismissible,
                action = action,
                lead = lead,
                content = content
            )
        }
    }
}

/** An eyebrow over a group of settings rows. */
@Composable
fun PkSectionEyebrow(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = pkMono(9, 1.6),
        color = LocalPkPalette.current.textMuted,
        modifier = modifier
    )
}

/** The bordered container settings rows sit in. Rows draw their own separators. */
@Composable
fun PkSettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
        content = content
    )
}

/** The hairline between two rows of one card. Never above the first. */
@Composable
private fun PkRowDivider(show: Boolean) {
    if (!show) return
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
}

/**
 * A settings row: what it is, a line or two about it, and its control.
 *
 * [value] is what the setting is set to now, where the row shows that. It stands
 * on the label's line while the label is whole beside it, and goes under the
 * label when it is not — the label is what says which setting this is. It used to
 * be the other way round: the value took the width it wanted and the label had
 * the rest, so "Mode" beside "All traffic through VPN" on a narrow phone was one
 * letter to a line.
 */
@Composable
private fun PkRowScaffold(
    label: String,
    sub: String?,
    enabled: Boolean,
    showDivider: Boolean,
    onClick: (() -> Unit)?,
    value: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit
) {
    val palette = LocalPkPalette.current
    Column {
        PkRowDivider(showDivider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(onClickLabel = label) { onClick() }
                    } else {
                        Modifier
                    }
                )
                .defaultMinSize(minHeight = 56.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                PkNameLine(
                    modifier = Modifier.fillMaxWidth(),
                    lineGap = 3.dp,
                    name = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = MaterialTheme.colorScheme.onSurface.copy(
                                alpha = if (enabled) 1f else 0.45f
                            ),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    end = value
                )
                if (!sub.isNullOrBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = sub,
                        style = pkMono(10, 0.5),
                        color = palette.textDim.copy(alpha = if (enabled) 1f else 0.45f),
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/**
 * A switch drawn rather than borrowed.
 *
 * Material's `Switch` is the single most identifiable control in the toolkit; a
 * settings screen full of them is a settings screen that looks like every other
 * Compose app, which is the thing this redesign is answering.
 */
@Composable
fun PkToggleRow(
    label: String,
    sub: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showDivider: Boolean = true
) {
    PkRowScaffold(
        label = label,
        sub = sub,
        enabled = enabled,
        showDivider = showDivider,
        onClick = { if (enabled) onCheckedChange(!checked) }
    ) {
        PkSwitch(checked = checked, enabled = enabled, modifier = modifier)
    }
}

@Composable
fun PkSwitch(checked: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val palette = LocalPkPalette.current
    val track by animateColorAsState(
        targetValue = if (checked) palette.accent.copy(alpha = 0.16f)
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        label = "switchTrack"
    )
    val trackBorder by animateColorAsState(
        targetValue = if (checked) palette.accent else MaterialTheme.colorScheme.outline,
        label = "switchTrackBorder"
    )
    val knob by animateColorAsState(
        targetValue = if (checked) palette.accent else palette.textMuted,
        label = "switchKnob"
    )
    Box(
        modifier = modifier
            .size(width = 44.dp, height = 26.dp)
            .clip(RoundedCornerShape(99.dp))
            .background(track)
            .border(1.dp, trackBorder, RoundedCornerShape(99.dp))
            .padding(2.dp)
            .alpha(if (enabled) 1f else 0.45f),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(Modifier.size(20.dp).clip(RoundedCornerShape(99.dp)).background(knob))
    }
}

/** A row that opens something else: an optional value, then a chevron. */
@Composable
fun PkLinkRow(
    label: String,
    sub: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    valueColor: Color? = null,
    enabled: Boolean = true,
    showDivider: Boolean = true,
    icon: ImageVector? = null
) {
    val palette = LocalPkPalette.current
    PkRowScaffold(
        label = label,
        sub = sub,
        enabled = enabled,
        showDivider = showDivider,
        onClick = if (enabled) onClick else null,
        value = if (value.isNullOrBlank()) {
            null
        } else {
            {
                Text(
                    text = value,
                    style = pkMono(10, 0.4),
                    color = valueColor ?: palette.textDim,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    ) {
        Icon(
            imageVector = icon ?: PkIcons.ChevronRight,
            contentDescription = null,
            tint = palette.textMuted,
            modifier = modifier.size(17.dp)
        )
    }
}
