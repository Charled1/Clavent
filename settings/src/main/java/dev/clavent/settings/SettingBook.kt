package dev.clavent.settings

import dev.clavent.engine.CrewState
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** How far an agent may move a setting by itself. */
enum class SettingReach {
    /** Anywhere among the allowed values. */
    FREE,

    /** Only towards less than the user chose; more costs money or wakes, so the user answers a card for it. */
    LESS,

    /** The user's own taste: anywhere, but only when the user asked for it in the chat. */
    ASKED,
}

/** One technical setting an area's agent looks after. [values] run from least to most, which is what [SettingReach.LESS] compares. */
class AreaSetting(
    val key: String,
    /** The crew agent it belongs to. */
    val owner: String,
    /** For the model, in English. */
    val about: String,
    /** The allowed values from least to most; null = free text that [valid] judges. */
    val values: List<String>?,
    val read: () -> String,
    val write: (String) -> Unit,
    val reach: SettingReach = SettingReach.FREE,
    val valid: (String) -> Boolean = { true },
    /** What [values] says for the model, when the whole list would be long. */
    val allowed: String = values?.joinToString(" | ").orEmpty(),
) {
    fun accepts(value: String) = (values == null || value in values) && valid(value)

    fun above(
        value: String,
        ceiling: String,
    ) = values != null && values.indexOf(value) > values.indexOf(ceiling)
}

enum class ChangeResult {
    /** Written down before the setting was touched; a start that finds it puts the old value back. */
    STARTED,

    /** Read back and in force. */
    VERIFIED,

    /** The new value did not hold; the old one is back. */
    REVERTED,
}

@Serializable
data class SettingChange(
    val id: String,
    val key: String,
    val owner: String,
    val old: String,
    val new: String,
    val reason: String,
    val at: Long,
    /** The agent's id, or [USER]. */
    val by: String,
    /** When the old value comes back by itself; null = it stays. */
    val until: Long? = null,
    val result: ChangeResult = ChangeResult.STARTED,
    /** The change this one put back. */
    val undoes: String? = null,
) {
    companion object {
        const val USER = "user"
    }
}

@Serializable
private data class BookPage(
    /** Newest first. */
    val changes: List<SettingChange> = emptyList(),
    val locked: Set<String> = emptySet(),
    /** What the user last chose where an agent may only go lower. */
    val ceilings: Map<String, String> = emptyMap(),
)

/**
 * ADR-0131: the one way an agent changes a technical setting of its area. What was, what is, why, for how long and
 * whether it held are kept; the user's lock, pause and ceiling hold for every call, and a change that cannot be read
 * back is put back. An unreadable book refuses the agent, because the locks are in it.
 */
