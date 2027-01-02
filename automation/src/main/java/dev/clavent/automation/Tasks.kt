package dev.clavent.automation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

/** A task Claude runs on its own: a prompt plus a trigger, stored in app storage (not proot).
 * The agent can only change tasks through the approved task_* tools. */
@Serializable
data class AgentTask(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val prompt: String,
    val trigger: Trigger,
    val enabled: Boolean = true,
    val lastRunAt: Long = 0,
    val lastResult: String? = null,
    val lastOk: Boolean? = null,
    /** A plain reminder: at its time the app posts [prompt] as a notification; Claude does not run. */
    val remindOnly: Boolean = false,
    /** Free-text rule, e.g. "tell me only if the price dropped by 50". The model evaluates it at run time against [lastResult]; code never interprets it. */
    val condition: String? = null,
    /** dsh tasks: tools this task may use without asking; every other approval is rejected.
     * Hardline and the engine-file guard still come first. Empty: nothing approval-gated runs. */
    val allowedTools: List<String> = emptyList(),
    /** "notify" (default, older tasks): the result is a notification. "feed": it goes to the Proactive feed (İş 6). */
    val deliver: String = DELIVER_NOTIFY,
    val idleOnly: Boolean = false,
    /** E2: the chat this task was created in (null: unknown or not from a chat). */
    val originSession: String? = null,
    /** B2: wake budget and why the last scheduled wake was skipped (WakeSkipReason.code). */
    val budget: WakeBudget = WakeBudget(),
    val lastSkipReason: String? = null,
    /** B3: who created the task ("user"/"agent"); agent tasks carry an expiry (null: never). */
    val origin: String = TaskOrigin.USER,
    val expiresAt: Long? = null,
    /** B7: consecutive failed runs; FailureBrake pauses an agent task at its limit. */
    val consecutiveFailures: Int = 0,
    /** When this plan began to count (made, switched on or given another time); an hour already past then waits for its next day. */
    val since: Long = 0,
) {
    companion object {
        const val DELIVER_NOTIFY = "notify"
        const val DELIVER_FEED = "feed"

        /** The draft "Save as task" hands to the editor; nothing is stored
         * until the user saves it there. */
        fun fromMessage(
            typed: String,
            fallbackName: String,
            /** E2: the chat the message came from. */
            origin: String? = null,
        ): AgentTask = AgentTask(name = typed.trim().take(40).ifBlank { fallbackName }, prompt = typed, trigger = Trigger("manual"), originSession = origin)

        /** The single line a conditional task writes when its condition does not hold (see the TaskRunner prompt). */
        fun conditionUnmet(result: String): Boolean = result.trim().trimEnd('.', '!').lowercase(Locale.forLanguageTag("tr")) == "koşul sağlanmadı"

        /**
         * Whether [now] falls in a daily quiet window [from]..[to] ("HH:mm"). Blank or malformed ends disable it;
         * the window may cross midnight (e.g. 22:00–08:00). Start is inclusive, end exclusive. Pure, so testable.
         */
        fun inQuietHours(
            now: LocalDateTime,
            from: String?,
            to: String?,
        ): Boolean {
            val start = parseHm(from) ?: return false
            val end = parseHm(to) ?: return false
            if (start == end) return false
            val cur = now.hour * 60 + now.minute
            return if (start < end) cur in start until end else cur >= start || cur < end
        }

        private fun parseHm(value: String?): Int? {
            if (value.isNullOrBlank()) return null
            val parts = value.trim().split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }
    }
}

