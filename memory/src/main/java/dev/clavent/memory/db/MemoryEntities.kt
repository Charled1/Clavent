package dev.clavent.memory.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import java.time.LocalDate

/** One captured screen (ADR-0035). [folded] = folded app + title + text, the only column the FTS index sees. */
@Entity(tableName = "screen_note", indices = [Index("day"), Index("at_millis")])
data class ScreenNoteRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val day: LocalDate,
    val time: String,
    @ColumnInfo(name = "at_millis") val atMillis: Long,
    val app: String,
    val title: String,
    val text: String,
    @ColumnInfo(name = "app_folded") val appFolded: String,
    val folded: String,
)

/** External-content FTS4 over [ScreenNoteRow.folded]; Room keeps it in step with triggers. */
@Fts4(contentEntity = ScreenNoteRow::class)
@Entity(tableName = "screen_note_fts")
data class ScreenNoteFts(val folded: String)

@Entity(tableName = "notification_note", indices = [Index("post_time"), Index("day")])
data class NotificationRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "post_time") val postTime: Long,
    val day: LocalDate,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
)

/** One day's summary note. Written with upsert (never REPLACE) so the FTS triggers see an update. */
@Entity(tableName = "digest")
data class DigestRow(
    @PrimaryKey val day: LocalDate,
    val note: String,
    val folded: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Fts4(contentEntity = DigestRow::class)
@Entity(tableName = "digest_fts")
data class DigestFts(val folded: String)

class MemoryConverters {
    @TypeConverter fun fromDay(d: LocalDate): String = d.toString()

    @TypeConverter fun toDay(s: String): LocalDate = LocalDate.parse(s)
}
