package org.olcbox.app.ui.features.home.components

import multiplatform_app.sharedui.generated.resources.action_save
import multiplatform_app.sharedui.generated.resources.settings_app_log
import multiplatform_app.sharedui.generated.resources.logs_no_entries
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import org.olcbox.app.ui.components.kit.pkTvFocus
import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.action_share
import multiplatform_app.sharedui.generated.resources.logs_debug
import multiplatform_app.sharedui.generated.resources.logs_debug_note
import multiplatform_app.sharedui.generated.resources.logs_scrub_note
import multiplatform_app.sharedui.generated.resources.logs_scrubbed
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.olcbox.app.ui.components.OlcrtcHandshakeRow
import org.olcbox.app.ui.components.kit.PkBottomSheet
import org.olcbox.app.ui.components.kit.PkCardSunken
import org.olcbox.app.ui.components.kit.PkEvenRow
import org.olcbox.app.ui.components.kit.PkSwitch
import org.olcbox.app.ui.theme.LocalPkPalette

@Composable
fun LogsSheet(
    logs: List<String>,
    verboseDebugLogs: Boolean,
    onVerboseDebugLogsChanged: (Boolean) -> Unit,
    chromeDtls: Boolean,
    onChromeDtlsChanged: (Boolean) -> Unit,
    onSaveClick: () -> Unit,
    onShareClick: () -> Unit,
    onDismiss: () -> Unit,
    /** What the last Save or Share said. Said here: the sheet covers the board's own messages. */
    result: String? = null
) {
    PkBottomSheet(
        title = stringResource(Res.string.settings_app_log),
        subtitle = stringResource(Res.string.logs_scrubbed),
        onDismiss = onDismiss
    ) {
        LogsContent(
            logs = logs,
            verboseDebugLogs = verboseDebugLogs,
            onVerboseDebugLogsChanged = onVerboseDebugLogsChanged,
            chromeDtls = chromeDtls,
            onChromeDtlsChanged = onChromeDtlsChanged,
            onSaveClick = onSaveClick,
            onShareClick = onShareClick,
            result = result
        )
    }
}

/**
 * The log, the same under the board's button and as a page of the settings, so
 * that whatever a person was told to press is there in both.
 *
 * [logHeight] is set by a page, which knows how much room it has; a sheet leaves
 * it null and the box takes what its lines need, within limits.
 */
@Composable
fun LogsContent(
    logs: List<String>,
    verboseDebugLogs: Boolean,
    onVerboseDebugLogsChanged: (Boolean) -> Unit,
    chromeDtls: Boolean,
    onChromeDtlsChanged: (Boolean) -> Unit,
    onSaveClick: () -> Unit,
    onShareClick: () -> Unit,
    modifier: Modifier = Modifier,
    logHeight: Dp? = null,
    result: String? = null
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Everything above the buttons scrolls in the height they leave. The
        // log is four hundred points of it on its own; on a small phone the
        // note and the two buttons under it were what paid for that.
        Column(
            modifier = Modifier.weight(1f, fill = logHeight != null).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PkCardSunken(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pkTvFocus()
                        .toggleable(value = verboseDebugLogs, role = Role.Switch, onValueChange = onVerboseDebugLogsChanged)
                        .padding(13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(Res.string.logs_debug), style = MaterialTheme.typography.titleSmall)
                        Text(
                            stringResource(Res.string.logs_debug_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalPkPalette.current.textMuted
                        )
                    }
                    PkSwitch(checked = verboseDebugLogs)
                }
            }

            // An experiment, so it stands with the other switch of somebody who
            // is looking for why it does not connect, not among the settings.
            OlcrtcHandshakeRow(checked = chromeDtls, enabled = true, onCheckedChange = onChromeDtlsChanged)

            val height = if (logHeight != null) {
                Modifier.height(logHeight)
            } else {
                Modifier.heightIn(min = 180.dp, max = 420.dp)
            }
            PkCardSunken(modifier = Modifier.fillMaxWidth().then(height)) {
                if (logs.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.logs_no_entries),
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalPkPalette.current.textMuted,
                        modifier = Modifier.padding(13.dp)
                    )
                } else {
                    LogLines(
                        logs = logs,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(13.dp)
                    )
                }
            }

            // Says what the scrubber does, where a user decides whether to send
            // the file. The guarantee is worth nothing if it is only in the code.
            Text(
                text = stringResource(Res.string.logs_scrub_note),
                style = MaterialTheme.typography.bodySmall,
                color = LocalPkPalette.current.textMuted
            )
        }

        if (result != null) {
            Text(
                text = result,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }

        PkEvenRow(gap = 9.dp) {
            PkSheetButton(
                label = stringResource(Res.string.action_save),
                onClick = onSaveClick,
                enabled = logs.isNotEmpty()
            )
            PkSheetButton(
                label = stringResource(Res.string.action_share),
                onClick = onShareClick,
                enabled = logs.isNotEmpty()
            )
        }
    }
}

@Composable
fun LogLines(
    logs: List<String>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val listState = rememberLazyListState()
    val identity = remember { LogIdentity() }
    val ids = remember(logs) { identity.idsFor(logs) }

    // By the newest line's id, not by the size: a full list keeps its size, and
    // with ids that hold the list would stay on the lines it shows and stop
    // following the newest.
    LaunchedEffect(ids.lastOrNull()) {
        if (logs.isNotEmpty()) {
            listState.scrollToItem(logs.lastIndex)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = contentPadding
    ) {
        itemsIndexed(
            items = logs,
            key = { index, _ -> ids[index] }
        ) { _, log ->
            Text(
                text = log,
                style = MaterialTheme.typography.labelSmall,
                color = getLogColor(log),
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun getLogColor(log: String): Color {
    val pk = LocalPkPalette.current
    return when {
        log.contains("❌") || log.contains("Error") -> pk.danger
        log.contains("✅") || log.contains("OK") -> pk.success
        log.contains("⚠️") -> pk.warning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

/**
 * Gives each log line an id that stays with it while it is in the list. A key
 * made of the index and the text changes for every row the moment the list is
 * full, because each new line moves them all by one; the lazy list then drops
 * every visible row and the compose runtime keeps a lambda per discarded key.
 */
internal class LogIdentity {
    private var previous: List<String> = emptyList()
    private var firstId = 0L

    /** The ids of [logs], in order. The lists the managers publish only append and drop the oldest. */
    fun idsFor(logs: List<String>): List<Long> {
        firstId += dropped(logs)
        previous = logs
        return List(logs.size) { firstId + it }
    }

    // The smallest shift that explains the new list as the old one with its
    // oldest lines gone and newer ones added; none fits when the list was replaced.
    private fun dropped(logs: List<String>): Int {
        for (shift in 0..previous.size) {
            val kept = previous.size - shift
            if (kept > logs.size) continue
            var same = true
            for (i in 0 until kept) {
                if (previous[shift + i] != logs[i]) {
                    same = false
                    break
                }
            }
            if (same) return shift
        }
        return previous.size
    }
}
