package dev.clavent.crew

import dev.clavent.ClaventApp
import dev.clavent.engine.CrewAction
import dev.clavent.engine.CrewRefusal
import dev.clavent.engine.CrewStore
import dev.clavent.futures.AgentRules
import dev.clavent.futures.RuleChange
import dev.clavent.goals.TurnLimits
import dev.clavent.health.HealthPrefs
import dev.clavent.policy.TaskCalls
import dev.clavent.proactive.ProactiveBudget
import dev.clavent.proactive.ProactiveEngine
import dev.clavent.settings.AppSettings
import dev.clavent.settings.AreaSetting
import dev.clavent.settings.BookedTool
import dev.clavent.settings.CrewHand
import dev.clavent.settings.SettingBook
import dev.clavent.settings.SettingReach
import dev.clavent.settings.settingTools
import dev.clavent.signal.MindWake
import dev.clavent.sports.Leagues
import dev.clavent.sports.NotifyLevel
import dev.clavent.sports.SportsPrefs
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalTime

private val YES_NO = listOf("false", "true")
private const val NIGHT = "gececi"
private const val COACH = "koc"
private const val FUND = "fon"
private const val FILES = "arsivci"
private const val RESEARCH = "arastirmaci"
private const val SPORT = "spiker"
private const val REMIND = "hatirlatici"
private const val CRITIC = "denetci"
private const val WRITER = "yazar"
private const val PICTURES = "gorselci"

private fun flag(
    key: String,
    owner: String,
    about: String,
    read: () -> Boolean,
    write: (Boolean) -> Unit,
    reach: SettingReach = SettingReach.FREE,
) = AreaSetting(key, owner, about, YES_NO, { read().toString() }, { write(it.toBooleanStrict()) }, reach)

private fun count(
    key: String,
    owner: String,
    about: String,
    range: IntRange,
    read: () -> Int,
    write: (Int) -> Unit,
    reach: SettingReach = SettingReach.FREE,
) = AreaSetting(key, owner, about, range.map(Int::toString), { read().toString() }, { write(it.toInt()) }, reach, allowed = "${range.first} to ${range.last}")

private fun hour(
    key: String,
    about: String,
    read: () -> String,
    write: (String) -> Unit,
) = AreaSetting(key, NIGHT, about, null, read, write, valid = { it.matches(Regex("\\d\\d:\\d\\d")) && runCatching { LocalTime.parse(it) }.isSuccess }, allowed = "HH:mm")

/** Blank in the store: the model's own. It stands below "high", so an agent never makes thinking dearer by itself. */
private const val AUTO = "auto"
private val EFFORT = listOf("minimal", "low", "medium", AUTO, "high", "xhigh", "max")

/**
 * Every technical setting an agent looks after (docs/ayar-sahipligi.md). Accounts, permissions, approval rules, what
 * data is read or sent, spending caps and language are not here on purpose: those stay with the user's own hand. What is only
 * taste is [SettingReach.ASKED]: the agent sets it when the user says so, never of its own.
 */
