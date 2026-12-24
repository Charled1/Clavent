package dev.clavent.health

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Dated notes of the Files and Mind tabs (ADR-0045 slices 4-5). */
enum class EntryType(val key: String) {
    COMPLAINT("complaint"),
    REPORT("report"),
    DOCTOR_NOTE("doctor_note"),

    /** What the user wants to ask at the next visit; it stands on the doctor page. */
    QUESTION("question"),
    STRESS("stress"),
    ;

    companion object {
        fun byKey(k: String?) = entries.firstOrNull { it.key == k?.trim()?.lowercase() }

        val KEYS = entries.map { it.key }
    }
}

/**
 * A complaint (score = severity 1-10, [endedAt] when it is over), a report (x-ray, echo: title + text), a note for the
 * doctor, or a stress check (score 1-10, tags = triggers).
 */
data class HealthEntry(
    val id: Long = 0,
    val type: EntryType,
    val at: Long,
    val title: String,
    val body: String? = null,
    val score: Int? = null,
    val tags: List<String> = emptyList(),
    val endedAt: Long? = null,
)

/** One confirmed lab value (slice 3). [value] is null for a non-numeric result ("negative"). */
data class LabResult(
    val id: Long = 0,
    val takenAt: Long,
    val test: String,
    val valueText: String,
    val value: Double?,
    val unit: String,
    val low: Double?,
    val high: Double?,
    val rangeText: String,
    val source: String,
) {
    /** -1 below, 1 above, 0 inside, null when the lab gave no numeric range. Numbers only, never a judgement. */
    fun side(): Int? {
        val v = value ?: return null
        if (low == null && high == null) return null
        return when {
            low != null && v < low -> -1
            high != null && v > high -> 1
            else -> 0
        }
    }
}

/** A row read from a lab sheet, waiting for the user's confirmation. [unsure]: the reader was not sure; shown yellow. */
data class LabRow(
    val test: String,
    val valueText: String,
    val unit: String,
    val rangeText: String,
    val unsure: Boolean,
)

/** A lab sheet read on the phone, saved only after the user confirms it on the Health screen. */
data class LabDraft(
    val id: Long = 0,
    val createdAt: Long,
    val source: String,
    val takenAt: Long,
    val rows: List<LabRow>,
)

/** Everything in the Health area that is not a measurement. Room + field encryption on the phone, in memory in tests. */
interface HealthBook {
    suspend fun meds(): List<Med>

    suspend fun med(id: Long): Med?

    /** Inserts when id is 0, else replaces; returns the id. */
    suspend fun saveMed(m: Med): Long

    suspend fun deleteMed(id: Long)

    /** One answer per dose: a second answer for the same med and due time replaces the first. */
    suspend fun logDose(l: DoseLog)

    suspend fun doses(
        from: Long,
        to: Long,
    ): List<DoseLog>

    suspend fun entries(
        type: EntryType?,
        from: Long,
        to: Long,
    ): List<HealthEntry>

    suspend fun entry(id: Long): HealthEntry?

    suspend fun saveEntry(e: HealthEntry): Long

    suspend fun deleteEntry(id: Long)

    suspend fun labs(): List<LabResult>

    suspend fun saveLabs(rows: List<LabResult>)

    /** Removes the lab rows with these ids (health_delete, after the user's yes). */
    suspend fun deleteLabs(ids: Collection<Long>)

    suspend fun drafts(): List<LabDraft>

    suspend fun saveDraft(d: LabDraft): Long

    suspend fun deleteDraft(id: Long)

    fun changes(): Flow<Long>
}

class InMemoryHealthBook : HealthBook {
    private val meds = mutableListOf<Med>()
    private val doses = mutableListOf<DoseLog>()
    private val entries = mutableListOf<HealthEntry>()
    private val labs = mutableListOf<LabResult>()
    private val drafts = mutableListOf<LabDraft>()
    private var next = 1L
    private val tick = MutableStateFlow(0L)

    private fun changed() {
        tick.value++
    }

    override suspend fun meds() = meds.sortedBy { it.id }

    override suspend fun med(id: Long) = meds.firstOrNull { it.id == id }

    override suspend fun saveMed(m: Med): Long {
        val id = if (m.id == 0L) next++ else m.id
        meds.removeAll { it.id == id }
        meds += m.copy(id = id)
        changed()
        return id
    }

    override suspend fun deleteMed(id: Long) {
        meds.removeAll { it.id == id }
        doses.removeAll { it.medId == id }
        changed()
    }

    override suspend fun logDose(l: DoseLog) {
        doses.removeAll { it.medId == l.medId && it.dueAt == l.dueAt }
        doses += l.copy(id = if (l.id == 0L) next++ else l.id)
        changed()
    }

    override suspend fun doses(
        from: Long,
        to: Long,
    ) = doses.filter { it.dueAt in from..to }.sortedBy { it.dueAt }

    override suspend fun entries(
        type: EntryType?,
        from: Long,
        to: Long,
    ) = entries.filter { (type == null || it.type == type) && it.at in from..to }.sortedByDescending { it.at }

    override suspend fun entry(id: Long) = entries.firstOrNull { it.id == id }

    override suspend fun saveEntry(e: HealthEntry): Long {
        val id = if (e.id == 0L) next++ else e.id
        entries.removeAll { it.id == id }
        entries += e.copy(id = id)
        changed()
        return id
    }

    override suspend fun deleteEntry(id: Long) {
        entries.removeAll { it.id == id }
        changed()
    }

    override suspend fun labs() = labs.sortedBy { it.takenAt }

    override suspend fun saveLabs(rows: List<LabResult>) {
        rows.forEach { labs += it.copy(id = next++) }
        changed()
    }

    override suspend fun deleteLabs(ids: Collection<Long>) {
        labs.removeAll { it.id in ids }
        changed()
    }

    override suspend fun drafts() = drafts.sortedByDescending { it.createdAt }

    override suspend fun saveDraft(d: LabDraft): Long {
        val id = if (d.id == 0L) next++ else d.id
        drafts.removeAll { it.id == id }
        drafts += d.copy(id = id)
        changed()
        return id
    }

    override suspend fun deleteDraft(id: Long) {
        drafts.removeAll { it.id == id }
        changed()
    }

    override fun changes(): Flow<Long> = tick
}
