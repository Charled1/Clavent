package dev.clavent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.engine.Evidence
import dev.clavent.engine.ContextBudget
import dev.clavent.engine.ModelLimits
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.Support
import dev.clavent.engine.nonStandardPath
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.RowDivider
import dev.clavent.ui.theme.Space
import java.net.URI
import java.text.DateFormat
import java.util.Date

internal fun Evidence?.sourceRes(): Int =
    when (this) {
        Evidence.PROVIDER -> R.string.profile_provider
        Evidence.KNOWN_FAMILY -> R.string.profile_family_short
        Evidence.LIVE_PROBE -> R.string.profile_live
        Evidence.USER_OVERRIDE -> R.string.profile_manual
        null -> R.string.profile_missing
    }

@Composable
internal fun ModelProfile41Content(
    model: ProfileModel,
    actions: ProfileActions,
    busy: Boolean = false,
    message: String? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ProfileHeader(model.route.model, model.provider, actions.back, mono = true)
        ProfileFacts(model)
        message?.let { ProfileCaption(it) }
        Group(stringResource(R.string.profile_profile)) {
            profileFeatures(model).forEachIndexed { index, feature ->
                if (index > 0) RowDivider()
                FindingRow(model, feature, busy) { actions.probe(model.route, feature) }
            }
        }
        Group(stringResource(R.string.profile_override), footer = stringResource(R.string.profile_explain)) {
            Column(Modifier.padding(Space.lg)) {
                profileFeatures(model).sortedBy { it != ModelFeature.VISION }.forEach { feature ->
                    OverrideRow(model, feature, actions)
                }
            }
        }
        val button = Modifier.fillMaxWidth().heightIn(min = 50.dp)
        CpButton(
            stringResource(if (busy) R.string.model_fetching else R.string.profile_profile_scan),
            onClick = actions.scan,
            modifier = button,
            enabled = !busy,
            primary = false,
        )
    }
}

// Speech rows belong to specialist endpoints; a chat model's profile (Stitch 41c) omits them
// unless the provider, a probe or the user has said anything about them.
internal fun profileFeatures(model: ProfileModel): List<ModelFeature> {
    val known =
        ModelFeature.entries.filter { feature ->
            feature != ModelFeature.STT && feature != ModelFeature.TTS ||
                feature in model.profile.advertised || feature in model.profile.probes ||
                feature in model.profile.overrides
        }
    val order =
        listOf(
            ModelFeature.CHAT,
            ModelFeature.TOOLS,
            ModelFeature.VISION,
            ModelFeature.EMBEDDING,
            ModelFeature.REASONING,
            ModelFeature.IMAGE,
            ModelFeature.VIDEO,
            ModelFeature.STT,
            ModelFeature.TTS,
        )
    return known.sortedBy { order.indexOf(it) }
}

@Composable
private fun ProfileFacts(model: ProfileModel) {
    val endpoint = runCatching { URI(model.endpoint) }.getOrNull()
    val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    val date = model.profile.scannedAt?.let { format.format(Date(it)) }
    Column(Modifier.profilePanel().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (endpoint?.host != null && endpoint.userInfo == null) {
            ProfileCaption(stringResource(R.string.profile_endpoint))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    endpoint.rawAuthority + endpoint.rawPath,
                    Modifier.weight(1f, fill = false),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (nonStandardPath(model.endpoint)) ProfileBadge(stringResource(R.string.profile_path))
            }
        }
        model.profile.contextTokens?.let {
            TokenFact(R.string.profile_context, it)
        }
        if (!model.profile.specialist && (model.profile.contextTokens != null || model.profile.outputTokens != null)) {
            val budget = ContextBudget.forModel(ModelLimits(model.profile.contextTokens, model.profile.outputTokens))
            TokenFact(R.string.profile_reply_limit, budget.reply)
            TokenFact(R.string.profile_headroom, budget.headroom)
        }
        date?.let { FactRow(R.string.profile_last, it, false) }
    }
}

@Composable
private fun TokenFact(
    label: Int,
    tokens: Int,
) {
    FactRow(label, pluralStringResource(R.plurals.profile_tokens, tokens, tokens), true)
}

@Composable
private fun FactRow(
    label: Int,
    value: String,
    mono: Boolean,
) {
    HorizontalDivider(color = Cp.colors.border)
    Row(verticalAlignment = Alignment.CenterVertically) {
        ProfileCaption(stringResource(label), Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = if (mono) FontFamily.Monospace else null)
    }
}

@Composable
private fun FindingRow(
    model: ProfileModel,
    feature: ModelFeature,
    busy: Boolean,
    probe: () -> Unit,
) {
    val c = Cp.colors
    val finding = model.finding(feature)
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(feature.titleRes()), style = MaterialTheme.typography.bodyMedium)
            if (finding.state == Support.UNKNOWN && (feature.capability == null || model.chatApi)) {
                CpButton(stringResource(R.string.profile_now), onClick = probe, enabled = !busy, primary = false)
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (finding.state) {
                Support.YES -> {
                    val tint = if (finding.source == Evidence.KNOWN_FAMILY) c.accent else c.success
                    ProfileBadge(stringResource(R.string.profile_yes), tint, tint.copy(alpha = 0.12f))
                }
                Support.NO -> ProfileBadge(stringResource(R.string.profile_no))
                Support.UNKNOWN -> ProfileBadge(stringResource(R.string.profile_unknown), c.onWarnSoft, c.warnSoft)
            }
            ProfileCaption(stringResource(finding.source.sourceRes()).lowercase())
        }
    }
}

@Composable
private fun OverrideRow(
    model: ProfileModel,
    feature: ModelFeature,
    actions: ProfileActions,
) {
    val title = stringResource(if (feature == ModelFeature.VISION) R.string.profile_sees else feature.titleRes())
    val checked = model.finding(feature).state == Support.YES
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (feature in model.profile.overrides) {
            TextButton(onClick = { actions.override(feature, null) }) { Text(stringResource(R.string.profile_reset)) }
        }
        CpSwitch(checked = checked, onCheckedChange = { actions.override(feature, it) })
    }
}
