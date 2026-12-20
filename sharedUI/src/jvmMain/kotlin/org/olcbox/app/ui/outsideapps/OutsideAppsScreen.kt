package org.olcbox.app.ui.outsideapps

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.outside_apps_add
import multiplatform_app.sharedui.generated.resources.outside_apps_apply_note
import multiplatform_app.sharedui.generated.resources.outside_apps_choose_file
import multiplatform_app.sharedui.generated.resources.outside_apps_choose_folder
import multiplatform_app.sharedui.generated.resources.outside_apps_chosen
import multiplatform_app.sharedui.generated.resources.outside_apps_count
import multiplatform_app.sharedui.generated.resources.outside_apps_count_of
import multiplatform_app.sharedui.generated.resources.outside_apps_empty
import multiplatform_app.sharedui.generated.resources.outside_apps_folder_note
import multiplatform_app.sharedui.generated.resources.outside_apps_installed
import multiplatform_app.sharedui.generated.resources.outside_apps_intro
import multiplatform_app.sharedui.generated.resources.outside_apps_keep_outside
import multiplatform_app.sharedui.generated.resources.outside_apps_limit
import multiplatform_app.sharedui.generated.resources.outside_apps_not_saved
import multiplatform_app.sharedui.generated.resources.outside_apps_list_empty
import multiplatform_app.sharedui.generated.resources.outside_apps_list_failed
import multiplatform_app.sharedui.generated.resources.outside_apps_loading
import multiplatform_app.sharedui.generated.resources.outside_apps_missing
import multiplatform_app.sharedui.generated.resources.outside_apps_module_note
import multiplatform_app.sharedui.generated.resources.outside_apps_no_match
import multiplatform_app.sharedui.generated.resources.outside_apps_none
import multiplatform_app.sharedui.generated.resources.outside_apps_not_program
import multiplatform_app.sharedui.generated.resources.outside_apps_already
import multiplatform_app.sharedui.generated.resources.outside_apps_proxy_note
import multiplatform_app.sharedui.generated.resources.outside_apps_running
import multiplatform_app.sharedui.generated.resources.outside_apps_search
import multiplatform_app.sharedui.generated.resources.outside_apps_search_clear
import multiplatform_app.sharedui.generated.resources.outside_apps_search_label
import multiplatform_app.sharedui.generated.resources.outside_apps_title
import multiplatform_app.sharedui.generated.resources.remove_named
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.ui.components.kit.PkEvenRow
import org.olcbox.app.ui.components.kit.PkScreenHeader
import org.olcbox.app.ui.components.kit.PkSearchField
import org.olcbox.app.ui.components.kit.PkSwitch
import org.olcbox.app.ui.components.kit.pkMono
import org.olcbox.app.ui.components.kit.pkScreenBackground
import org.olcbox.app.ui.components.kit.pkTopBarsPadding
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette
import org.olcbox.app.vpn.OutsideApp
import org.olcbox.app.vpn.OutsideAppPath
import org.olcbox.app.vpn.OutsideApps
import org.olcbox.app.vpn.OutsideAppsPreference
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/** Everything the screen shows. */
data class OutsideAppsState(
    /** The person's list, in the order they made it. */
    val chosen: List<OutsideApp> = emptyList(),
    /** The programs running now, as the screen offers them. */
    val running: Load<List<Program>> = Load.Loading,
    /** The installed programs, as the screen offers them. */
    val installed: Load<List<Program>> = Load.Loading,
    /** [OutsideApp.key] of the entries whose file or folder is no longer on this computer. */
    val missing: Set<String> = emptySet(),
    val query: String = "",
    /** False in the system proxy mode: the list does nothing there, and the screen says so. */
    val tunnelMode: Boolean = true,
    /** The selected server is a line of the external module, which cannot leave programs outside. */
    val moduleLine: Boolean = false,
    /** A tunnel is up, so a change applies by starting it again. */
    val connected: Boolean = false,
    /** The list was changed since the screen opened. */
    val changed: Boolean = false,
    /** Why the last thing the person chose was not added, until they do something else. */
    val notice: OutsideNotice? = null
)

