package dev.clavent.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.owntools.doorWord
import dev.clavent.ui.settings.PlainAsk
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import dev.clavent.ui.toolNameRes

/** What a mini app is for, what it can reach, and the ways to change it; everything that changes it is asked in a chat. */
@Composable
internal fun MiniAppAbout(
    entry: MiniAppEntryUi,
    onBack: () -> Unit,
    onAsk: (String) -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = Cp.colors.bgBase) {
        Column(Modifier.fillMaxSize().page()) {
            CpTopBar(entry.name, leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) })
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
                Column(Modifier.padding(top = Space.md)) { MiniAppFace(entry, 68.dp) }
                MoneyHeadline(entry.description.ifEmpty { entry.name })
                Reach(entry)
                Change(entry, onAsk)
                val earlier = entry.earlier
                val back = stringResource(R.string.apps_ask_rollback, entry.name)
                MoneySection(stringResource(R.string.apps_version, entry.version)) {
                    if (earlier != null) {
                        PlainAsk(stringResource(R.string.apps_back, earlier), stringResource(R.string.apps_back_what), stringResource(R.string.apps_back_do)) { onAsk(back) }
                    }
                    val remove = stringResource(R.string.apps_ask_delete, entry.name)
                    PlainAsk(stringResource(R.string.apps_remove), stringResource(R.string.apps_remove_what), stringResource(R.string.apps_remove_do), last = true) { onAsk(remove) }
                }
            }
        }
    }
}

@Composable
private fun Reach(entry: MiniAppEntryUi) {
    val reach = miniAppReach(entry.manifest.tools)
    if (reach.isEmpty() && entry.hosts.isEmpty()) {
        MoneyText(stringResource(R.string.apps_alone))
        return
    }
    MoneyText(stringResource(R.string.apps_asks))
    MoneySection(stringResource(R.string.apps_reach)) {
        val rows = reach.map { it to null } + entry.hosts.map { it to stringResource(R.string.apps_reach_site) }
        rows.forEachIndexed { i, (name, detail) -> MoneyLine(name, detail, last = i == rows.lastIndex) }
    }
}

@Composable
private fun Change(
    entry: MiniAppEntryUi,
    onAsk: (String) -> Unit,
) {
    var wish by rememberSaveable(entry.id) { mutableStateOf("") }
    val ask = stringResource(R.string.apps_ask_change, entry.name, wish.trim())
    MoneySection(stringResource(R.string.apps_change)) {
        WishField(wish, { wish = it }, stringResource(R.string.apps_change_hint), Modifier.padding(top = Space.sm)) { onAsk(ask) }
    }
}

/** The phone tools of a mini app in the user's words, each once; a tool the app has no words for keeps its own name. */
@Composable
internal fun miniAppReach(tools: List<String>): List<String> =
    tools.map { tool ->
        val word = toolNameRes(tool) ?: doorWord(tool).takeIf { it != R.string.own_door_other }
        word?.let { stringResource(it) } ?: tool
    }.distinct()
