package dev.clavent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.engine.Capability
import dev.clavent.engine.DshRoute
import dev.clavent.engine.routeKey
import dev.clavent.ui.settings.AskChoice
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSearchField
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page

/** One question: who does this work. Everything a model can be chosen for is asked here. */
internal data class ModelChoiceUi(
    val target: PickerTarget,
    /** Who does it now; null when nobody was chosen for it. */
    val now: DshRoute?,
    val sections: List<ChoiceSection>,
    /** The one whose line stands open. */
    val open: DshRoute? = null,
    val testing: Boolean = false,
    val testLine: String? = null,
    /** Why the open one may not be taken, or what to know before it is. */
    val warning: String? = null,
    val canUse: Boolean = true,
)

internal data class ModelChoiceActs(
    val back: () -> Unit = {},
    val open: (DshRoute?) -> Unit = {},
    val use: () -> Unit = {},
    val nobody: () -> Unit = {},
    val test: () -> Unit = {},
    val about: (DshRoute) -> Unit = {},
)

@Composable
internal fun questionOf(target: PickerTarget): String =
    when (target) {
        PickerTarget.Main -> stringResource(R.string.model_ask_main)
        PickerTarget.Light -> stringResource(R.string.mc_q_light)
        PickerTarget.Vision -> stringResource(R.string.mc_q_vision)
        PickerTarget.Helpers -> stringResource(R.string.mc_q_helpers)
        is PickerTarget.Backup -> stringResource(R.string.mc_q_backup, target.slot + 1)
        is PickerTarget.CapabilityKind ->
            stringResource(
                when (target.capability) {
                    Capability.IMAGE -> R.string.mc_q_image
                    Capability.VIDEO -> R.string.mc_q_video
                    Capability.SPEECH_TO_TEXT -> R.string.mc_q_stt
                    Capability.TEXT_TO_SPEECH -> R.string.mc_q_tts
                    Capability.EMBEDDING -> R.string.mc_q_memory
                },
            )
    }

/** What happens when nobody is chosen; null where somebody has to be. */
private fun nobodyRes(target: PickerTarget): Int? =
    when (target) {
        PickerTarget.Main, is PickerTarget.Backup -> null
        PickerTarget.Light, PickerTarget.Vision, PickerTarget.Helpers -> R.string.mc_none_main
        is PickerTarget.CapabilityKind ->
            if (target.capability == Capability.IMAGE || target.capability == Capability.VIDEO) R.string.mc_none else R.string.mc_none_phone
    }

@Composable
internal fun ModelChoicePage(
    ui: ModelChoiceUi,
    acts: ModelChoiceActs,
) {
    var query by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(emptySet<String>()) }
    var at by remember { mutableStateOf<String?>(null) }
    val found = remember(ui.sections, query) { searched(ui.sections, query) }
    Column(Modifier.fillMaxSize().page().systemBarsPadding().imePadding()) {
        CpTopBar(questionOf(ui.target), leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), acts.back, tint = Cp.colors.labelPrimary) })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.page, end = Space.page, bottom = Space.xxl)) {
            item("top") {
                ui.now?.let { MoneyText(stringResource(R.string.mc_now, it.model), Modifier.padding(top = Space.xs, bottom = Space.md)) }
                CpSearchField(query, { query = it }, stringResource(R.string.model_picker_search_hint))
                if (query.isBlank()) {
                    nobodyRes(ui.target)?.let { AskChoice(stringResource(it), null, ui.now == null, last = true, onPick = acts.nobody) }
                }
                if (found.isEmpty()) MoneyNote(stringResource(R.string.model_picker_no_match))
            }
            found.forEach { section -> choices(section, ui, acts, section.key in shown || query.isNotBlank(), at, { at = it }) { shown = shown + section.key } }
        }
    }
}

private fun LazyListScope.choices(
    section: ChoiceSection,
    ui: ModelChoiceUi,
    acts: ModelChoiceActs,
    all: Boolean,
    at: String?,
    onAt: (String) -> Unit,
    onAll: () -> Unit,
) {
    val few = if (section.kind == ChoiceKind.CANNOT) 0 else FEW
    val rows = if (all) section.rows else section.rows.take(few)
    item(section.key) {
        Column(Modifier.fillMaxWidth().padding(top = Space.xxl)) {
            Text(titleOf(section), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
            if (section.kind == ChoiceKind.UNKNOWN) MoneyNote(stringResource(R.string.mc_unknown_text))
        }
    }
    items(rows, key = { section.key + "/" + routeKey(it.route) }) { row ->
        // The same model can stand in two places; the one that was tapped opens.
        val open = ui.open == row.route && section.key == (at ?: ui.sections.first { s -> s.rows.any { it.route == row.route } }.key)
        ChoiceLine(row, section.kind, ui, acts, open) {
            onAt(section.key)
            acts.open(row.route.takeUnless { open })
        }
    }
    if (rows.size < section.rows.size) {
        item(section.key + "/all") { MoneyGo(stringResource(R.string.mc_all, section.rows.size), Modifier, onClick = onAll) }
    }
}

@Composable
private fun titleOf(section: ChoiceSection): String =
    when (section.kind) {
        ChoiceKind.RECENT -> stringResource(R.string.mc_recent)
        ChoiceKind.SERVICE -> section.title
        ChoiceKind.CAN -> stringResource(R.string.mc_yes)
        ChoiceKind.UNKNOWN -> stringResource(R.string.mc_unknown)
        ChoiceKind.CANNOT -> stringResource(R.string.mc_no)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceLine(
    row: ChoiceRow,
    kind: ChoiceKind,
    ui: ModelChoiceUi,
    acts: ModelChoiceActs,
    open: Boolean,
    onTap: () -> Unit,
) {
    val words =
        listOfNotNull(
            row.service.takeIf { kind != ChoiceKind.SERVICE },
            if (ModelTag.FREE in row.tags) stringResource(R.string.model_tag_free) else null,
            if (ModelTag.VISION in row.tags) stringResource(R.string.model_tag_vision) else null,
            if (ModelTag.NO_TOOLS in row.tags) stringResource(R.string.mc_no_tools) else null,
        ).joinToString(", ")
    val now = row.route == ui.now
    Column(Modifier.fillMaxWidth()) {
        AskChoice(row.route.model, words.ifBlank { null }, now, last = true, onPick = onTap)
        if (open) {
            ui.warning?.let { MoneyNote(it) }
            val said = if (ui.testing) stringResource(R.string.capability_testing) else ui.testLine
            said?.let { MoneyNote(it) }
            FlowRow(
                Modifier.padding(vertical = Space.md),
                horizontalArrangement = Arrangement.spacedBy(Space.md),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (!now) CpButton(stringResource(R.string.mc_use), acts.use, enabled = ui.canUse && !ui.testing)
                CpButton(stringResource(R.string.profile_try), acts.test, primary = false, enabled = !ui.testing)
                if (row.known) MoneyGo(stringResource(R.string.mc_about), Modifier) { acts.about(row.route) }
            }
        }
        HorizontalDivider(color = Cp.colors.border)
    }
}

/** How many of a section stand open before the rest is asked for. */
private const val FEW = 6
