package dev.clavent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.engine.DshRoute
import dev.clavent.engine.Evidence
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.Support
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.SectionHeader

internal class ProfilePicker(
    val feature: ModelFeature,
    models: List<ProfileModel>,
) {
    val sections = profileSections(models, feature)
}

internal class ProfileFilter(
    val title: String,
    val selected: Boolean,
    val choose: () -> Unit,
)

@Composable
internal fun ProfilePickerList(
    state: ModelPickerSheetState,
    actions: ModelPickerActions,
    shown: List<ModelPickerGroupUi>,
    supported: Boolean,
    modifier: Modifier,
) {
    val picker = requireNotNull(state.profilePicker)
    var expanded by remember(supported) { mutableStateOf(!supported) }
    val routes = shown.flatMap { group -> group.models.map { DshRoute(group.providerId, it) } }.toSet()
    val title = stringResource(picker.feature.roleRes())
    val sections = picker.sections.mapValues { (_, rows) -> rows.filter { it.route in routes } }
    val fallback = shown.filter { it.providerId == LOCAL_PROVIDER_CONST || it.providerId == DshRoute.DEFAULT.provider }
    LazyColumn(modifier.fillMaxWidth().heightIn(max = 570.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (routes.isEmpty()) item { ProfileCaption(stringResource(R.string.model_picker_no_match)) }
        Support.entries.sortedBy { it == Support.NO }.forEach { support ->
            val rows = sections[support].orEmpty()
            if (rows.isNotEmpty()) {
                item {
                    when (support) {
                        Support.YES -> SectionHeader(stringResource(R.string.profile_fit))
                        Support.UNKNOWN -> {
                            Column {
                                SectionHeader(stringResource(R.string.profile_unknown_header))
                                ProfileCaption(stringResource(R.string.profile_unknown_hint, title))
                            }
                        }
                        Support.NO ->
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(pluralStringResource(R.plurals.profile_unsupported, rows.size, title, rows.size))
                                Icon(CpIcons.ChevronDown, null)
                            }
                    }
                }
                if (support != Support.NO || expanded) {
                    items(rows) { row -> ProfilePickRow(row, picker.feature, state, actions) }
                }
            }
        }
        items(fallback) { group ->
            TextButton(onClick = { actions.onSelect(group.providerId, group.models.first()) }) {
                Text(group.title)
                PickerRadio(state.selectedProviderId == group.providerId)
            }
        }
    }
}

@Composable
private fun ProfilePickRow(
    row: ProfileModel,
    feature: ModelFeature,
    state: ModelPickerSheetState,
    actions: ModelPickerActions,
) {
    val selected = state.selectedProviderId == row.route.provider && state.selectedModel == row.route.model
    val c = Cp.colors
    val finding = row.fits(feature)
    val unknown = finding.state == Support.UNKNOWN
    Row(
        Modifier
            .profilePanel(c.bgLayer2, if (selected) c.accent else c.border)
            .clickable { actions.onSelect(row.route.provider, row.route.model) }
            .heightIn(min = 74.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(row.route.model, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
            ProfileCaption(row.provider)
        }
        Box(Modifier.clickable(onClickLabel = stringResource(R.string.profile_profile)) { actions.onProfile(row) }) {
            val tint =
                when {
                    unknown -> c.warn
                    finding.source == Evidence.LIVE_PROBE -> c.success
                    else -> c.accent
                }
            val text = stringResource(if (unknown) R.string.profile_unknown else finding.source.sourceRes())
            val filled = finding.source == Evidence.PROVIDER
            ProfileBadge(text.lowercase(), if (filled) c.bgBase else tint, if (filled) tint else c.bgLayer2, tint)
        }
        if (unknown) {
            CpButton(
                stringResource(R.string.profile_try),
                onClick = { actions.onProbe(row) },
                enabled = !state.testing,
                primary = false,
            )
        } else {
            PickerRadio(selected)
        }
    }
}
