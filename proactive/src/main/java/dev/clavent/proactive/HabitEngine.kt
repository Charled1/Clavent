package dev.clavent.proactive

import dev.clavent.diag.DiagLog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** What the habit engine reads and writes; gathered by the app (usage events, chat history, audit log, prefs). */
class HabitInputs(
    val signals: () -> HabitSignals,
    val loadMemory: () -> HabitMemory,
    val saveMemory: (HabitMemory) -> Unit,
    val label: (String) -> String,
)

/**
 * Turns at most one habit pattern a day into a feed card. Local only: the detector is pure, the decision model's
 * gate is never asked (the recorded decision: suggestions go through the local filter), and no notification is
 * posted — the card waits in the Proactive feed and on Today.
 */
class HabitEngine(
    private val feed: ProactiveFeed,
    private val text: HabitText,
    private val inputs: HabitInputs,
    private val enabled: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val mutex = Mutex()

    /** Proposes at most one new card today; true when a card went into the feed. */
    suspend fun runOnce(): Boolean =
        mutex.withLock {
            if (!enabled()) {
                false
            } else {
                val now = Instant.ofEpochMilli(clock()).atZone(zone())
                val signals = runCatching(inputs.signals).getOrNull()
                val memory = runCatching(inputs.loadMemory).getOrDefault(HabitMemory())
                val muted = runCatching { feed.muted() }.getOrDefault(emptySet())
                val proposals =
                    signals?.let { HabitDetector.detect(it, now) }?.filterNot { (Kinds.HABIT_PREFIX + it.key) in muted }
                val pick = proposals?.let { HabitDetector.pickNew(it, memory, now.toLocalDate()) }
                if (pick == null) {
                    false
                } else {
                    propose(pick, memory, now)
                }
            }
        }

    private fun propose(
        pick: HabitProposal,
        memory: HabitMemory,
        now: ZonedDateTime,
    ): Boolean {
        val shown =
            if (pick.kind == HabitKind.APP_OPEN) {
                runCatching { inputs.label(pick.subject) }.getOrDefault(pick.subject)
            } else {
                pick.subject
            }
        val spec = HabitDrafts.specFor(pick, text.taskName(pick, shown), text.taskPrompt(pick, shown))
        val card =
            ProactiveCard(
                id = "habit:${pick.key}:${now.toLocalDate()}",
                source = CardSource.RULE,
                kind = Kinds.HABIT_PREFIX + pick.key,
                title = text.title(pick, shown),
                body = text.body(pick, shown),
                prompt = null,
                createdAt = clock(),
                route = Route.FEED,
                action = HabitDrafts.encode(spec),
            )
        val added = feed.add(card)
        if (added) {
            runCatching { inputs.saveMemory(HabitMemoryCodec.shown(memory, now.toLocalDate())) }
                .onFailure { DiagLog.error(TAG, "memory", it) }
            // Kind only: the pattern subject (a chat text, an app) never reaches the log.
            DiagLog.log(TAG, "proposed ${pick.kind}")
        }
        return added
    }

    private companion object {
        const val TAG = "proactive"
    }
}
