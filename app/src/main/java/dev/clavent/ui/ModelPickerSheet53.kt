package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSearchField
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.Tag
import java.util.Locale

/** Everything the picker sheet shows: title line, groups, the pending pick and its footers. */
internal data class ModelPickerSheetState(
    val subtitle: String,
    val groups: List<ModelPickerGroupUi>,
    val recent: List<ModelPickerRecentUi>,
    val selectedProviderId: String,
    val selectedModel: String,
    val visionWarning: String?,
    val testLine: String?,
    val testing: Boolean,
    val canTest: Boolean,
    val canApply: Boolean,
    val showClear: Boolean,
    val profilePicker: ProfilePicker? = null,
)

/** The picker's callbacks; the pending pick itself is host state. */
internal data class ModelPickerActions(
    val onDismiss: () -> Unit,
    val onSelect: (providerId: String, model: String) -> Unit,
    val onApply: () -> Unit,
    val onTest: () -> Unit,
    val onClear: () -> Unit,
    val onProfile: (ProfileModel) -> Unit = {},
    val onProbe: (ProfileModel) -> Unit = {},
)

/** The shared picker as a modal bottom sheet (Stitch 53b) over the stateless content below. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelPickerSheet(
    state: ModelPickerSheetState,
    actions: ModelPickerActions,
) {
    ModalBottomSheet(
        onDismissRequest = actions.onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Cp.colors.bgLayer1,
    ) {
        ModelPickerSheetContent(state, actions)
    }
}

/** The picker sheet's body (Stitch 53b): search, provider filter, recent + grouped models, footer. */
@Composable
internal fun ModelPickerSheetContent(
    state: ModelPickerSheetState,
    actions: ModelPickerActions,
) {
    val query = remember(state.groups) { mutableStateOf("") }
    var filter by remember(state.groups) { mutableStateOf<String?>(null) }
    val shown = filteredPickerGroups(state.groups, query.value, filter)
    val recentShown =
        if (filter == null && query.value.isBlank()) {
            state.recent.filter { recent ->
                state.groups.any { group ->
                    group.providerId == recent.providerId && recent.model in group.models
                }
            }
        } else {
            emptyList()
        }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        PickerHeader(state.subtitle, actions.onDismiss)
        val picker = state.profilePicker
        if (picker == null) {
            PickerFilters(state.groups, query, filter, { filter = it })
            PickerModelList(state, shown, recentShown, actions)
        } else {
            var supported by remember { mutableStateOf(true) }
            val title = stringResource(picker.feature.roleRes())
            val count = picker.sections[dev.clavent.engine.Support.YES].orEmpty().size
            PickerFilters(
                state.groups,
                query,
                filter,
                {
                    supported = false
                    filter = it
                },
                ProfileFilter(stringResource(R.string.profile_filter, title, count), supported) {
                    supported = true
                    filter = null
                },
            )
            ProfilePickerList(state, actions, shown, supported, Modifier.weight(1f, fill = false))
        }
        PickerFooter(state, actions)
    }
}

/** The sheet header (Stitch 53b): title, the role line under it, and the close button. */
@Composable
private fun PickerHeader(
    subtitle: String,
    onDismiss: () -> Unit,
) {
    val c = Cp.colors
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.model_picker_title),
                style = MaterialTheme.typography.titleLarge,
                color = c.labelPrimary,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelSecondary,
            )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(Space.touch)) {
            Icon(CpIcons.Close, stringResource(R.string.dialog_cancel), tint = c.labelSecondary)
        }
    }
}

/** The search field and provider filter chips (Stitch 53b): Tümü plus one chip per provider. */
@Composable
private fun PickerFilters(
    groups: List<ModelPickerGroupUi>,
    query: androidx.compose.runtime.MutableState<String>,
    filter: String?,
    onFilterChange: (String?) -> Unit,
    profile: ProfileFilter? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        CpSearchField(query.value, { query.value = it }, stringResource(R.string.model_picker_search_hint))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (profile != null) {
                item {
                    CpFilterChip(
                        selected = profile.selected,
                        onClick = profile.choose,
                        label = profile.title,
                    )
                }
            }
            item {
                CpFilterChip(
                    selected = filter == null && profile?.selected != true,
                    onClick = { onFilterChange(null) },
                    label =
                        if (profile == null) {
                            stringResource(R.string.model_picker_all)
                        } else {
                            stringResource(R.string.profile_all, groups.sumOf { it.models.size })
                        },
                )
            }
            items(groups, key = { it.providerId }) { group ->
                CpFilterChip(
                    selected = filter == group.providerId,
                    onClick = { onFilterChange(if (filter == group.providerId) null else group.providerId) },
                    label = "${group.title} ${group.models.size}",
                )
            }
        }
    }
}