@Serializable
data class Trigger(
    /** "daily"/"weekly" (time), "interval" (minutes), "notification"/"event" (filters), "once" (at), "manual". */
    val type: String,
    val time: String? = null,
    val minutes: Int? = null,
    val packageName: String? = null,
    val contains: String? = null,
    /** For "once": local date and time, "yyyy-MM-dd HH:mm". */
    val at: String? = null,
    /** E4 "weekly": ISO days, 1 = Monday … 7 = Sunday; runs at [time] on each. */
    val days: List<Int>? = null,
    /** B6 "event": which device edge fires the task ([EventKinds]); [packageName]/[contains] filter it. */
    val eventKind: String? = null,
) {
    /** A short line for the user, e.g. "Her gün 08:00"; [text] resolves a string resource with its arguments. */
    fun describe(text: (resId: Int, args: List<Any>) -> String): String = describe(Locale.getDefault(), text)

    /** [describe] with day names in [locale] (weekly). */
    fun describe(
        locale: Locale,
        text: (resId: Int, args: List<Any>) -> String,
    ): String {
        val unknown by lazy { text(R.string.trigger_unknown, emptyList()) }
        return when (type) {
            "daily" -> text(R.string.trigger_daily, listOf(time ?: unknown))
            "weekly" ->
                text(
                    R.string.trigger_weekly,
                    listOf(
                        days.orEmpty().filter { it in 1..7 }.distinct().sorted().joinToString(", ") {
                            DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, locale)
                        },
                        time ?: unknown,
                    ),
                )
            "interval" -> text(R.string.trigger_interval, listOf(minutes ?: unknown))
            "once" -> text(R.string.trigger_once, listOf(at?.let { onceText(it, locale) } ?: unknown))
            "notification" ->
                text(
                    R.string.trigger_notification,
                    listOf(
                        listOfNotNull(
                            packageName,
                            contains?.let {
                                "\"$it\""
                            },
                        ).joinToString(" · ").ifEmpty { text(R.string.trigger_notification_any, emptyList()) },
                    ),
                )
            "event" -> text(R.string.trigger_event, listOf(eventKind ?: unknown))
            else -> text(R.string.trigger_manual, emptyList())
        }
    }

    /** Whether a time-based trigger is due at [now] given the last run. */
    fun isDue(
        now: LocalDateTime,
        lastRunAt: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        since: Long = 0,
    ): Boolean {
        val from = LocalDateTime.ofInstant(Instant.ofEpochMilli(since), zone).truncatedTo(ChronoUnit.MINUTES)
        val last = if (lastRunAt == 0L) null else LocalDateTime.ofInstant(Instant.ofEpochMilli(lastRunAt), zone)
        return when (type) {
            "daily" -> {
                val (h, m) = time?.split(":")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: return false
                val todayAt = now.toLocalDate().atTime(h, m)
                // Late is better than never (O10): a task missed while the phone was off still runs once that
                // day when the app comes back, instead of silently skipping to tomorrow.
                !now.isBefore(todayAt) && !todayAt.isBefore(from) && (last == null || last.isBefore(todayAt))
            }
            // Same "late but the same day" rule as daily, on the listed days only.
            "weekly" -> {
                if (now.dayOfWeek.value !in days.orEmpty()) return false
                val (h, m) = time?.split(":")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: return false
                val todayAt = now.toLocalDate().atTime(h, m)
                !now.isBefore(todayAt) && !todayAt.isBefore(from) && (last == null || last.isBefore(todayAt))
            }
            "interval" -> {
                val mins = minutes?.takeIf { it >= 5 } ?: return false
                last == null || !now.isBefore(last.plusMinutes(mins.toLong()))
            }
            // Fires once, even late (the phone was off or asleep): a reminder is still worth getting.
            "once" -> {
                val due = parseAt(at) ?: return false
                lastRunAt == 0L && !now.isBefore(due)
            }
            else -> false
        }
    }

    /** What is wrong with this trigger, as a string resource the task editor shows; null when it is valid. */
    fun problem(now: LocalDateTime = LocalDateTime.now()): Int? =
        when (type) {
            "daily" -> if (time?.matches(Regex("([01]?\\d|2[0-3]):[0-5]\\d")) == true) null else R.string.trigger_bad_time
            "weekly" ->
                when {
                    days.isNullOrEmpty() || days.any { it !in 1..7 } -> R.string.trigger_bad_days
                    time?.matches(Regex("""([01]?\d|2[0-3]):[0-5]\d""")) != true -> R.string.trigger_bad_time
                    else -> null
                }
            "interval" -> if ((minutes ?: 0) >= 5) null else R.string.trigger_bad_interval
            "notification" -> if (packageName.isNullOrBlank() && contains.isNullOrBlank()) R.string.trigger_bad_notification else null
            // B6: the kind must be a known device edge; a notification edge needs a filter like "notification".
            "event" ->
                when {
                    !EventMatcher.isValidKind(eventKind) -> R.string.trigger_bad_event_kind
                    eventKind == EventKinds.NOTIFICATION && packageName.isNullOrBlank() && contains.isNullOrBlank() ->
                        R.string.trigger_bad_notification
                    else -> null
                }
            "manual" -> null
            "once" ->
                when (val due = parseAt(at)) {
                    null -> R.string.trigger_bad_at
                    else -> if (due.isBefore(now)) R.string.trigger_past else null
                }
            else -> R.string.trigger_bad_type
        }

    /** [problem] as a sentence for the model (task_create), which has no resources; it names the argument to fix. */
    fun validate(now: LocalDateTime = LocalDateTime.now()): String? = problem(now)?.let { MODEL_TEXT.getValue(it) }

    companion object {
        private val AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        private val MODEL_TEXT =
            mapOf(
                R.string.trigger_bad_time to "time must be HH:mm (e.g. 08:30)",
                R.string.trigger_bad_interval to "minutes must be at least 5",
                R.string.trigger_bad_notification to "give packageName or contains",
                R.string.trigger_bad_at to "at must be yyyy-MM-dd HH:mm (e.g. 2026-11-20 09:00)",
                R.string.trigger_past to "at cannot be in the past",
                R.string.trigger_bad_days to "days must list 1 (Monday) … 7 (Sunday), e.g. 1,3,5",
                R.string.trigger_bad_type to
                    "trigger must be daily, weekly, interval, notification, once, event or manual",
                R.string.trigger_bad_event_kind to
                    "event_kind must be one of notification, app_foreground, charging, screen_on, screen_off, network",
            )

        fun parseAt(at: String?): LocalDateTime? = at?.trim()?.let { runCatching { LocalDateTime.parse(it, AT) }.getOrNull() }
    }
}

