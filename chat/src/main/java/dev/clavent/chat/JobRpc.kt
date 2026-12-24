package dev.clavent.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** E13: replies of the engine's android/job/list and android/job/output (plugin-guard/jobs-ext.js). */
object JobRpc {
    data class Output(val text: String, val truncated: Boolean)

    fun list(reply: JsonElement?): List<JobInfo> =
        ((reply as? JsonObject)?.get("jobs") as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            JobInfo(
                id = o.str("id") ?: return@mapNotNull null,
                kind = o.str("kind").orEmpty(),
                label = o.str("label").orEmpty(),
                startedAt = o.long("startedAt") ?: 0L,
                status = o.str("status") ?: JobInfo.UNKNOWN,
                finishedAt = o.long("finishedAt"),
                detail = o.str("detail"),
            )
        }

    fun output(reply: JsonElement?): Output {
        val o = reply as? JsonObject ?: return Output("", false)
        return Output(o.str("text").orEmpty(), (o["truncated"] as? JsonPrimitive)?.booleanOrNull == true)
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
}

/**
 * E13: a reopened chat's cards after the engine's job list: listed jobs take the engine's state (new ones get a card);
 * a card that was running or unknown and is not listed stays "status unknown" (the engine no longer has it).
 */
fun reconcileJobs(
    items: List<ChatItem>,
    listed: List<JobInfo>,
    newKey: () -> String,
): List<ChatItem> {
    val ids = listed.map { it.id }.toSet()
    val marked =
        items.map {
            if (it is ChatItem.Job && it.info.id !in ids && (it.info.running || it.info.status == JobInfo.UNKNOWN)) {
                it.copy(info = it.info.copy(status = JobInfo.UNKNOWN))
            } else {
                it
            }
        }
    return listed.fold(marked) { acc, info -> upsertJob(acc, info, newKey) }
}

/**
 * The user's stop of [jobId] failed: usually the engine no longer has that job (it ended without a final event, or the
 * engine restarted), so its card would count as running forever. With the engine's job list ([listed]) the cards
 * follow it; when even the list fails (null), only the card the user tried to stop turns "status unknown".
 */
fun jobStopFailed(
    items: List<ChatItem>,
    jobId: String,
    listed: List<JobInfo>?,
    newKey: () -> String,
): List<ChatItem> {
    if (listed != null) return reconcileJobs(items, listed, newKey)
    return items.map {
        if (it is ChatItem.Job && it.info.id == jobId && it.info.running) it.copy(info = it.info.copy(status = JobInfo.UNKNOWN)) else it
    }
}