internal fun areaSettings(
    s: AppSettings,
    sports: () -> SportsPrefs,
    health: () -> HealthPrefs,
): List<AreaSetting> =
    listOf(
        flag("mind_night", NIGHT, "One look at the day by night, on the charger.", { s.mindNight.value }, s::setMindNight),
        count("mind_day_wakes", NIGHT, "How many times a day Proaktif may think with the model.", 0..MindWake.MAX_DAY_LIMIT, { s.mindDayWakes.value }, s::setMindDayWakes, SettingReach.LESS),
        count("own_tools_week", NIGHT, "New tools of its own a week, written by night.", 0..AppSettings.MAX_OWN_TOOLS_PER_WEEK, { s.ownToolsPerWeek.value }, s::setOwnToolsPerWeek, SettingReach.LESS),
        count("proactive_notices", NIGHT, "Most Proaktif notifications a day.", 0..ProactiveEngine.MAX_LIMIT, { s.proactiveNotifyLimit.value }, s::setProactiveNotifyLimit, SettingReach.LESS),
        count("proactive_requests", NIGHT, "Most small model questions a day for sorting notifications.", ProactiveBudget.RANGE, {
            s.proactiveDailyRequests.value
        }, s::setProactiveDailyRequests, SettingReach.LESS),
        flag("suggestion_notices", NIGHT, "Notifications for suggestions.", { s.suggestionNotifications.value }, s::setSuggestionNotifications, SettingReach.LESS),
        flag("digest_morning", NIGHT, "The written morning summary.", { s.digest.morningOn.value }, s.digest::setMorningOn),
        hour("digest_morning_time", "When the morning summary is written.", { s.digest.morningTime.value }, s.digest::setMorningTime),
        flag("digest_evening", NIGHT, "The written evening summary.", { s.digest.eveningOn.value }, s.digest::setEveningOn),
        hour("digest_evening_time", "When the evening summary is written.", { s.digest.eveningTime.value }, s.digest::setEveningTime),
        count("goal_turns_day", COACH, "Work turns a day for all goals together.", TurnLimits.DAY_RANGE, { s.goals.perDay.value }, s.goals::setPerDay, SettingReach.LESS),
        count("goal_turns_each", COACH, "Work turns a day for one goal.", TurnLimits.GOAL_RANGE, { s.goals.perGoal.value }, s.goals::setPerGoal, SettingReach.LESS),
        flag("invest_alerts", FUND, "Notes about price moves of what the user holds.", { s.investAlerts.value }, s::setInvestAlerts),
        flag("auto_archive", FILES, "Idle chats go to the archive by themselves; nothing is deleted.", { s.autoArchive.value }, s::setAutoArchive),
        count("browser_idle_minutes", RESEARCH, "Minutes after which a page nobody uses is closed.", AppSettings.BROWSER_IDLE_RANGE, { s.browserIdleMinutes.value }, s::setBrowserIdleMinutes),
        AreaSetting(
            "thinking", CRITIC, "How long the main model thinks; $AUTO is the model's own.", EFFORT,
            { s.dshEffort.value.ifBlank { AUTO } }, { s.setDshEffort(if (it == AUTO) "" else it) }, SettingReach.LESS,
        ),
        AreaSetting(
            "theme", PICTURES, "Light or dark, or as the phone is.", AppSettings.Theme.entries.map { it.name.lowercase() },
            { s.theme.value.name.lowercase() }, { s.setTheme(AppSettings.Theme.valueOf(it.uppercase())) }, SettingReach.ASKED,
        ),
        AreaSetting(
            "tone", WRITER, "How replies sound, from the next message on.", AppSettings.PERSONALITIES.map { it.first },
            { s.personality.value }, s::setPersonality, SettingReach.ASKED,
        ),
        flag("speak_replies", WRITER, "Replies to spoken messages are read aloud.", { s.speakReplies.value }, s::setSpeakReplies, SettingReach.ASKED),
        flag("send_on_silence", WRITER, "A spoken message is sent when the user falls silent.", { s.sendOnSilence.value }, s::setSendOnSilence, SettingReach.ASKED),
        flag("water_reminder", REMIND, "The phone asks about water by itself.", { health().waterAsk() }, { health().setWaterAsk(it) }),
        flag("sports_lock_card", SPORT, "The live match on the lock screen.", { sports().lockCard() }, { sports().setLockCard(it) }),
    ) +
        Leagues.sports().map { sport ->
            AreaSetting(
                "sports_alerts_${sport.key}", SPORT, "Alerts for followed games: off, the usual moments, every score.",
                NotifyLevel.entries.map { it.name.lowercase() },
                { sports().notify(sport).name.lowercase() },
                { sports().setNotify(sport, NotifyLevel.valueOf(it.uppercase())) },
            )
        }

