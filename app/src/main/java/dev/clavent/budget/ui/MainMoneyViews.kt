package dev.clavent.budget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.R
import dev.clavent.budget.GOAL_ICONS
import dev.clavent.budget.GoalPlan
import dev.clavent.budget.MainMoneySnapshot
import dev.clavent.budget.Money
import dev.clavent.budget.SavingGoal
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

/** An investment a goal can be linked to, as the new-goal sheet lists it. */
data class AssetChoice(val id: Long, val name: String)

/** The glyph drawn for a goal icon key (user data, like the category glyphs). */
fun goalGlyph(icon: String): String =
    when (icon) {
        "home" -> "🏠"
        "car" -> "🚗"
        "computer" -> "💻"
        "phone" -> "📱"
        "travel" -> "✈️"
        "emergency" -> "🛟"
        "education" -> "🎓"
        "wedding" -> "💍"
        else -> "🎯"
    }

@Composable
private fun goalIconLabel(icon: String): String =
    stringResource(
        when (icon) {
            "home" -> R.string.mm_icon_home
            "car" -> R.string.mm_icon_car
            "computer" -> R.string.mm_icon_computer
            "phone" -> R.string.mm_icon_phone
            "travel" -> R.string.mm_icon_travel
            "emergency" -> R.string.mm_icon_emergency
            "education" -> R.string.mm_icon_education
            "wedding" -> R.string.mm_icon_wedding
            else -> R.string.mm_icon_other
        },
    )

/**
 * The new-goal sheet: icon, name, target, optional investment and month. The goal goes last in order and takes what is
 * left of the main balance; the preview shows what that means before saving.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GoalSheet(
    assets: List<AssetChoice>,
    now: YearMonth,
    hidden: Boolean,
    preview: (SavingGoal) -> MainMoneySnapshot,
    onSave: (name: String, icon: String, target: Long, due: LocalDate?, assetId: Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    var icon by rememberSaveable { mutableStateOf("computer") }
    var name by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf("") }
    var assetId by rememberSaveable { mutableStateOf<Long?>(null) }
    var dueText by rememberSaveable { mutableStateOf<String?>(null) }
    val due = dueText?.let(YearMonth::parse)
    val defaultName = goalIconLabel(icon)
    val parsed = Money.parse(target)?.takeIf { it > 0 }
    val finalName = name.trim().ifEmpty { defaultName }
    val candidate = parsed?.let { SavingGoal(0, finalName, icon, it, due?.atDay(1), 0, null, assetId, 0) }
    val shown by produceState<GoalPlan?>(null, candidate) {
        value = candidate?.let { c -> withContext(Dispatchers.IO) { runCatching { preview(c).goals.lastOrNull() }.getOrNull() } }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.lg).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            Text(stringResource(R.string.mm_goal_new_title), style = MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                GOAL_ICONS.forEach { key -> CpChip("${goalGlyph(key)} ${goalIconLabel(key)}", { icon = key }, active = icon == key) }
            }
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.mm_goal_name)) }, placeholder = { Text(defaultName) }, singleLine = true)
            OutlinedTextField(
                target,
                { target = it },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.mm_goal_target)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            Text(stringResource(R.string.mm_goal_asset_label), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpChip(stringResource(R.string.mm_goal_asset_none), { assetId = null }, active = assetId == null)
                assets.forEach { a -> CpChip(a.name, { assetId = a.id }, active = assetId == a.id) }
            }
            Text(stringResource(R.string.mm_goal_due_label), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpChip(stringResource(R.string.mm_goal_due_none), { dueText = null }, active = due == null)
                if (due == null) {
                    CpChip(MainMoneyLabels.due(now.plusMonths(12)), { dueText = now.plusMonths(12).toString() })
                } else {
                    CpChip("−", { dueText = due.minusMonths(1).coerceAtLeast(now).toString() }, active = false)
                    Text(MainMoneyLabels.due(due), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
                    CpChip("+", { dueText = due.plusMonths(1).toString() }, active = false)
                }
            }
            shown?.let { p ->
                Column(Modifier.fillMaxWidth().clip(Radius.md).background(Cp.colors.bgModule).padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                    Text(stringResource(R.string.mm_goal_order_note, p.view.goal.priority), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
                    Text(
                        stringResource(R.string.mm_goal_preview, MainMoneyLabels.withUnit(p.view.saved, hidden), p.percent),
                        style = MaterialTheme.typography.bodySmall,
                        color = Cp.colors.labelPrimary,
                    )
                    p.monthlyNeeded?.let {
                        Text(
                            stringResource(R.string.mm_goal_preview_monthly, MainMoneyLabels.withUnit(it, hidden)),
                            style = MaterialTheme.typography.bodySmall,
                            color = Cp.colors.labelPrimary,
                        )
                    }
                    p.eta?.let { Text(stringResource(R.string.mm_goal_preview_eta, MainMoneyLabels.eta(it, now)), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelPrimary) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpButton(stringResource(R.string.budget2_cancel), onDismiss, primary = false)
                CpButton(
                    stringResource(R.string.budget_save),
                    { parsed?.let { onSave(finalName, icon, it, due?.atDay(1), assetId) } },
                    Modifier.weight(1f),
                    enabled = parsed != null,
                )
            }
        }
    }
}

private fun YearMonth.coerceAtLeast(min: YearMonth) = if (isBefore(min)) min else this
