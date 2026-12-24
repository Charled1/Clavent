package dev.clavent.health.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.clavent.health.DoseLog
import dev.clavent.health.DoseStatus
import dev.clavent.health.EntryType
import dev.clavent.health.FieldCipher
import dev.clavent.health.HealthBook
import dev.clavent.health.HealthEntry
import dev.clavent.health.LabDraft
import dev.clavent.health.LabResult
import dev.clavent.health.LabRow
import dev.clavent.health.Med
import dev.clavent.health.MedFrequency
import dev.clavent.health.MedKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime

/*
 * ADR-0045 slices 2-5 (health.db v2). Plain columns are what sorting and the reminder schedule need (kind, days, times
 * of day are not stored plainly: they live in the payload). Names, doses, texts and lab values are encrypted.
 */

@Entity(tableName = "med")
data class MedRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    @ColumnInfo(name = "start_day") val startDay: Long,
    @ColumnInfo(name = "end_day") val endDay: Long?,
    val payload: String,
)

@Entity(tableName = "dose_log", indices = [Index(value = ["med_id", "due_at"], unique = true)])
data class DoseRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "med_id") val medId: Long,
    @ColumnInfo(name = "due_at") val dueAt: Long,
    val status: String,
    val at: Long,
)

@Entity(tableName = "entry", indices = [Index("type", "at")])
data class EntryRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val at: Long,
    @ColumnInfo(name = "ended_at") val endedAt: Long?,
    val payload: String,
)

@Entity(tableName = "lab_result")
data class LabResultRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "taken_at") val takenAt: Long,
    val payload: String,
)

@Entity(tableName = "lab_draft")
data class DraftRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "taken_at") val takenAt: Long,
    val payload: String,
)

@Serializable
private data class MedP(val name: String, val dose: String, val freq: String, val times: List<String>, val note: String? = null)

@Serializable
private data class EntryP(val title: String, val body: String? = null, val score: Int? = null, val tags: List<String> = emptyList())

@Serializable
private data class LabP(
    val test: String,
    val text: String,
    val value: Double? = null,
    val unit: String = "",
    val low: Double? = null,
    val high: Double? = null,
    val range: String = "",
    val source: String = "",
)

@Serializable
private data class RowP(val test: String, val text: String, val unit: String = "", val range: String = "", val unsure: Boolean = false)

@Serializable
private data class DraftP(val source: String, val rows: List<RowP>)

private val json = Json { ignoreUnknownKeys = true }

private fun <T> FieldCipher.seal(
    s: KSerializer<T>,
    v: T,
) = encrypt(json.encodeToString(s, v))

/** Null when the row cannot be decrypted (key gone): such rows are skipped, never shown half. */
private fun <T> FieldCipher.open(
    s: KSerializer<T>,
    p: String,
): T? = runCatching { json.decodeFromString(s, decrypt(p)) }.getOrNull()

internal fun Med.toRow(c: FieldCipher) =
    MedRow(id, kind.key, start.toEpochDay(), end?.toEpochDay(), c.seal(MedP.serializer(), MedP(name, dose, frequency.text(), times.map { it.toString() }, note)))

internal fun MedRow.toMed(c: FieldCipher): Med? {
    val p = c.open(MedP.serializer(), payload) ?: return null
    return Med(
        id = id,
        kind = MedKind.byKey(kind) ?: return null,
        name = p.name,
        dose = p.dose,
        frequency = MedFrequency.parse(p.freq).getOrNull() ?: return null,
        times = p.times.mapNotNull { runCatching { LocalTime.parse(it) }.getOrNull() },
        start = LocalDate.ofEpochDay(startDay),
        end = endDay?.let(LocalDate::ofEpochDay),
        note = p.note,
    )
}

internal fun HealthEntry.toRow(c: FieldCipher) = EntryRow(id, type.key, at, endedAt, c.seal(EntryP.serializer(), EntryP(title, body, score, tags)))

internal fun EntryRow.toEntry(c: FieldCipher): HealthEntry? {
    val p = c.open(EntryP.serializer(), payload) ?: return null
    return HealthEntry(id, EntryType.byKey(type) ?: return null, at, p.title, p.body, p.score, p.tags, endedAt)
}

internal fun LabResult.toRow(c: FieldCipher) = LabResultRow(id, takenAt, c.seal(LabP.serializer(), LabP(test, valueText, value, unit, low, high, rangeText, source)))

internal fun LabResultRow.toLab(c: FieldCipher): LabResult? {
    val p = c.open(LabP.serializer(), payload) ?: return null
    return LabResult(id, takenAt, p.test, p.text, p.value, p.unit, p.low, p.high, p.range, p.source)
}

internal fun LabDraft.toRow(c: FieldCipher) =
    DraftRow(id, createdAt, takenAt, c.seal(DraftP.serializer(), DraftP(source, rows.map { RowP(it.test, it.valueText, it.unit, it.rangeText, it.unsure) })))