/** Why a choice was not added. */
enum class OutsideNotice { NotAProgram, Already, Full, NotSaved }

/** What the screen can do. */
class OutsideAppsActions(
    val onBack: () -> Unit,
    val onQueryChange: (String) -> Unit,
    /** A row of Running or Installed was pressed: the program goes in, or comes out. */
    val onToggleProgram: (Program) -> Unit,
    val onSetEnabled: (OutsideApp, Boolean) -> Unit,
    val onRemove: (OutsideApp) -> Unit,
    val onChooseFile: () -> Unit,
    val onChooseFolder: () -> Unit
)

/**
 * "Apps outside the VPN": the programs the person lists use this computer's own connection.
 *
 * The chosen ones first, each with a switch to turn it off without forgetting it; then a search
 * over the programs running now and the ones installed, each a row to tick; then the two
 * buttons for a program or a folder that is in neither.
 *
 * Stateless: [state] in, [actions] out, so a test draws any state of it.
 */
@Composable
fun OutsideAppsContent(
    state: OutsideAppsState,
    actions: OutsideAppsActions,
    iconFor: suspend (String) -> ImageBitmap? = { ProgramIcons.load(it) }
) {
    val palette = LocalPkPalette.current
    val focus = remember { FocusRequester() }
    val full = state.chosen.size >= OutsideAppPath.MAX_ENTRIES
    val running = state.running.readyOrEmpty()
    val installed = state.installed.readyOrEmpty()
    val shownRunning = remember(running, state.query) { ProgramPicker.filter(running, state.query) }
    val shownInstalled = remember(installed, state.query) { ProgramPicker.filter(installed, state.query) }
    // A search narrows the chosen ones too, so "is it in the list already" is answered in place.
    val shownChosen = remember(state.chosen, state.query) { ProgramPicker.filterChosen(state.chosen, state.query) }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .then(pkScreenBackground())
            // Escape leaves, from anywhere that does not use it itself (the search field does).
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    actions.onBack()
                    true
                } else {
                    false
                }
            },
        color = Color.Transparent
    ) {
        Column(modifier = Modifier.fillMaxSize().pkTopBarsPadding().navigationBarsPadding()) {
            PkScreenHeader(
                title = stringResource(Res.string.outside_apps_title),
                subtitle = outsideAppsCountText(state.chosen.count { it.enabled }, state.chosen.size),
                onBack = actions.onBack
            )
            // Pinned under the title: the search field has the focus when the screen opens, and
            // the two buttons are never a scroll away from a long list.
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PkSearchField(
                        query = state.query,
                        onQueryChange = actions.onQueryChange,
                        label = stringResource(Res.string.outside_apps_search_label),
                        placeholder = stringResource(Res.string.outside_apps_search),
                        clearLabel = stringResource(Res.string.outside_apps_search_clear),
                        focusRequester = focus,
                        onEscape = { if (state.query.isNotEmpty()) actions.onQueryChange("") else actions.onBack() },
                        autoFocus = true
                    )
                    PkEvenRow(gap = 8.dp) {
                        ToolButton(PkIcons.FileOpen, stringResource(Res.string.outside_apps_choose_file), enabled = !full, onClick = actions.onChooseFile)
                        ToolButton(PkIcons.Folder, stringResource(Res.string.outside_apps_choose_folder), enabled = !full, onClick = actions.onChooseFolder)
                    }
                    if (full) {
                        Text(
                            stringResource(Res.string.outside_apps_limit, OutsideAppPath.MAX_ENTRIES),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.warning
                        )
                    }
                    state.notice?.let { notice ->
                        Text(
                            when (notice) {
                                OutsideNotice.NotAProgram -> stringResource(Res.string.outside_apps_not_program)
                                OutsideNotice.Already -> stringResource(Res.string.outside_apps_already)
                                OutsideNotice.Full -> stringResource(Res.string.outside_apps_limit, OutsideAppPath.MAX_ENTRIES)
                                OutsideNotice.NotSaved -> stringResource(Res.string.outside_apps_not_saved)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.warning
                        )
                    }
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    modifier = Modifier.widthIn(max = 680.dp).fillMaxHeight().fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "intro") { NoteCard(PkIcons.Info, stringResource(Res.string.outside_apps_intro), palette.textDim) }
                    if (!state.tunnelMode) {
                        item(key = "proxy") { NoteCard(PkIcons.Info, stringResource(Res.string.outside_apps_proxy_note), palette.warning) }
                    }
                    if (state.moduleLine && state.tunnelMode) {
                        item(key = "module") { NoteCard(PkIcons.Info, stringResource(Res.string.outside_apps_module_note), palette.warning) }
                    }
                    if (state.connected && state.changed && state.tunnelMode) {
                        item(key = "apply") { NoteCard(PkIcons.Info, stringResource(Res.string.outside_apps_apply_note), palette.accent) }
                    }

                    if (shownChosen.isNotEmpty() || state.query.isBlank()) {
                        item(key = "chosen-head") { SectionHead(stringResource(Res.string.outside_apps_chosen), shownChosen.size, top = 10.dp) }
                    }
                    if (state.chosen.isEmpty()) {
                        item(key = "chosen-empty") { EmptyCard(stringResource(Res.string.outside_apps_empty)) }
                    } else {
                        items(shownChosen, key = { "chosen-" + it.key }) { app ->
                            ChosenRow(
                                app = app,
                                missing = app.key in state.missing,
                                iconFor = iconFor,
                                onEnabled = { actions.onSetEnabled(app, it) },
                                onRemove = { actions.onRemove(app) }
                            )
                        }
                    }

                    programSection(
                        key = "running",
                        title = { stringResource(Res.string.outside_apps_running) },
                        load = state.running,
                        shown = shownRunning,
                        searching = state.query.isNotBlank(),
                        chosen = state.chosen,
                        full = full,
                        iconFor = iconFor,
                        onToggle = actions.onToggleProgram
                    )
                    programSection(
                        key = "installed",
                        title = { stringResource(Res.string.outside_apps_installed) },
                        load = state.installed,
                        shown = shownInstalled,
                        searching = state.query.isNotBlank(),
                        chosen = state.chosen,
                        full = full,
                        iconFor = iconFor,
                        onToggle = actions.onToggleProgram
                    )
                    item(key = "end") { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
}

/** One of the two lists to pick from: its heading, then its rows, a skeleton, or one sentence. */
private fun LazyListScope.programSection(
    key: String,
    title: @Composable () -> String,
    load: Load<List<Program>>,
    shown: List<Program>,
    searching: Boolean,
    chosen: List<OutsideApp>,
    full: Boolean,
    iconFor: suspend (String) -> ImageBitmap?,
    onToggle: (Program) -> Unit
) {
    item(key = "$key-head") {
        SectionHead(title(), if (load is Load.Ready) load.items.size else null, top = 14.dp)
    }
    when (load) {
        Load.Loading -> item(key = "$key-loading") { SkeletonRows() }
        Load.Failed -> item(key = "$key-failed") { EmptyCard(stringResource(Res.string.outside_apps_list_failed)) }
        is Load.Ready -> if (shown.isEmpty()) {
            item(key = "$key-empty") {
                EmptyCard(
                    stringResource(if (searching && load.items.isNotEmpty()) Res.string.outside_apps_no_match else Res.string.outside_apps_list_empty)
                )
            }
        } else {
            items(shown, key = { "$key-" + it.key }) { program ->
                val checked = ProgramPicker.isChosen(chosen, program)
                ProgramRow(
                    program = program,
                    checked = checked,
                    enabled = checked || !full,
                    iconFor = iconFor,
                    onToggle = { onToggle(program) }
                )
            }
        }
    }
}

/** "None chosen", "1 program", "3 programs": what the Settings row and the screen's title line say. */
@Composable
fun outsideAppsCountText(count: Int): String =
    if (count == 0) stringResource(Res.string.outside_apps_none) else pluralStringResource(Res.plurals.outside_apps_count, count, count)

/**
 * What the title line and the Settings row say of a list of [total] entries of which [on] are switched on:
 * the count when all are on (or none are chosen), else "2 of 3 on", so it agrees with the "Chosen 3" below it.
 */
@Composable
fun outsideAppsCountText(on: Int, total: Int): String =
    if (total == 0 || on == total) outsideAppsCountText(on) else stringResource(Res.string.outside_apps_count_of, on, total)

@Composable
private fun SectionHead(text: String, count: Int?, top: Dp) {
    val palette = LocalPkPalette.current
    Row(modifier = Modifier.fillMaxWidth().padding(top = top, bottom = 2.dp, start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), style = pkMono(10, 1.3), color = palette.textDim)
        if (count != null) {
            Spacer(Modifier.width(8.dp))
            Text(count.toString(), style = pkMono(10, 1.0), color = palette.textMuted)
        }
    }
}

@Composable
private fun NoteCard(icon: ImageVector, text: String, tint: Color) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(top = 1.dp).size(17.dp))
            Spacer(Modifier.width(11.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EmptyCard(text: String) {
    val palette = LocalPkPalette.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp).fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = palette.textDim
        )
    }
}

