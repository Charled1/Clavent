package dev.clavent.proactive

import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The task a habit card's "Kur" (Set up) button hands to the editor, in the card's action field. */
@Serializable
data class HabitDraftSpec(
    val name: String,
    val prompt: String,
    val triggerType: String,
    val time: String,
    val days: List<Int>? = null,
)

/** Encodes and decodes [HabitDraftSpec]s inside a feed card's `action` (prefix + JSON). */
object HabitDrafts {
    const val ACTION_PREFIX = "habit:"

    private const val WEEKDAY_FIRST = 1
    private const val WEEKDAY_LAST = 5

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(spec: HabitDraftSpec): String = ACTION_PREFIX + json.encodeToString(HabitDraftSpec.serializer(), spec)

    fun decode(action: String?): HabitDraftSpec? =
        action?.takeIf { it.startsWith(ACTION_PREFIX) }?.let { raw ->
            runCatching {
                json.decodeFromString(HabitDraftSpec.serializer(), raw.removePrefix(ACTION_PREFIX))
            }.getOrNull()
        }

    /** The editor draft for a card action; null when the action is not a habit draft. Nothing is saved by this. */
    fun taskFromAction(action: String?): AgentTask? =
        decode(action)?.let { spec ->
            AgentTask(
                name = spec.name,
                prompt = spec.prompt,
                trigger = Trigger(spec.triggerType, time = spec.time, days = spec.days),
            )
        }

    /** The spec for [proposal]: daily at the pattern's time, or weekly Mon–Fri for a weekday pattern. */
    fun specFor(
        proposal: HabitProposal,
        name: String,
        prompt: String,
    ): HabitDraftSpec =
        if (proposal.weekdaysOnly) {
            HabitDraftSpec(name, prompt, "weekly", proposal.time, (WEEKDAY_FIRST..WEEKDAY_LAST).toList())
        } else {
            HabitDraftSpec(name, prompt, "daily", proposal.time)
        }
}