internal fun DraftRow.toDraft(c: FieldCipher): LabDraft? {
    val p = c.open(DraftP.serializer(), payload) ?: return null
    return LabDraft(id, createdAt, p.source, takenAt, p.rows.map { LabRow(it.test, it.text, it.unit, it.range, it.unsure) })
}

@Dao
interface HealthBookDao {
    @Query("SELECT * FROM med ORDER BY id")
    suspend fun meds(): List<MedRow>

    @Query("SELECT * FROM med WHERE id = :id")
    suspend fun med(id: Long): MedRow?

    @Upsert
    suspend fun upsertMed(r: MedRow): Long

    @Query("DELETE FROM med WHERE id = :id")
    suspend fun deleteMedRow(id: Long)

    @Query("DELETE FROM dose_log WHERE med_id = :id")
    suspend fun deleteDoses(id: Long)

    @Transaction
    suspend fun deleteMed(id: Long) {
        deleteDoses(id)
        deleteMedRow(id)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putDose(r: DoseRow)

    @Query("SELECT * FROM dose_log WHERE due_at BETWEEN :from AND :to ORDER BY due_at")
    suspend fun doses(
        from: Long,
        to: Long,
    ): List<DoseRow>

    @Query("SELECT * FROM entry WHERE (:type IS NULL OR type = :type) AND at BETWEEN :from AND :to ORDER BY at DESC")
    suspend fun entries(
        type: String?,
        from: Long,
        to: Long,
    ): List<EntryRow>

    @Query("SELECT * FROM entry WHERE id = :id")
    suspend fun entry(id: Long): EntryRow?

    @Upsert
    suspend fun upsertEntry(r: EntryRow): Long

    @Query("DELETE FROM entry WHERE id = :id")
    suspend fun deleteEntry(id: Long)

    @Query("DELETE FROM lab_result WHERE id IN (:ids)")
    suspend fun deleteLabs(ids: List<Long>)

    @Query("SELECT * FROM lab_result ORDER BY taken_at")
    suspend fun labs(): List<LabResultRow>

    @Insert
    suspend fun insertLabs(rows: List<LabResultRow>)

    @Query("SELECT * FROM lab_draft ORDER BY created_at DESC")
    suspend fun drafts(): List<DraftRow>

    @Upsert
    suspend fun upsertDraft(r: DraftRow): Long

    @Query("DELETE FROM lab_draft WHERE id = :id")
    suspend fun deleteDraft(id: Long)
}

class RoomHealthBook(
    private val dao: () -> HealthBookDao,
    private val cipher: FieldCipher,
) : HealthBook {
    constructor(dao: HealthBookDao, cipher: FieldCipher) : this({ dao }, cipher)

    private val tick = MutableStateFlow(0L)

    private fun changed() {
        tick.value++
    }

    /** @Upsert returns -1 for an update: keep the caller's id then. */
    private fun idOf(
        given: Long,
        returned: Long,
    ) = if (given != 0L) given else returned

    override suspend fun meds() = dao().meds().mapNotNull { it.toMed(cipher) }

    override suspend fun med(id: Long) = dao().med(id)?.toMed(cipher)

    override suspend fun saveMed(m: Med) = idOf(m.id, dao().upsertMed(m.toRow(cipher))).also { changed() }

    override suspend fun deleteMed(id: Long) {
        dao().deleteMed(id)
        changed()
    }

    override suspend fun logDose(l: DoseLog) {
        dao().putDose(DoseRow(0, l.medId, l.dueAt, l.status.name, l.at))
        changed()
    }

    override suspend fun doses(
        from: Long,
        to: Long,
    ) = dao().doses(from, to).mapNotNull { r ->
        runCatching { DoseLog(r.id, r.medId, r.dueAt, DoseStatus.valueOf(r.status), r.at) }.getOrNull()
    }

    override suspend fun entries(
        type: EntryType?,
        from: Long,
        to: Long,
    ) = dao().entries(type?.key, from, to).mapNotNull { it.toEntry(cipher) }

    override suspend fun entry(id: Long) = dao().entry(id)?.toEntry(cipher)

    override suspend fun saveEntry(e: HealthEntry) = idOf(e.id, dao().upsertEntry(e.toRow(cipher))).also { changed() }

    override suspend fun deleteEntry(id: Long) {
        dao().deleteEntry(id)
        changed()
    }

    override suspend fun labs() = dao().labs().mapNotNull { it.toLab(cipher) }

    override suspend fun saveLabs(rows: List<LabResult>) {
        dao().insertLabs(rows.map { it.copy(id = 0).toRow(cipher) })
        changed()
    }

    override suspend fun deleteLabs(ids: Collection<Long>) {
        ids.chunked(500).forEach { dao().deleteLabs(it) }
        changed()
    }

    override suspend fun drafts() = dao().drafts().mapNotNull { it.toDraft(cipher) }

    override suspend fun saveDraft(d: LabDraft) = idOf(d.id, dao().upsertDraft(d.toRow(cipher))).also { changed() }

    override suspend fun deleteDraft(id: Long) {
        dao().deleteDraft(id)
        changed()
    }

    override fun changes(): Flow<Long> = tick
}