class SettingBook(
    private val file: File,
    val settings: List<AreaSetting>,
    private val crew: () -> CrewState,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    sealed interface Outcome {
        data class Done(val change: SettingChange) : Outcome

        /** [why] is for the model; [needsUser]: the user's card can still allow it. */
        data class Refused(
            val why: String,
            val needsUser: Boolean = false,
        ) : Outcome
    }

    private val byKey = settings.associateBy { it.key }

    init {
        require(byKey.size == settings.size) { "a setting key is there twice" }
    }

    fun setting(key: String): AreaSetting? = byKey[key]

    fun of(owner: String): List<AreaSetting> = settings.filter { it.owner == owner }

    private fun page(): BookPage? = runCatching { if (file.exists()) json.decodeFromString<BookPage>(file.readText()) else BookPage() }.getOrNull()

    fun readable(): Boolean = page() != null

    fun changes(owner: String? = null): List<SettingChange> = page()?.changes.orEmpty().filter { owner == null || it.owner == owner }

    fun last(key: String): SettingChange? = changes().firstOrNull { it.key == key && it.result == ChangeResult.VERIFIED }

    fun locked(key: String): Boolean {
        val s = byKey[key] ?: return true
        return s.owner in crew().locked || key in (page() ?: return true).locked
    }

    /** True when putting [change] back would restore exactly what it replaced. */
    fun undoable(change: SettingChange): Boolean {
        val s = byKey[change.key] ?: return false
        return change.undoes == null && last(change.key)?.id == change.id && s.read() == change.new && s.accepts(change.old)
    }

    fun lastUndoable(owner: String): SettingChange? = changes(owner).firstOrNull(::undoable)

    /**
     * Puts [key] at [value] for its owner. [asked]: the user wanted it in the chat, which passes a pause and an earlier
     * undo, never a lock. [allowed]: the user answered a card for going above the ceiling.
     */
    @Synchronized
    fun set(
        key: String,
        value: String,
        reason: String,
        hours: Int? = null,
        asked: Boolean = false,
        allowed: Boolean = false,
    ): Outcome {
        val s = byKey[key] ?: return Outcome.Refused("there is no agent-managed setting $key; what is not in crew_settings belongs to the user")
        val page = page() ?: return Outcome.Refused("the record of settings is unreadable, so the user's locks are not known")
        val old = s.read()
        val ceiling = ceiling(page, s, old)
        val own = if (asked) null else unasked(page, s, value)
        val no =
            when {
                locked(key) -> Outcome.Refused("the user locked $key; only the user unlocks it")
                !s.accepts(value) -> Outcome.Refused("$key takes: ${s.allowed}")
                reason.isBlank() -> Outcome.Refused("say why")
                hours != null && hours !in HOURS -> Outcome.Refused("hours must be ${HOURS.first} to ${HOURS.last}")
                value == old -> Outcome.Refused("$key is already $old (no change)")
                own != null -> Outcome.Refused(own)
                ceiling != null && !allowed && s.above(value, ceiling) ->
                    Outcome.Refused("$key above $ceiling needs the user's own yes", needsUser = true)
                else -> null
            }
        if (no != null) return no
        val now = clock()
        val change = SettingChange(newId(), key, s.owner, old, value, reason.trim().take(MAX_REASON), now, s.owner, hours?.let { now + it * HOUR_MS })
        val ceilings = if (ceiling == null) page.ceilings else page.ceilings + (key to if (allowed && s.above(value, ceiling)) value else ceiling)
        return apply(s, change, page.copy(ceilings = ceilings))
    }

    /** Why the agent may not do it of its own accord; null when it may. */
    private fun unasked(
        page: BookPage,
        s: AreaSetting,
        value: String,
    ): String? =
        when {
            !crew().works(s.owner, clock()) -> "${s.owner} is paused or not on the crew"
            s.reach == SettingReach.ASKED -> "${s.key} is the user's own taste; change it only when the user asks"
            undoneByUser(page, s.key, value) -> "the user put this value back; leave it unless the user asks"
            else -> null
        }

    /** Puts back what the last change of [key] replaced. Narrower or wider, it is the value the user had, so it needs no card. */
    @Synchronized
    fun undo(change: SettingChange): Outcome {
        val page = page() ?: return Outcome.Refused("the record of settings is unreadable")
        val s = byKey[change.key] ?: return Outcome.Refused("no such setting")
        if (locked(change.key)) return Outcome.Refused("${change.key} is locked by the user")
        if (!undoable(change)) return Outcome.Refused("${change.key} has changed since")
        return apply(s, SettingChange(newId(), s.key, s.owner, change.new, change.old, REVERT, clock(), SettingChange.USER, undoes = change.id), page)
    }

    /** False when it could not be kept: the caller must not say it is locked. */
    @Synchronized
    fun lock(
        key: String,
        on: Boolean,
    ): Boolean {
        if (key !in byKey) return false
        val page = page() ?: return false
        return save(page.copy(locked = if (on) page.locked + key else page.locked - key))
    }

    /** Ends what was for a time and finishes what a dead process left half done. A lock holds the value where it is. */
    @Synchronized
    fun sweep() {
        val first = page() ?: return
        first.changes.filter { it.result == ChangeResult.STARTED }.forEach { left ->
            byKey[left.key]?.let { if (it.read() != left.old) it.write(left.old) }
            page()?.let { save(it.with(left.copy(result = ChangeResult.REVERTED))) }
        }
        val now = clock()
        settings.mapNotNull { last(it.key) }.filter { it.until != null && it.until <= now }.forEach { due ->
            val s = byKey.getValue(due.key)
            if (!locked(due.key) && undoable(due)) {
                apply(s, SettingChange(newId(), s.key, s.owner, due.new, due.old, TIME_UP, now, s.owner, undoes = due.id), page() ?: return)
            }
        }
    }

    /** When the next timed change ends; null = none. */
    fun nextDue(): Long? = settings.mapNotNull { last(it.key) }.filter { it.until != null && undoable(it) && !locked(it.key) }.minOfOrNull { it.until!! }

    /**
     * Runs [work], which changes settings of this book in its own way, under the same rules: a locked setting and one above
     * the user's ceiling go back to what they were, every other change is written down. Returns the keys that were put back.
     */
    suspend fun <T> watch(
        reason: String,
        keys: Collection<String>,
        work: suspend () -> T,
    ): Pair<T, List<String>> {
        val before = keys.mapNotNull(byKey::get).associateWith { it.read() }
        try {
            val out = work()
            return out to note(before, reason)
        } catch (e: Throwable) {
            note(before, reason)
            throw e
        }
    }

    @Synchronized
    private fun note(
        before: Map<AreaSetting, String>,
        reason: String,
    ): List<String> =
        before.mapNotNull { (s, old) ->
            val new = s.read()
            if (new == old) return@mapNotNull null
            val page = page()
            val cap = page?.let { ceiling(it, s, old) }
            val held = page == null || locked(s.key) || (cap != null && s.above(new, cap))
            if (held) s.write(old)
            val change = SettingChange(newId(), s.key, s.owner, old, new, reason, clock(), s.owner, result = if (held) ChangeResult.REVERTED else ChangeResult.VERIFIED)
            page?.let { save(it.copy(ceilings = cap?.let { c -> it.ceilings + (s.key to c) } ?: it.ceilings).with(change)) }
            s.key.takeIf { held }
        }

    /** The user's own value: the kept one while the last change is still an agent's and in force, else what stands now. */
    private fun ceiling(
        page: BookPage,
        s: AreaSetting,
        now: String,
    ): String? {
        if (s.reach != SettingReach.LESS) return null
        val last = page.changes.firstOrNull { it.key == s.key && it.result == ChangeResult.VERIFIED }
        return if (last != null && last.new == now) page.ceilings[s.key] ?: now else now
    }

    private fun undoneByUser(
        page: BookPage,
        key: String,
        value: String,
    ) = page.changes.any { it.key == key && it.by == SettingChange.USER && it.old == value && it.result == ChangeResult.VERIFIED && clock() < it.at + UNDO_HOLD_MS }

    private fun apply(
        s: AreaSetting,
        change: SettingChange,
        page: BookPage,
    ): Outcome {
        if (!save(page.with(change))) return Outcome.Refused("the change could not be written down, so it was not made")
        val held = runCatching { s.write(change.new) }.isSuccess && runCatching { s.read() }.getOrNull() == change.new
        if (!held) runCatching { s.write(change.old) }
        val done = change.copy(result = if (held) ChangeResult.VERIFIED else ChangeResult.REVERTED)
        val kept = save(page.with(done))
        return when {
            !held -> Outcome.Refused("${s.key} did not hold; ${change.old} is back")
            !kept -> {
                runCatching { s.write(change.old) }
                Outcome.Refused("the result could not be written down; ${change.old} is back")
            }
            else -> Outcome.Done(done)
        }
    }

    private fun BookPage.with(change: SettingChange) = copy(changes = (listOf(change) + changes.filter { it.id != change.id }).sortedByDescending { it.at }.take(MAX_CHANGES))

    private fun save(page: BookPage): Boolean =
        runCatching {
            file.parentFile!!.mkdirs()
            val tmp = File(file.parentFile, ".${file.name}.tmp")
            tmp.writeText(json.encodeToString(page) + "\n")
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }.isSuccess

    private fun newId() = UUID.randomUUID().toString().take(8)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val MAX_CHANGES = 300
        private const val MAX_REASON = 300
        private const val HOUR_MS = 3_600_000L

        /** ADR-0079's rule for futures, for every area. */
        const val UNDO_HOLD_MS = 14 * 24 * HOUR_MS
        val HOURS = 1..24 * 30
        const val REVERT = "put back by the user"
        const val TIME_UP = "its time was up"
    }
}
