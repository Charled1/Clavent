package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.flow.StateFlow

/** A plain on/off setting that can be changed right where a search finds it: nothing is asked and nothing else follows. */
internal class LiveSetting(
    val detail: Int?,
    val on: StateFlow<Boolean>,
    val set: (Boolean) -> Unit,
)

/** The settings the search itself can switch, by their row's name. */
internal fun liveSettings(app: ClaventApp): Map<Int, LiveSetting> {
    val s = app.settings
    return mapOf(
        R.string.set_speak to LiveSetting(R.string.set_speak_desc, s.speakReplies, s::setSpeakReplies),
        R.string.voice_silence_send to LiveSetting(R.string.voice_silence_send_desc, s.sendOnSilence, s::setSendOnSilence),
        R.string.voice_hands_free to LiveSetting(R.string.voice_hands_free_desc, s.handsFree, s::setHandsFree),
        R.string.talk_archive to LiveSetting(R.string.talk_archive_hint, s.autoArchive, s::setAutoArchive),
        R.string.settings_otp_offer to LiveSetting(R.string.settings_otp_offer_desc, s.otpOffer, s::setOtpOffer),
        R.string.settings_sugg_notify to LiveSetting(R.string.settings_sugg_notify_desc, s.suggestionNotifications, s::setSuggestionNotifications),
        R.string.invest_alerts to LiveSetting(R.string.invest_alerts_desc, s.investAlerts, s::setInvestAlerts),
        R.string.screen_look_preview_label to LiveSetting(R.string.screen_look_preview_desc, s.screenLookShowPreview, s::setScreenLookShowPreview),
        R.string.guard_a11y to LiveSetting(R.string.guard_a11y_desc, s.guardA11y, s::setGuardA11y),
        R.string.mm_hide_title to
            LiveSetting(R.string.mm_hide_body, app.mainMoneyPrefs.hideAmounts) {
                app.mainMoneyPrefs.setHideAmounts(it)
                app.budgetDesk.changed()
            },
    )
}

/**
 * What a settings search found: a switch works on the spot, anything else leads to its place. Under it the way to ask
 * for it in the chat with the searched words.
 */
@Composable
internal fun SettingsFound(
    query: String,
    hits: List<SearchHit>,
    live: Map<Int, LiveSetting>,
    onOpen: (SearchHit) -> Unit,
    onAsk: (String) -> Unit,
) = Column {
    if (hits.isEmpty()) MoneyText(stringResource(R.string.settings_search_none), Modifier.padding(vertical = Space.md))
    hits.sortedByDescending { it.item in live }.forEachIndexed { i, h ->
        val setting = h.item?.let(live::get)
        val last = i == hits.lastIndex
        if (h.item != null && setting != null) {
            val on by setting.on.collectAsState()
            PlainSwitch(stringResource(h.item), setting.detail?.let { stringResource(it) }, on, last = last, onChange = setting.set)
        } else {
            DoorLine(stringResource(h.item ?: h.page.title), stringResource(if (h.item != null) h.page.title else h.page.group.title), last = last) { onOpen(h) }
        }
    }
    MoneySection(stringResource(R.string.search_not_this), stringResource(R.string.search_not_this_text)) {
        CpButton(stringResource(R.string.search_ask, query.trim()), { onAsk(query.trim()) }, Modifier.padding(vertical = Space.md), primary = false)
    }
}