/** The book on this phone: wiring only. */
class AreaDesk(private val app: ClaventApp) {
    private val crew = CrewStore(app.filesDir)
    private val futuresOn get() = app.futuresSettings.hasCredentials()

    val book = SettingBook(File(app.filesDir, "dsh-home/android/area-settings.json"), areaSettings(app.settings, { app.sports.prefs }, { app.healthPrefs }), crew::state)

    /** Vadeli's newest change that can still go back; it keeps its own history (ADR-0079). */
    private fun futuresChange(): RuleChange? = app.futures.store.ruleChanges().firstOrNull { app.futuresDesk.agentRules.undoable(it) }

    val hand =
        object : CrewHand {
            override fun lock(owner: String) = said(crew.control(owner, CrewAction.LOCK, crew.state(), futuresOn))

            override fun pause(owner: String) = said(crew.control(owner, CrewAction.PAUSE, crew.state(), futuresOn))

            override fun undo(owner: String): String? {
                val state = crew.state()
                if (owner in state.locked) return "$owner is locked by the user"
                val setting = book.lastUndoable(owner)
                val rule = if (owner == CrewStore.RISK) futuresChange() else null
                val card = state.changedAt[owner]?.takeIf { owner in state.previous } ?: 0
                val newest = maxOf(setting?.at ?: 0, rule?.at ?: 0, card)
                return when {
                    newest == 0L -> "nothing was changed for $owner"
                    newest == setting?.at -> (book.undo(setting) as? SettingBook.Outcome.Refused)?.why
                    newest == rule?.at -> (app.futuresDesk.agentRules.undo(rule.id) as? AgentRules.Outcome.Refused)?.why
                    else -> said(crew.control(owner, CrewAction.RESTORE, state, futuresOn))
                }
            }

            override fun more(owner: String): List<String> =
                if (owner != CrewStore.RISK) {
                    emptyList()
                } else {
                    app.futures.store.ruleChanges().take(MORE).map { "Vadeli: ${it.key} ${it.oldText ?: it.old} -> ${it.newText ?: it.new}, because: ${it.reason}" } +
                        "Vadeli settings change through futures_rule_propose."
                }
        }

    /** Something in this agent's area can go back to how it was. */
    fun canUndo(owner: String) = book.lastUndoable(owner) != null || (owner == CrewStore.RISK && runCatching { futuresChange() }.getOrNull() != null)

    /** The user's tap on one setting of the card. False = not done. */
    fun one(
        key: String,
        action: CrewAction,
    ): Boolean =
        when (action) {
            CrewAction.LOCK -> book.lock(key, true)
            CrewAction.UNLOCK -> book.lock(key, false)
            CrewAction.RESTORE -> book.last(key)?.let { book.undo(it) is SettingBook.Outcome.Done } == true
            else -> false
        }

    private fun said(no: CrewRefusal?) = no?.let { "not done (${it.name.lowercase()})" }

    fun tools() =
        settingTools(book, hand) { detail ->
            withContext(TaskCalls.UserOnly()) { app.approvals.request("crew_setting_change", app.getString(dev.clavent.R.string.agent_change), detail) }
        }

    /** Older tools that write some of the same settings. */
    fun booked(tool: dev.clavent.mcp.PhoneTool): dev.clavent.mcp.PhoneTool {
        val (owner, keys) = WRITERS[tool.name] ?: return tool
        return BookedTool(tool, book, owner, { keys.ifEmpty { book.of(owner).map { it.key } } }, { owner in crew.state().locked }, reads = { tool.name == "proactive_settings" && it.isEmpty() })
    }

    private companion object {
        const val MORE = 8
        val WRITERS =
            mapOf(
                "proactive_settings" to (NIGHT to listOf("mind_night", "mind_day_wakes", "own_tools_week", "goal_turns_day")),
                "sports_set" to (SPORT to emptyList()),
            )
    }
}
