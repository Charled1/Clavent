package dev.clavent.crew

import android.content.Context
import dev.clavent.R
import dev.clavent.settings.AppSettings
import dev.clavent.settings.ChangeResult
import dev.clavent.settings.SettingBook
import dev.clavent.settings.SettingChange
import dev.clavent.sports.Sport
import dev.clavent.sports.ui.sportName
import dev.clavent.ui.thinkWord
import java.text.DateFormat
import java.util.Date

/** One setting of an agent as its card shows it. */
internal data class CardSetting(
    val key: String,
    val line: String,
    /** Who set it, when and why; null = never touched by an agent. */
    val why: String?,
    val locked: Boolean,
    val undoable: Boolean,
)

private val TITLES =
    mapOf(
        "mind_night" to R.string.aset_mind_night,
        "mind_day_wakes" to R.string.aset_mind_day_wakes,
        "own_tools_week" to R.string.aset_own_tools_week,
        "proactive_notices" to R.string.aset_proactive_notices,
        "proactive_requests" to R.string.aset_proactive_requests,
        "suggestion_notices" to R.string.aset_suggestion_notices,
        "digest_morning" to R.string.aset_digest_morning,
        "digest_morning_time" to R.string.aset_digest_morning_time,
        "digest_evening" to R.string.aset_digest_evening,
        "digest_evening_time" to R.string.aset_digest_evening_time,
        "goal_turns_day" to R.string.aset_goal_turns_day,
        "goal_turns_each" to R.string.aset_goal_turns_each,
        "invest_alerts" to R.string.aset_invest_alerts,
        "auto_archive" to R.string.aset_auto_archive,
        "browser_idle_minutes" to R.string.aset_browser_idle_minutes,
        "thinking" to R.string.aset_thinking,
        "water_reminder" to R.string.aset_water_reminder,
        "sports_lock_card" to R.string.aset_sports_lock_card,
        "theme" to R.string.aset_theme,
        "tone" to R.string.talk_personality,
        "speak_replies" to R.string.aset_speak_replies,
        "send_on_silence" to R.string.aset_send_on_silence,
    )

private val TONES = AppSettings.PERSONALITIES.toMap()

private const val ALERTS = "sports_alerts_"

/** Null for a key nobody gave words to; the test keeps that from happening. */
internal fun Context.settingTitle(key: String): String? =
    if (key.startsWith(ALERTS)) {
        Sport.byKey(key.removePrefix(ALERTS))?.let { getString(R.string.aset_sports_alerts, getString(sportName(it))) }
    } else {
        TITLES[key]?.let(::getString)
    }

internal fun Context.settingValue(
    key: String,
    value: String,
): String =
    when (value) {
        "true" -> getString(R.string.aset_on)
        "false", "off" -> getString(R.string.aset_off)
        "default" -> getString(R.string.aset_usual)
        "every" -> getString(R.string.aset_every)
        "auto" -> getString(R.string.agent_auto)
        "system" -> getString(R.string.theme_system)
        "light" -> getString(R.string.theme_light)
        "dark" -> getString(R.string.theme_dark)
        in TONES -> getString(TONES.getValue(value))
        else -> if (key == "thinking") thinkWord(value)?.let { getString(it.short) } ?: value else value
    }

private fun Context.at(ms: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

internal fun Context.changeLine(change: SettingChange): String {
    val old = settingValue(change.key, change.old)
    val new = settingValue(change.key, change.new)
    val why =
        when {
            change.by == SettingChange.USER -> getString(R.string.aset_by_user)
            change.reason == SettingBook.TIME_UP -> getString(R.string.aset_time_up)
            else -> change.reason
        }
    return listOfNotNull(
        getString(R.string.aset_change, at(change.at), old, new, why),
        change.until?.let { getString(R.string.aset_until, at(it)) },
        getString(R.string.aset_not_held).takeIf { change.result != ChangeResult.VERIFIED },
    ).joinToString(" · ")
}

internal fun Context.cardSettings(
    book: SettingBook,
    owner: String,
): List<CardSetting> =
    book.of(owner).map { s ->
        val last = book.last(s.key)
        CardSetting(
            s.key,
            getString(R.string.aset_line, settingTitle(s.key) ?: s.key, settingValue(s.key, s.read())),
            last?.let(::changeLine),
            book.locked(s.key),
            last != null && book.undoable(last) && !book.locked(s.key),
        )
    }