@Composable
private fun ToolButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.defaultMinSize(minHeight = 44.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** An entry of the list: its icon, name and path, a switch and a remove button. */
@Composable
private fun ChosenRow(
    app: OutsideApp,
    missing: Boolean,
    iconFor: suspend (String) -> ImageBitmap?,
    onEnabled: (Boolean) -> Unit,
    onRemove: () -> Unit
) {
    val palette = LocalPkPalette.current
    val keep = stringResource(Res.string.outside_apps_keep_outside, app.displayName)
    RowCard(dim = !app.enabled) {
        Row(
            modifier = Modifier
                .weight(1f)
                .toggleable(value = app.enabled, role = Role.Switch, onValueChange = onEnabled)
                .semantics { contentDescription = keep }
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProgramIcon(path = app.path, folder = app.folder, iconFor = iconFor)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    app.displayName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                PathText(app.path)
                if (app.folder) {
                    Text(
                        stringResource(Res.string.outside_apps_folder_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textDim,
                        maxLines = 2
                    )
                }
                if (missing) {
                    Text(
                        stringResource(Res.string.outside_apps_missing),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warning,
                        maxLines = 2
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            PkSwitch(checked = app.enabled)
            Spacer(Modifier.width(6.dp))
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
            Icon(
                PkIcons.Close,
                contentDescription = stringResource(Res.string.remove_named, app.displayName),
                tint = palette.textDim,
                modifier = Modifier.size(17.dp)
            )
        }
        Spacer(Modifier.width(4.dp))
    }
}

/** A program offered for adding: its icon, name and path, and a box to tick. */
@Composable
private fun ProgramRow(
    program: Program,
    checked: Boolean,
    enabled: Boolean,
    iconFor: suspend (String) -> ImageBitmap?,
    onToggle: () -> Unit
) {
    val keep = stringResource(Res.string.outside_apps_keep_outside, program.name)
    RowCard(dim = !enabled) {
        Row(
            modifier = Modifier
                .weight(1f)
                // Space and Enter tick the row: the row is focusable, and this is the key a
                // checkbox answers to. Outside the toggle so its own handling wins where it has any.
                .onKeyEvent { event ->
                    if (enabled && event.type == KeyEventType.KeyDown && (event.key == Key.Spacebar || event.key == Key.Enter)) {
                        onToggle()
                        true
                    } else {
                        false
                    }
                }
                .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
                .semantics { contentDescription = keep }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProgramIcon(path = program.path, folder = false, iconFor = iconFor)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    program.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                PathText(program.path)
            }
            Spacer(Modifier.width(8.dp))
            Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        }
    }
}

/** The card a row sits in: one row of one thing, bordered like the settings' own rows. */
@Composable
private fun RowCard(dim: Boolean, content: @Composable RowScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().alpha(if (dim) 0.62f else 1f),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.defaultMinSize(minHeight = 60.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

/** The program's own icon once the shell has given it, a neutral tile before and without one. */
@Composable
private fun ProgramIcon(path: String, folder: Boolean, iconFor: suspend (String) -> ImageBitmap?) {
    val palette = LocalPkPalette.current
    val icon: ImageBitmap? by produceState<ImageBitmap?>(
        initialValue = (ProgramIcons.known(path) as? ProgramIcons.Known.Yes)?.icon,
        key1 = path,
        key2 = folder
    ) {
        if (!folder) value = iconFor(path)
    }
    Box(
        modifier = Modifier
            .size(38.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center
    ) {
        val picture = icon
        if (picture != null && !folder) {
            Image(bitmap = picture, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(26.dp))
        } else {
            Icon(
                imageVector = if (folder) PkIcons.Folder else PkIcons.Apps,
                contentDescription = null,
                tint = if (folder) palette.accent else palette.textDim,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** A path on one line with its middle cut out when it is too long: the drive and the file name stay. */
@Composable
private fun PathText(path: String) {
    val palette = LocalPkPalette.current
    val style: TextStyle = pkMono(10, 0.2).copy(color = palette.textDim)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val widthPx = constraints.maxWidth
        val shown = remember(path, widthPx, style) {
            fitMiddle(path, widthPx) { candidate ->
                measurer.measure(AnnotatedString(candidate), style, maxLines = 1, softWrap = false).size.width
            }
        }
        Text(shown, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
    }
}

/** Placeholders of the shape of a row, while a list is being read. */
@Composable
private fun SkeletonRows() {
    val loading = stringResource(Res.string.outside_apps_loading)
    Column(
        modifier = Modifier.semantics { contentDescription = loading },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        repeat(3) {
            Surface(
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 60.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.width(140.dp).height(11.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(4.dp)))
                        Box(Modifier.width(220.dp).height(8.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
    }
}

/**
 * [text] cut in the middle to fit [maxWidth] pixels as [measure] reports them: the start (the
 * drive and the first folder) and the end (the file's name) are kept, and `...` stands for what
 * is left out. A text that fits is returned whole.
 */
internal fun fitMiddle(text: String, maxWidth: Int, measure: (String) -> Int): String {
    if (maxWidth <= 0 || measure(text) <= maxWidth) return text
    val mark = "…"
    var low = 0
    var high = text.length
    var best = mark
    while (low <= high) {
        val kept = (low + high) / 2
        val tail = (kept * 2 + 2) / 3
        val head = kept - tail
        val candidate = text.take(head.coerceAtLeast(0)) + mark + text.takeLast(tail)
        if (measure(candidate) <= maxWidth) {
            best = candidate
            low = kept + 1
        } else {
            high = kept - 1
        }
    }
    return best
}

/**
 * The stateful screen: reads and keeps the person's list, reads the two lists to pick from off
 * the UI thread, and hands the person's gestures to the native dialogs it is given.
 *
 * [onClose] is told whether the list changed, so the caller can start a running tunnel again
 * once, when the person leaves, and not at every switch.
 */
@Composable
fun OutsideAppsRoute(
    tunnelMode: Boolean,
    moduleLine: Boolean,
    connected: Boolean,
    chooseFile: () -> File?,
    chooseFolder: () -> File?,
    onClose: (changed: Boolean) -> Unit
) {
    var chosen by remember { mutableStateOf(OutsideAppsPreference.load()) }
    var changed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var runningLoad by remember { mutableStateOf<Load<List<Program>>>(Load.Loading) }
    var installedLoad by remember { mutableStateOf<Load<List<Program>>>(Load.Loading) }
    var missing by remember { mutableStateOf<Set<String>>(emptySet()) }
    var notice by remember { mutableStateOf<OutsideNotice?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        launch {
            runningLoad = runCatching { Load.Ready(ProgramSources.running()) }.getOrElse { Load.Failed }
        }
        launch {
            installedLoad = runCatching { Load.Ready(ProgramSources.installed()) }.getOrElse { Load.Failed }
        }
    }
    LaunchedEffect(chosen) {
        missing = withContext(Dispatchers.IO) {
            chosen.filter { !exists(it.path) }.map { it.key }.toSet()
        }
    }

    fun update(list: List<OutsideApp>) {
        when (val result = OutsideApps.commit(list, OutsideAppsPreference::save, OutsideAppsPreference::load)) {
            is OutsideApps.Commit.Saved -> {
                chosen = result.list
                changed = true
                notice = null
            }
            // The session reads the file: what the screen shows is what the file holds, and nothing restarts.
            is OutsideApps.Commit.NotSaved -> {
                chosen = result.onDisk
                notice = OutsideNotice.NotSaved
            }
        }
    }

    fun addChosen(path: String, folder: Boolean, label: String) {
        notice = null
        when (val added = OutsideApps.add(chosen, path, folder, label, OutsideAppsPreference::realPath)) {
            is OutsideApps.Added.Done -> update(added.list)
            OutsideApps.Added.Already -> notice = OutsideNotice.Already
            OutsideApps.Added.BadPath -> notice = OutsideNotice.NotAProgram
            OutsideApps.Added.Full -> notice = OutsideNotice.Full
        }
    }

    // The merged lists: a running program takes its shortcut's name, and is not offered twice.
    val merged = remember(runningLoad, installedLoad) {
        val running = runningLoad.readyOrNull()
        val installed = installedLoad.readyOrNull()
        val catalog = ProgramCatalog.of(running.orEmpty(), installed.orEmpty())
        (if (running == null) runningLoad else Load.Ready(catalog.running)) to
            (if (installed == null) installedLoad else Load.Ready(catalog.installed))
    }

    OutsideAppsContent(
        state = OutsideAppsState(
            chosen = chosen,
            running = merged.first,
            installed = merged.second,
            missing = missing,
            query = query,
            tunnelMode = tunnelMode,
            moduleLine = moduleLine,
            connected = connected,
            changed = changed,
            notice = notice
        ),
        actions = OutsideAppsActions(
            onBack = { onClose(changed) },
            onQueryChange = { query = it; notice = null },
            onToggleProgram = { program ->
                if (ProgramPicker.isChosen(chosen, program)) update(OutsideApps.remove(chosen, program.path))
                else addChosen(program.path, folder = false, label = program.name)
            },
            onSetEnabled = { app, on -> update(OutsideApps.setEnabled(chosen, app.path, on)) },
            onRemove = { app -> update(OutsideApps.remove(chosen, app.path)) },
            onChooseFile = {
                scope.launch { chooseFile()?.let { addChosen(it.absolutePath, folder = false, label = "") } }
            },
            onChooseFolder = {
                scope.launch { chooseFolder()?.let { addChosen(it.absolutePath, folder = true, label = "") } }
            }
        )
    )
}

private fun exists(path: String): Boolean = runCatching { Files.exists(Path.of(path)) }.getOrDefault(true)

private fun <T> Load<List<T>>.readyOrEmpty(): List<T> = if (this is Load.Ready) items else emptyList()

private fun <T> Load<List<T>>.readyOrNull(): List<T>? = if (this is Load.Ready) items else null
