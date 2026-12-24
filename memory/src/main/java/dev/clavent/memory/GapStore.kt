package dev.clavent.memory

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.File

/** Who can close a gap (plugin-guard/gaps.js). */
@Serializable
enum class GapNeeds {
    /** A small tool of the agent's own over the tools it has. */
    @SerialName("tool")
    TOOL,

    /** A part the app does not have: an update. */
    @SerialName("app")
    APP,

    /** A permission or a sign-in only the user can give. */
    @SerialName("user")
    USER,

    /** Something the agent does not do. */
    @SerialName("never")
    NEVER,
}

private const val CLOSED_AFTER = 2

/** How a gap stands today. */
enum class GapStanding { WORKS, WORKED_ONCE, NEEDS_TOOL, NEEDS_APP, NEEDS_USER, NEVER }

/** A way the agent really tried, and where it ended. */
@Serializable
data class GapWay(val how: String, val stop: String = "")

/** A kind of work the agent had to give up, in its own general words; the user's request is not kept. */
@Serializable
data class Gap(
    val id: String,
    val name: String,
    val needs: GapNeeds,
    val missing: String,
    val tried: List<GapWay> = emptyList(),
    /** With [GapNeeds.USER]: what has to be given (`GRANTS` in task-abort.js). */
    val grant: String = "",
    /** When it could not be done, oldest first. */
    val misses: List<Long>,
    /** When the same request ended well. */
    val hits: List<Long> = emptyList(),
    val lastAt: Long,
) {
    private val hitsSince: List<Long> get() = (misses.maxOrNull() ?: 0).let { miss -> hits.filter { it > miss } }

    /** Once can be luck: only the second good end in a row closes the gap. */
    val standing: GapStanding
        get() =
            when {
                hitsSince.size >= CLOSED_AFTER -> GapStanding.WORKS
                hitsSince.isNotEmpty() -> GapStanding.WORKED_ONCE
                needs == GapNeeds.TOOL -> GapStanding.NEEDS_TOOL
                needs == GapNeeds.APP -> GapStanding.NEEDS_APP
                needs == GapNeeds.USER -> GapStanding.NEEDS_USER
                else -> GapStanding.NEVER
            }

    /** Since when it works, or null while it does not. */
    val worksSince: Long? get() = hitsSince.minOrNull()?.takeIf { standing == GapStanding.WORKS }
}

/** The book of what the agent could not do (ADR-0108), as the app shows it; the engine writes it. */
class GapStore(
    dir: File,
    now: () -> Long = System::currentTimeMillis,
) {
    private val book = EngineBook(dir, "gaps", now)

    /** Whether jobs that had to be given up are written down. */
    val enabled: Boolean get() = book.enabled

    /** Newest first, without what the user deleted. */
    fun all(): List<Gap> =
        book.all(Gap::id, Gap::lastAt) { EngineBook.json.decodeFromJsonElement<Gap>(it) }
            .filter { it.misses.isNotEmpty() }

    fun setEnabled(on: Boolean) = book.setEnabled(on)

    /** Deletes one gap; the same job failing again starts a new one. */
    fun forget(id: String): Boolean = all().any { it.id == id }.also { if (it) book.forget(id) }

    /** Deletes every gap kept so far. */
    fun clear() = book.clear()
}
