package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.engine.Capability
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ThinkLevels
import dev.clavent.mcp.ModelRow
import dev.clavent.ui.settings.AskChoice
import dev.clavent.ui.settings.AskSheet
import dev.clavent.ui.settings.PageSaid
import dev.clavent.ui.settings.PlainActs
import dev.clavent.ui.settings.PlainDoor
import dev.clavent.ui.settings.PlainLine
import dev.clavent.ui.settings.PlainState
import dev.clavent.ui.settings.SettingsPart
import dev.clavent.ui.settings.durationText
import dev.clavent.ui.settings.said
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space

/** What the model page says. A role left null is done by the main model. */
internal data class ModelPageUi(
    val main: String,
    /** The models that may write the answers without a look at the whole list: the one that does, the backups, the ones with work behind them. */
    val writers: List<WriterUi>,
    val vision: String?,
    val light: String?,
    val helpers: String? = null,
    /** What the last test of a role said, in the page's own words. */
    val tests: List<String>,
    val effort: String,
    /** What the model that answers can be told about thinking. */
    val thinking: ThinkLevels = ThinkLevels.UNKNOWN,
    val backups: List<BackupSlotUi>,
    val canAddBackup: Boolean,
    val switches: List<FailoverEventUi>,
    val capabilities: List<CapabilityRowUi>,
    val providers: List<ProviderRowUi>,
    /** The services are being asked again what their models can do, and what came of it. */
    val scanning: Boolean = false,
    val scanLine: String? = null,
)

/** A model that can write the answers and how its work of the last thirty days went; null when it has none. */
internal data class WriterUi(
    val provider: String,
    val model: String,
    val work: ModelRow?,
    val chosen: Boolean,
)

/** One backup: its place, its model, where it answers and whether it may answer today. */
internal data class BackupSlotUi(
    val position: Int,
    val model: String,
    val subtitle: String,
    val available: Boolean,
)

/** One other kind of work: what does it now and what its last test said. */
internal data class CapabilityRowUi(
    val capability: Capability,
    val valueText: String,
    val showAssign: Boolean,
    val testLine: String?,
    val testing: Boolean,
)

/** One service: how it stands and how much of today's limit is gone; [near] while little of it is left. */
internal data class ProviderRowUi(
    val id: String,
    val name: String,
    val status: String,
    val needsKey: Boolean,
    val limit: String?,
    val near: Boolean = false,
)

internal data class ModelPageActs(
    val pick: (PickerTarget) -> Unit = {},
    val writer: (WriterUi) -> Unit = {},
    val effort: (String) -> Unit = {},
    val swapBackups: () -> Unit = {},
    val removeBackup: (Int) -> Unit = {},
    val provider: (String) -> Unit = {},
    val addProvider: () -> Unit = {},
    val advice: () -> Unit = {},
    val scan: () -> Unit = {},
    val part: (SettingsPart) -> Unit = {},
    /** The keys of sites and other services, and the small decision model; null where there is no such page (the first setup). */
    val siteKeys: (() -> Unit)? = null,
    val decisions: (() -> Unit)? = null,
)

/** The word of the sentence that was tapped. */
private enum class ModelWord { MAIN, BACKUP, EFFORT }

/**
 * Model (maketler-13): who writes the answers, who steps in and how long it thinks, in one sentence whose words ask one
 * question each; behind two rows the services and the other kinds of work. [ready] says when the main model cannot answer.
 */
