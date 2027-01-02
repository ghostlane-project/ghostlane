package org.olcbox.app.ui.features.home.rules

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.group_block
import multiplatform_app.sharedui.generated.resources.group_directly
import multiplatform_app.sharedui.generated.resources.own_add
import multiplatform_app.sharedui.generated.resources.own_add_label
import multiplatform_app.sharedui.generated.resources.own_bad
import multiplatform_app.sharedui.generated.resources.own_empty
import multiplatform_app.sharedui.generated.resources.own_full
import multiplatform_app.sharedui.generated.resources.own_gone
import multiplatform_app.sharedui.generated.resources.own_local
import multiplatform_app.sharedui.generated.resources.own_remove
import multiplatform_app.sharedui.generated.resources.own_title
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.ui.components.kit.PkIconButton
import org.olcbox.app.ui.components.kit.PkNameLine
import org.olcbox.app.ui.components.kit.PkPageList
import org.olcbox.app.ui.components.kit.pkHighlight
import org.olcbox.app.ui.components.marks.MarkTile
import org.olcbox.app.ui.components.marks.Marks
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette

/** One site of the person's own, as the page lists it. */
@Immutable
data class OwnSiteRow(
    val site: String,
    val to: GroupTarget,
    /** Its server or group left the list: the site goes as the list says meanwhile. */
    val gone: Boolean
)

/** Why a typed site was not taken. */
enum class SiteRefusal { BAD, LOCAL, FULL }

/** What of [typed] can be a site of the person's own, in the spelling it is kept in, or why it cannot. */
fun typedSite(typed: String, own: List<OwnSite>): Pair<String?, SiteRefusal?> {
    val rule = RoutingRule.parse(typed) ?: return null to SiteRefusal.BAD
    if (isLocal(rule.text)) return null to SiteRefusal.LOCAL
    if (own.size >= OwnSite.PER_LIST && own.none { it.site == rule.text }) return null to SiteRefusal.FULL
    return rule.text to null
}

/** "Your sites". */
@Composable
fun OwnSitesPage(
    sites: List<OwnSiteRow>,
    pending: Pending?,
    onBack: () -> Unit,
    /** Opens the ways for what was typed; says why not where it cannot be a site. */
    onAdd: (String) -> SiteRefusal?,
    onSite: (String) -> Unit,
    onRemove: (String) -> Unit,
    onApply: () -> Unit
) {
    var typed by rememberSaveable { mutableStateOf("") }
    var refusal by rememberSaveable { mutableStateOf<SiteRefusal?>(null) }
    fun known() = RoutingRule.parse(typed)?.text.let { site -> sites.any { it.site == site } }
    fun add() {
        if (typed.isBlank()) return
        refusal = onAdd(typed)
        if (refusal == null && known()) typed = ""
    }
    // What was typed stays until it is one of the sites: a sheet waved away with no choice loses nothing.
    LaunchedEffect(sites) { if (known()) typed = "" }
    RulesPage(stringResource(Res.string.own_title), pending, onBack, onApply) { modifier ->
        PkPageList(
            margin = 16.dp,
            modifier = modifier,
            below = 16.dp,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "\u0000add") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val message = when (refusal) {
                        SiteRefusal.BAD -> stringResource(Res.string.own_bad)
                        SiteRefusal.LOCAL -> stringResource(Res.string.own_local)
                        SiteRefusal.FULL -> stringResource(Res.string.own_full, OwnSite.PER_LIST)
                        null -> null
                    }
                    OutlinedTextField(
                        value = typed,
                        onValueChange = {
                            typed = it
                            refusal = null
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        isError = message != null,
                        label = { Text(stringResource(Res.string.own_add_label)) },
                        supportingText = message?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { add() }),
                        modifier = Modifier.weight(1f)
                    )
                    PkIconButton(
                        icon = Icons.Rounded.Add,
                        contentDescription = stringResource(Res.string.own_add),
                        onClick = { add() },
                        size = 44,
                        corner = 12,
                        touch = 48
                    )
                }
            }
            if (sites.isEmpty()) {
                item(key = "\u0000empty") { Empty(stringResource(Res.string.own_empty)) }
            }
            items(sites, key = { it.site }) { row -> OwnLine(row, onSite, onRemove) }
        }
    }
}

@Composable
private fun OwnLine(row: OwnSiteRow, onSite: (String) -> Unit, onRemove: (String) -> Unit) {
    val palette = LocalPkPalette.current
    val shape = RoundedCornerShape(12.dp)
    val way = when (val to = row.to) {
        is GroupTarget.Direct -> stringResource(Res.string.group_directly)
        is GroupTarget.Block -> stringResource(Res.string.group_block)
        else -> shownServer(to.name)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(
                    interactionSource = null,
                    indication = pkHighlight(shape),
                    role = Role.Button
                ) { onSite(row.site) }
                .heightIn(min = 56.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MarkTile(Marks.ofSite(row.site), 36.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                PkNameLine(
                    modifier = Modifier.fillMaxWidth(),
                    nameLines = 3,
                    name = {
                        Text(
                            text = row.site,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    end = {
                        Text(
                            text = way,
                            style = MaterialTheme.typography.bodyMedium,
                            color = when {
                                row.gone -> palette.textMuted
                                row.to is GroupTarget.Direct -> palette.accent2
                                row.to is GroupTarget.Block -> palette.danger
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                )
                if (row.gone) {
                    Text(
                        text = stringResource(Res.string.own_gone, shownServer(row.to.name)),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.danger
                    )
                }
            }
        }
        PkIconButton(
            icon = PkIcons.Delete,
            contentDescription = stringResource(Res.string.own_remove, row.site),
            onClick = { onRemove(row.site) },
            size = 32,
            corner = 9,
            touch = 44
        )
    }
}
