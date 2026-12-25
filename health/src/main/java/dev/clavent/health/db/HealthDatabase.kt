package dev.clavent.health.db

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import dev.clavent.health.FieldCipher
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthRepo
import dev.clavent.health.MINUTE_MS
import dev.clavent.health.Measurement
import dev.clavent.health.Reading
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One reading (ADR-0045). In the clear: metric, time, minute slot and source (for sorting, the same-slot rule and the
 * screen). [payload] holds the values and the note, encrypted with [FieldCipher].
 */
@Entity(tableName = "measurement", indices = [Index(value = ["metric", "minute", "source_key"], unique = true), Index("metric", "taken_at")])
data class MeasurementRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val metric: String,
    @ColumnInfo(name = "taken_at") val takenAt: Long,
    val minute: Long,
    val source: String,
    @ColumnInfo(name = "source_key") val sourceKey: String,
    val payload: String,
)

@Serializable
private data class Payload(
    val v1: Double,
    val v2: Double? = null,
    val q: Int? = null,
    val note: String? = null,
)

private val json = Json { ignoreUnknownKeys = true }

fun Measurement.toRow(cipher: FieldCipher): MeasurementRow =
    MeasurementRow(
        id = id,
        metric = metric.key,
        takenAt = takenAt,
        minute = takenAt / MINUTE_MS,
        source = source,
        sourceKey = source.lowercase(),
        payload = cipher.encrypt(json.encodeToString(Payload.serializer(), Payload(reading.v1, reading.v2, reading.quality, note))),
    )

/** Null for a row that cannot be read (unknown metric, key gone): it is skipped, never shown half. */
fun MeasurementRow.toMeasurement(cipher: FieldCipher): Measurement? {
    val m = HealthMetric.byKey(metric) ?: return null
    val p = runCatching { json.decodeFromString(Payload.serializer(), cipher.decrypt(payload)) }.getOrNull() ?: return null
    return Measurement(id, m, takenAt, Reading(p.v1, p.v2, p.q), source, p.note)
}

@Dao
interface HealthDao {
    @Query("SELECT * FROM measurement WHERE metric = :metric AND minute = :minute AND source_key = :sourceKey LIMIT 1")
    suspend fun slot(
        metric: String,
        minute: Long,
        sourceKey: String,
    ): MeasurementRow?

    @Insert
    suspend fun insert(row: MeasurementRow): Long

    @Update
    suspend fun update(row: MeasurementRow)

    @Query("SELECT * FROM measurement WHERE metric = :metric AND taken_at BETWEEN :from AND :to ORDER BY taken_at")
    suspend fun between(
        metric: String,
        from: Long,
        to: Long,
    ): List<MeasurementRow>

    @Query("SELECT * FROM measurement WHERE metric = :metric ORDER BY taken_at DESC LIMIT 1")
    suspend fun latest(metric: String): MeasurementRow?

    @Query("DELETE FROM measurement WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("SELECT COUNT(*) + COALESCE(MAX(id), 0) FROM measurement")
    fun changes(): Flow<Long>

    @Transaction
    suspend fun upsert(row: MeasurementRow): Boolean {
        val old = slot(row.metric, row.minute, row.sourceKey)
        if (old == null) insert(row.copy(id = 0)) else update(row.copy(id = old.id))
        return old != null
    }
}

@Database(
    entities = [MeasurementRow::class, MedRow::class, DoseRow::class, EntryRow::class, LabResultRow::class, DraftRow::class],
    version = 2,
    exportSchema = true,
)
abstract class HealthDatabase : RoomDatabase() {
    abstract fun dao(): HealthDao

    abstract fun bookDao(): HealthBookDao

    companion object {
        const val NAME = "health.db"

        fun open(context: Context): HealthDatabase = Room.databaseBuilder(context.applicationContext, HealthDatabase::class.java, NAME).addMigrations(MIGRATION_1_2).build()

        fun inMemory(context: Context): HealthDatabase = Room.inMemoryDatabaseBuilder(context, HealthDatabase::class.java).build()
    }
}

/** The phone's store: Room + field encryption. The DAO comes from a provider (perf report #3). */
class RoomHealthRepo(
    private val dao: () -> HealthDao,
    private val cipher: FieldCipher,
) : HealthRepo {
    constructor(dao: HealthDao, cipher: FieldCipher) : this({ dao }, cipher)

    override suspend fun upsert(m: Measurement): Boolean = dao().upsert(m.toRow(cipher)).also { tick.value++ }

    override suspend fun between(
        metric: HealthMetric,
        from: Long,
        to: Long,
    ) = dao().between(metric.key, from, to).mapNotNull { it.toMeasurement(cipher) }

    override suspend fun latest(metric: HealthMetric) = dao().latest(metric.key)?.toMeasurement(cipher)

    override suspend fun delete(ids: Collection<Long>) {
        ids.chunked(500).forEach { dao().delete(it) }
        tick.value++
    }

    // Its own tick: an update of the same reading leaves the row count alone, so a table query would not change.
    private val tick = MutableStateFlow(0L)

    override fun changes(): Flow<Long> = tick
}
