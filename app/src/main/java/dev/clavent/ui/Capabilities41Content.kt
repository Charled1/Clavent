package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.Support
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.SectionHeader
import dev.clavent.ui.theme.TitledSection

internal data class CapabilityPage41(
    val models: List<ProfileModel>,
    val assigned: Map<ModelFeature, DshRoute>,
    val names: Map<String, String>,
    val busy: Boolean = false,
    val message: String? = null,
)

internal data class ProfileActions(
    val back: () -> Unit,
    val scan: () -> Unit,
    val probe: (DshRoute, ModelFeature) -> Unit,
    val pick: (PickerTarget) -> Unit,
    val detail: (DshRoute) -> Unit,
    val apply: () -> Unit,
    val override: (ModelFeature, Boolean?) -> Unit,
)

@Composable
internal fun ProfileHeader(
    name: String,
    subtitle: String,
    back: () -> Unit,
    mono: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) { Icon(CpIcons.ArrowBack, stringResource(R.string.profile_back)) }
        Column {
            val family = if (mono) FontFamily.Monospace else null
            Text(name, style = MaterialTheme.typography.titleLarge, fontFamily = family)
            ProfileCaption(subtitle)
        }
    }
}

@Composable
internal fun ProfileCaption(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
}

@Composable
internal fun ProfileBadge(
    text: String,
    tint: Color = Cp.colors.labelSecondary,
    fill: Color = Cp.colors.bgLayer2,
    border: Color = Cp.colors.border,
) {
    Text(
        text,
        Modifier
            .background(fill, CircleShape)
            .border(1.dp, border, CircleShape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelSmall,
        color = tint,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun Modifier.profilePanel(
    fill: Color = Cp.colors.bgLayer1,
    edge: Color = Cp.colors.border,
): Modifier {
    val shape = RoundedCornerShape(24.dp)
    return fillMaxWidth().clip(shape).background(fill).border(1.dp, edge, shape)
}

@Composable
internal fun Capabilities41Content(
    page: CapabilityPage41,
    actions: ProfileActions,
) {
    val c = Cp.colors
    val scanned = page.models.filter { it.profile.scannedAt != null }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val subtitle = stringResource(R.string.profile_subtitle)
        ProfileHeader(stringResource(R.string.capability_title), subtitle, actions.back)
        Row(Modifier.profilePanel().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (scanned.isNotEmpty()) Box(Modifier.size(10.dp).background(c.success, CircleShape))
            val providers = scanned.distinctBy { it.route.provider }.size
            val models = pluralStringResource(R.plurals.profile_scan_models, scanned.size, scanned.size)
            val sources = pluralStringResource(R.plurals.profile_scan_providers, providers, providers)
            val count = stringResource(R.string.profile_scan, models, sources)
            ProfileCaption(count, Modifier.weight(1f).padding(start = 8.dp))
            TextButton(onClick = actions.scan, enabled = !page.busy && page.models.isNotEmpty()) {
                val label = stringResource(if (page.busy) R.string.model_fetching else R.string.profile_rescan)
                Text(label, color = c.accent)
            }
        }
        page.message?.let { ProfileCaption(it) }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader(stringResource(R.string.capability_title))
            ProfileCaption(stringResource(R.string.profile_automatic))
        }
        assignedFeatures.forEach { feature -> CapabilityCard41(feature, page, actions) }
        ProfileLegend()
        CpButton(
            stringResource(R.string.profile_apply),
            onClick = actions.apply,
            modifier = Modifier.fillMaxWidth(),
            enabled = !page.busy && recommendations(page.models).isNotEmpty(),
        )
    }
}

/** Made only by a provider; the phone has no way of its own. */
private val onlyRemote = setOf(ModelFeature.IMAGE, ModelFeature.VIDEO)

private fun featureIcon(feature: ModelFeature) =
    when (feature) {
        ModelFeature.CHAT -> CpIcons.Chat
        ModelFeature.VISION -> CpIcons.Eye
        ModelFeature.EMBEDDING -> CpIcons.Database
        ModelFeature.STT -> CpIcons.Mic
        ModelFeature.TTS -> CpIcons.Volume
        else -> CpIcons.Sparkles
    }

@Composable
private fun CapabilityCard41(
    feature: ModelFeature,
    page: CapabilityPage41,
    actions: ProfileActions,
) {
    val c = Cp.colors
    val route = page.assigned[feature]
    val sections = profileSections(page.models, feature)
    val count = sections[Support.YES].orEmpty().size
    val title = stringResource(feature.roleRes())
    Row(
        Modifier.profilePanel().clickable { actions.pick(feature.target()) }.heightIn(min = 74.dp).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            featureIcon(feature),
            null,
            Modifier.size(40.dp).background(c.bgLayer2, RoundedCornerShape(15.dp)).padding(10.dp),
            tint = c.accent,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            AssignedModel(feature, route, page, actions)
        }
        ProfileCaption(stringResource(R.string.profile_count, count))
    }
    val unknown = sections[Support.UNKNOWN].orEmpty()
    val example = profileNotice(unknown, route, feature)
    if (example != null) {
        val test = { actions.probe(example.route, feature) }
        Row(
            Modifier
                .profilePanel(c.warnSoft, c.warn)
                .clickable(enabled = !page.busy, onClick = test)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.profile_notice, example.route.model, title.lowercase()),
                Modifier.weight(1f).padding(vertical = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = c.onWarnSoft,
            )
            CpButton(stringResource(R.string.profile_try), onClick = test, enabled = !page.busy, primary = false)
        }
    }
}

@Composable
private fun AssignedModel(
    feature: ModelFeature,
    route: DshRoute?,
    page: CapabilityPage41,
    actions: ProfileActions,
) {
    val local = route == null && feature.capability != null && feature !in onlyRemote
    val fallback = if (local) R.string.profile_local else R.string.capability_unassigned
    val device = if (local) stringResource(R.string.profile_device) else null
    val provider = route?.let { page.names[it.provider] ?: it.provider } ?: device
    val canOpen = route != null && page.models.any { it.route == route }
    androidx.compose.foundation.layout.FlowRow(
        modifier = if (canOpen) Modifier.clickable { actions.detail(requireNotNull(route)) } else Modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            route?.model ?: stringResource(fallback),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
            fontFamily = if (route != null) FontFamily.Monospace else null,
        )
        provider?.let { ProfileBadge(it) }
    }
}

@Composable
private fun ProfileLegend() {
    val c = Cp.colors
    TitledSection(stringResource(R.string.profile_legend)) {
        Column(Modifier.profilePanel().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(R.string.profile_provider, R.string.profile_family, R.string.profile_live).forEach { label ->
                val tint = if (label == R.string.profile_live) c.success else c.accent
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val fill = if (label == R.string.profile_provider) tint else Color.Transparent
                    Box(Modifier.size(10.dp).border(1.dp, tint, CircleShape).background(fill, CircleShape))
                    Text(stringResource(label), style = MaterialTheme.typography.bodySmall)
                }
            }
            HorizontalDivider(color = c.border)
            ProfileCaption(stringResource(R.string.profile_hint))
        }
    }
}