/** The grouped model list (Stitch 53b): recent first when unfiltered, then one group per provider. */
@Composable
private fun PickerModelList(
    state: ModelPickerSheetState,
    shown: List<ModelPickerGroupUi>,
    recentShown: List<ModelPickerRecentUi>,
    actions: ModelPickerActions,
) {
    if (shown.isEmpty() && recentShown.isEmpty()) {
        Text(
            stringResource(R.string.model_picker_no_match),
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.labelTertiary,
        )
        return
    }
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = SHEET_LIST_MAX_HEIGHT),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        if (recentShown.isNotEmpty()) {
            item(key = "recent-title") {
                PickerGroupTitle(stringResource(R.string.model_picker_recent_section))
            }
            items(recentShown, key = { "recent-${it.providerId}-${it.model}" }) { recent ->
                PickerModelRow(
                    model = recent.model,
                    providerTitle = recent.providerTitle,
                    visionCapable = recent.visionCapable,
                    selected =
                        state.selectedProviderId == recent.providerId && state.selectedModel == recent.model,
                    onClick = { actions.onSelect(recent.providerId, recent.model) },
                )
            }
        }
        shown.forEach { group ->
            item(key = "group-${group.providerId}") {
                PickerGroupTitle(group.title)
            }
            items(group.models, key = { model -> "${group.providerId}-$model" }) { model ->
                val capable =
                    dev.clavent.engine.ModelVision.resolve(model, group.visionCapable, group.visionByModel)
                PickerModelRow(
                    model = model,
                    providerTitle = null,
                    visionCapable = capable == true,
                    selected = state.selectedProviderId == group.providerId && state.selectedModel == model,
                    onClick = { actions.onSelect(group.providerId, model) },
                )
            }
        }
    }
}

private val SHEET_LIST_MAX_HEIGHT = 420.dp

/** The sheet footer (Stitch 53b): vision warning, test line, test/clear/apply. */
@Composable
private fun PickerFooter(
    state: ModelPickerSheetState,
    actions: ModelPickerActions,
) {
    val c = Cp.colors
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        state.visionWarning?.let { warning ->
            Text(warning, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
        if (state.testing) {
            Text(stringResource(R.string.capability_testing), style = MaterialTheme.typography.bodySmall)
        }
        state.testLine?.let { line ->
            Text(line, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = Space.touch),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            if (state.canTest) {
                TextButton(onClick = actions.onTest, enabled = !state.testing) {
                    Text(stringResource(R.string.model_test))
                }
            }
            if (state.showClear) {
                TextButton(onClick = actions.onClear, enabled = !state.testing) {
                    Text(stringResource(R.string.dsh_backup_remove))
                }
            }
            Box(Modifier.weight(1f))
            CpButton(
                stringResource(R.string.model_picker_apply),
                onClick = actions.onApply,
                enabled = state.canApply && !state.testing,
            )
        }
    }
}

/** A provider group's caption inside the picker (Stitch 53b): the name in small caps. */
@Composable
private fun PickerGroupTitle(title: String) {
    Text(
        title.uppercase(Locale.ROOT),
        Modifier.padding(top = Space.sm),
        style = MaterialTheme.typography.labelMedium,
        color = Cp.colors.labelTertiary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** One pickable model (Stitch 53b): mono id, its provider word when recent, tags, radio mark. */
@Composable
private fun PickerModelRow(
    model: String,
    providerTitle: String?,
    visionCapable: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Space.touch)
            .clip(Radius.xl)
            .background(if (selected) c.accentSoft else c.bgModule)
            .then(if (selected) Modifier.border(1.dp, c.accent, Radius.xl) else Modifier)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Space.lg, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(
            model,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        providerTitle?.let { title ->
            Text(
                title,
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        modelTags(model, visionCapable).forEach { tag ->
            Tag(
                text =
                    stringResource(
                        when (tag) {
                            ModelTag.FREE -> R.string.model_tag_free
                            ModelTag.VISION -> R.string.model_tag_vision
                        },
                    ),
                tone = if (tag == ModelTag.FREE) c.accentText else c.labelSecondary,
            )
        }
        PickerRadio(selected)
    }
}

/** The radio mark at a model row's right edge (Stitch 53b): ringed, filled when selected. */
@Composable
internal fun PickerRadio(selected: Boolean) {
    val c = Cp.colors
    Box(
        Modifier
            .size(24.dp)
            .clip(CircleShape)
            .border(2.dp, if (selected) c.accentText else c.labelTertiary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(c.accentText))
        }
    }
}
