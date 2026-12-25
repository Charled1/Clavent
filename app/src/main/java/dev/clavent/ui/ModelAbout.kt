package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.engine.ContextBudget
import dev.clavent.engine.Evidence
import dev.clavent.engine.Finding
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelLimits
import dev.clavent.engine.Support
import dev.clavent.ui.settings.compactCount
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordChoices
import java.net.URI
import java.text.DateFormat
import java.util.Date

internal data class ModelAboutActs(
    val back: () -> Unit = {},
    val probe: (ModelFeature) -> Unit = {},
    /** The user knows better; null takes the word back. */
    val told: (ModelFeature, Boolean?) -> Unit = { _, _ -> },
    val scan: () -> Unit = {},
)

private fun ModelFeature.doesRes(): Int =
    when (this) {
        ModelFeature.CHAT -> R.string.ma_chat
        ModelFeature.TOOLS -> R.string.ma_tools
        ModelFeature.VISION -> R.string.ma_vision
        ModelFeature.EMBEDDING -> R.string.ma_memory
        ModelFeature.STT -> R.string.ma_stt
        ModelFeature.TTS -> R.string.ma_tts
        ModelFeature.IMAGE -> R.string.ma_image
        ModelFeature.VIDEO -> R.string.ma_video
        ModelFeature.REASONING -> R.string.ma_reason
    }

/** Speech belongs to models made for it; any other says nothing of it unless something is known. */
internal fun profileFeatures(model: ProfileModel): List<ModelFeature> {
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
    val speech = setOf(ModelFeature.STT, ModelFeature.TTS)
    return order.filter { it !in speech || it in model.profile.advertised || it in model.profile.probes || it in model.profile.overrides }
}

/** What one model can do, how that is known, and the user's own word where it is wrong. */
@Composable
internal fun ModelAbout(
    model: ProfileModel,
    acts: ModelAboutActs,
    busy: Boolean = false,
    message: String? = null,
) = FormBody(model.route.model, acts.back) {
    val features = profileFeatures(model)
    val does = features.filter { model.finding(it).state == Support.YES }.map { stringResource(it.doesRes()) }
    MoneyHeadline(if (does.isEmpty()) stringResource(R.string.ma_none) else stringResource(R.string.ma_does, does.joinToString(", ")).replaceFirstChar { it.uppercase() })
    if (busy) MoneyNote(stringResource(R.string.capability_testing)) else message?.let { MoneyNote(it) }
    var open by remember { mutableStateOf<ModelFeature?>(null) }
    Column(Modifier.padding(top = Space.md)) {
        features.forEach { feature ->
            val finding = model.finding(feature)
            val canTry = finding.state == Support.UNKNOWN && (feature.capability == null || model.chatApi) && !busy
            val flip = { open = feature.takeUnless { it == open } }
            MoneyLine(
                stringResource(feature.doesRes()).replaceFirstChar { it.uppercase() },
                known(finding),
                action = if (canTry) stringResource(R.string.profile_try) else null,
                onAction = { acts.probe(feature) },
                onClick = flip,
                last = true,
            )
            if (open == feature) {
                val told = model.profile.overrides[feature]
                WordChoices(
                    listOf(R.string.ma_told_yes, R.string.ma_told_no, R.string.ma_told_nothing).map { stringResource(it) },
                    when (told) {
                        true -> 0
                        false -> 1
                        null -> 2
                    },
                    Modifier.padding(start = Space.lg),
                ) {
                    acts.told(feature, listOf(true, false, null)[it])
                    open = null
                }
            }
            HorizontalDivider(color = Cp.colors.border)
        }
    }
    MoneySection(stringResource(R.string.ma_more)) {
        MoneyNote(stringResource(R.string.ma_service, model.provider))
        val endpoint = runCatching { URI(model.endpoint) }.getOrNull()
        if (endpoint?.host != null && endpoint.userInfo == null) MoneyNote(endpoint.rawAuthority + endpoint.rawPath)
        val profile = model.profile
        if (!profile.specialist && (profile.contextTokens != null || profile.outputTokens != null)) {
            profile.contextTokens?.let { MoneyNote(stringResource(R.string.ma_reads, compactCount(it.toLong()))) }
            val budget = ContextBudget.forModel(ModelLimits(profile.contextTokens, profile.outputTokens))
            MoneyNote(stringResource(R.string.ma_writes, compactCount(budget.reply.toLong())))
        }
        profile.scannedAt?.let { MoneyNote(stringResource(R.string.ma_seen, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)))) }
        if (!busy) MoneyGo(stringResource(R.string.ma_scan), Modifier, onClick = acts.scan)
    }
}

@Composable
private fun known(finding: Finding): String {
    val source =
        when (finding.source) {
            Evidence.PROVIDER -> R.string.ma_src_service
            Evidence.KNOWN_FAMILY -> R.string.ma_src_family
            Evidence.LIVE_PROBE -> R.string.ma_src_tried
            Evidence.USER_OVERRIDE -> R.string.ma_src_told
            null -> null
        }?.let { stringResource(it) }.orEmpty()
    return when (finding.state) {
        Support.YES -> stringResource(R.string.ma_yes, source)
        Support.NO -> stringResource(R.string.ma_no, source)
        Support.UNKNOWN -> stringResource(R.string.ma_unknown)
    }
}