@Composable
internal fun ModelPage(
    ui: ModelPageUi,
    acts: ModelPageActs,
    ready: @Composable () -> Unit = {},
    offline: @Composable () -> Unit = {},
) {
    var word by rememberSaveable { mutableStateOf<ModelWord?>(null) }
    val now = ui.thinking.fitting(ui.effort)
    Column(Modifier.fillMaxWidth()) {
        PageSaid(
            listOf(
                said(stringResource(R.string.model_say_main), ui.main) { word = ModelWord.MAIN },
                ui.backups.firstOrNull()?.let { said(stringResource(R.string.model_say_backup), it.model) { word = ModelWord.BACKUP } }
                    ?: said(stringResource(R.string.model_say_no_backup), stringResource(R.string.model_word_nobody)) { word = ModelWord.BACKUP },
                if (ui.thinking.ids.isEmpty()) {
                    said(stringResource(R.string.model_say_effort_none), "") {}
                } else {
                    val words = thinkWord(now)
                    said(stringResource(words?.say ?: R.string.model_say_effort), words?.let { stringResource(it.word) } ?: now) { word = ModelWord.EFFORT }
                },
            ),
            Modifier.testTag("model-say"),
        )
        ready()
        ServicesDoor(ui, acts)
        PlainDoor(stringResource(R.string.model_part_other), last = true) { acts.part(SettingsPart.MODEL_OTHER) }
    }
    val close = { word = null }
    when (word) {
        ModelWord.MAIN ->
            AskSheet(stringResource(R.string.model_ask_main), close) {
                WriterWays(ui.writers, {
                    close()
                    acts.writer(it)
                }) {
                    close()
                    acts.pick(PickerTarget.Main)
                }
            }
        ModelWord.BACKUP ->
            AskSheet(stringResource(R.string.model_backups), close) {
                BackupWays(
                    ui,
                    acts.copy(pick = { target ->
                        close()
                        acts.pick(target)
                    }),
                    offline,
                )
            }
        ModelWord.EFFORT ->
            AskSheet(stringResource(R.string.model_effort), close) {
                EffortWays(ui.thinking, now) {
                    close()
                    if (it != now) acts.effort(it)
                }
            }
        null -> Unit
    }
}

/** The services' row says only what needs the user: a missing key of the one that answers, or a limit that is nearly gone. */
@Composable
private fun ServicesDoor(
    ui: ModelPageUi,
    acts: ModelPageActs,
) {
    val title = stringResource(R.string.model_part_services)
    val open = { acts.part(SettingsPart.MODEL_SERVICES) }
    val writer = ui.writers.firstOrNull { it.chosen }?.provider
    val near = ui.providers.count { it.near }
    val usable = ui.providers.count { !it.needsKey }
    when {
        ui.providers.any { it.id == writer && it.needsKey } ->
            PlainState(title, stringResource(R.string.model_services_no_key), warn = true, action = stringResource(R.string.dsh_add_key), onAction = open)
        near > 0 -> PlainState(title, pluralStringResource(R.plurals.model_services_near, near, near), warn = true, action = stringResource(R.string.model_open), onAction = open)
        else -> PlainDoor(title, pluralStringResource(R.plurals.model_services_ready, usable, usable), onClick = open)
    }
}

/** Cevapları kim yazsın: each with how its own work went on this phone. */
@Composable
internal fun WriterWays(
    writers: List<WriterUi>,
    onPick: (WriterUi) -> Unit,
    onAll: () -> Unit,
) {
    writers.forEach { w ->
        val did =
            w.work?.takeIf { it.total > 0 }?.let { row ->
                val done = pluralStringResource(R.plurals.model_did, row.total, row.total, row.ok)
                row.medianMs?.let { done + ", " + stringResource(R.string.model_usually, durationText(it)) } ?: done
            } ?: stringResource(R.string.model_did_none)
        AskChoice(w.model, did, w.chosen) { onPick(w) }
    }
    MoneyGo(stringResource(R.string.model_all), Modifier, onClick = onAll)
}

/** Only the levels this model has; the first leaves it to the model and says what that means when it is known. */
@Composable
internal fun EffortWays(
    levels: ThinkLevels,
    now: String,
    onPick: (String) -> Unit,
) {
    val usual = levels.usual?.let { id -> stringResource(R.string.model_think_usual, thinkWord(id)?.let { stringResource(it.way) } ?: id) }
    (listOf("") + levels.ids).forEachIndexed { i, id ->
        AskChoice(thinkWord(id)?.let { stringResource(it.way) } ?: id, usual.takeIf { i == 0 }, id == now, last = i == levels.ids.size) { onPick(id) }
    }
    MoneyNote(stringResource(R.string.model_think_note))
}

/** Who takes over, in what order, and when that last happened. */
@Composable
internal fun BackupWays(
    ui: ModelPageUi,
    acts: ModelPageActs,
    offline: @Composable () -> Unit = {},
) {
    MoneyText(stringResource(R.string.dsh_backups_hint), Modifier.padding(bottom = Space.sm))
    ui.backups.forEachIndexed { i, slot ->
        MoneyLine(
            stringResource(R.string.model_backup_line, slot.position, slot.model),
            if (slot.available) slot.subtitle else stringResource(R.string.model_backup_skipped, slot.subtitle),
            action = stringResource(R.string.dsh_backup_remove),
            onAction = { acts.removeBackup(i) },
            onClick = { acts.pick(PickerTarget.Backup(i)) },
        )
    }
    if (ui.backups.size > 1) MoneyGo(stringResource(R.string.model_backup_swap), Modifier, onClick = acts.swapBackups)
    if (ui.canAddBackup) MoneyGo(stringResource(R.string.dsh_backup_add), Modifier) { acts.pick(PickerTarget.Backup(ui.backups.size)) }
    offline()
    ui.switches.forEach {
        MoneyNote(stringResource(R.string.model_switched, it.dayLabel, it.timeLabel, it.fromLabel, it.toLabel, stringResource(failoverReasonRes(it.reason))))
    }
}

