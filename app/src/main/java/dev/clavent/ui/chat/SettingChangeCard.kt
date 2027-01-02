package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.CardPart
import dev.clavent.crew.settingTitle
import dev.clavent.crew.settingValue
import dev.clavent.engine.CrewAction
import dev.clavent.settings.SettingBook
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One change as the book has it now; the chat only names which one. */
internal data class SettingChangeUi(
    val key: String,
    val old: String,
    val new: String,
    val reason: String,
    val now: String,
    val locked: Boolean,
    val undoable: Boolean,
)

/** Null when the book no longer has it. */
internal fun SettingBook.cardOf(id: String): SettingChangeUi? {
    val change = changes().firstOrNull { it.id == id } ?: return null
    val now = setting(change.key)?.read() ?: return null
    val locked = locked(change.key)
    return SettingChangeUi(change.key, change.old, change.new, change.reason, now, locked, !locked && undoable(change))
}

/** ADR-0154: what an agent changed stands in the chat with the old value, and goes back with one tap. */
@Composable
internal fun SettingChangeCard(
    app: ClaventApp,
    id: String,
) {
    val scope = rememberCoroutineScope()
    var round by remember(id) { mutableIntStateOf(0) }
    var card by remember(id) { mutableStateOf<SettingChangeUi?>(null) }
    LaunchedEffect(id, round) { card = withContext(Dispatchers.IO) { app.areaDesk.book.cardOf(id) } }
    val ui = card ?: return

    fun tap(action: CrewAction) {
        scope.launch {
            withContext(Dispatchers.IO) { app.areaDesk.one(ui.key, action) }
            round++
        }
    }
    SettingChangeView(ui, { tap(CrewAction.RESTORE) }) { tap(if (ui.locked) CrewAction.UNLOCK else CrewAction.LOCK) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingChangeView(
    ui: SettingChangeUi,
    onBack: () -> Unit,
    onLock: () -> Unit,
) {
    val c = Cp.colors
    val type = MaterialTheme.typography
    val ctx = LocalContext.current

    fun word(value: String) = ctx.settingValue(ui.key, value)
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.lg).background(c.bgLayer2).padding(Space.lg).testTag("setting-change"),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Change(CardPart("change", label = ctx.settingTitle(ui.key) ?: ui.key, from = word(ui.old), to = word(ui.new)))
        Text(ui.reason, style = type.bodyLarge, color = c.labelPrimary)
        if (ui.now != ui.new) Text(stringResource(R.string.set_card_now, word(ui.now)), style = type.bodyLarge, color = c.labelPrimary)
        if (ui.locked) Text(stringResource(R.string.set_card_locked), style = type.bodyMedium, color = c.labelSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            if (ui.undoable) WorkGo(stringResource(R.string.set_card_back), "setting-back", onBack)
            WorkGo(stringResource(if (ui.locked) R.string.agent_unlock else R.string.set_card_keep), "setting-lock", onLock)
        }
    }
}