class TaskStore(
    dir: File,
    private val now: () -> Instant = { Instant.now() },
) {
    private val file = File(dir, "tasks.json")
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

    /** The one-time corruption notice (report §4.8); null once acknowledged or when nothing happened. */
    val corruption = MutableStateFlow<CorruptStoreNotice?>(null)

    fun acknowledgeCorruption() {
        corruption.value = null
    }

    private val recovery =
        CorruptJsonRecovery<AgentTask>(
            decode = { json.decodeFromString<List<AgentTask>>(it) },
            encode = { json.encodeToString(it) },
        )

    @Synchronized
    fun all(): List<AgentTask> =
        // A broken store must not read as "no tasks", which the next save would then make permanent (Y2):
        // the corrupt file is preserved with a timestamp and a valid .bak is restored (see CorruptJsonRecovery).
        recovery.readList(file, now(), corruption)

    @Synchronized
    fun save(tasks: List<AgentTask>) {
        file.parentFile?.mkdirs()
        recovery.saveList(file, tasks)
    }

    @Synchronized
    fun upsert(task: AgentTask) {
        val all = all()
        val old = all.firstOrNull { it.id == task.id }
        // Made at 14:00 for "every day 08:00" it must not run at once; the same when it is switched on or its time changes.
        val begins = old == null || old.trigger != task.trigger || (task.enabled && !old.enabled)
        save(all.filterNot { it.id == task.id } + if (begins) task.copy(since = now().toEpochMilli()) else task)
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val all = all()
        return all.any { it.id == id }.also { if (it) save(all.filterNot { t -> t.id == id }) }
    }

    @Synchronized
    fun update(
        id: String,
        change: (AgentTask) -> AgentTask,
    ) = all().firstOrNull { it.id == id }?.let { upsert(change(it)) }
}

/** "2026-12-20 21:00" as a person writes it ("20 Ara 2026 21:00"); the raw text when it is not a date. */
private fun onceText(
    at: String,
    locale: Locale,
): String = Trigger.parseAt(at)?.format(DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", locale)) ?: at