/** Servisler ve anahtarlar: every service with how it stands, the way to a new one, and the keys that are not a model's. */
@Composable
internal fun ModelServicesPart(
    providers: List<ProviderRowUi>,
    acts: ModelPageActs,
) = Column(Modifier.fillMaxWidth()) {
    providers.forEach { row ->
        if (row.near) {
            PlainState(row.name, listOfNotNull(row.status, row.limit).joinToString(", "), warn = true, action = stringResource(R.string.model_open)) { acts.provider(row.id) }
        } else {
            PlainLine(row.name, listOfNotNull(row.status, row.limit).joinToString(", "), stringResource(if (row.needsKey) R.string.dsh_add_key else R.string.model_open)) {
                acts.provider(row.id)
            }
        }
    }
    PlainLine(stringResource(R.string.model_add), action = stringResource(R.string.model_add_go), last = acts.siteKeys == null, onClick = acts.addProvider)
    acts.siteKeys?.let { PlainDoor(stringResource(R.string.api_keys_title), stringResource(R.string.api_keys_subtitle), last = true, onClick = it) }
    MoneyNote(stringResource(R.string.model_services_security_text))
}

/** Resim, ses ve küçük kararlar: every other kind of work with whoever does it now. */
@Composable
internal fun ModelOtherPart(
    ui: ModelPageUi,
    acts: ModelPageActs,
) = Column(Modifier.fillMaxWidth()) {
    val same = stringResource(R.string.model_word_same)
    val change = stringResource(R.string.model_services_change)
    PlainLine(stringResource(R.string.model_role_helpers), ui.helpers ?: same, change) { acts.pick(PickerTarget.Helpers) }
    MoneyNote(stringResource(R.string.model_helpers_private), Modifier.padding(bottom = Space.sm))
    PlainLine(stringResource(R.string.model_role_vision), ui.vision ?: same, change) { acts.pick(PickerTarget.Vision) }
    PlainLine(stringResource(R.string.model_role_light), ui.light ?: same, change) { acts.pick(PickerTarget.Light) }
    ui.tests.forEach { MoneyNote(it, Modifier.padding(bottom = Space.sm)) }
    ui.capabilities.forEach { row ->
        PlainLine(
            stringResource(capabilityTitleRes(row.capability)),
            if (row.testing) stringResource(R.string.capability_testing) else listOfNotNull(row.valueText, row.testLine).joinToString("\n"),
            if (row.showAssign) stringResource(R.string.role_assign) else change,
        ) { acts.pick(PickerTarget.CapabilityKind(row.capability)) }
    }
    acts.decisions?.let { PlainDoor(stringResource(R.string.decision_title), stringResource(R.string.model_decisions_text), last = true, onClick = it) }
    PlainActs {
        MoneyGo(stringResource(R.string.mc_advice), Modifier, onClick = acts.advice)
        if (!ui.scanning) MoneyGo(stringResource(R.string.ma_scan_all), Modifier, onClick = acts.scan)
    }
    if (ui.scanning) MoneyNote(stringResource(R.string.model_fetching)) else ui.scanLine?.let { MoneyNote(it) }
}

/** What would change if the work were shared out by what is known of the models; nothing changes before the user says so. */
@Composable
internal fun AdviceSheet(
    advice: Map<PickerTarget, DshRoute>,
    onClose: () -> Unit,
    onYes: () -> Unit,
) = AskSheet(stringResource(R.string.mc_advice), onClose) {
    if (advice.isEmpty()) {
        MoneyText(stringResource(R.string.mc_advice_none))
    } else {
        advice.entries.forEachIndexed { i, (target, route) -> MoneyLine(questionOf(target), route.model, last = i == advice.size - 1) }
        CpButton(stringResource(R.string.mc_advice_yes), onYes, Modifier.padding(top = Space.lg))
    }
}
