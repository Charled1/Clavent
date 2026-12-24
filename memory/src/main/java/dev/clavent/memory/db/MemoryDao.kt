package dev.clavent.memory.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import java.time.LocalDate

@Dao
interface MemoryDao {
    // ---- Screen notes ----
    @Insert fun insertScreen(row: ScreenNoteRow): Long

    @Query("SELECT DISTINCT day FROM screen_note ORDER BY day DESC")
    fun screenDays(): List<LocalDate>

    @Query("SELECT * FROM screen_note WHERE day = :day ORDER BY at_millis, id")
    fun screenDay(day: LocalDate): List<ScreenNoteRow>

    @Query(
        """
        SELECT screen_note.* FROM screen_note JOIN screen_note_fts ON screen_note.id = screen_note_fts.rowid
        WHERE screen_note_fts MATCH :match AND screen_note.day >= :since AND screen_note.day <= :until
          AND screen_note.app_folded LIKE :app ESCAPE '\'
        ORDER BY screen_note.at_millis DESC, screen_note.id DESC LIMIT :limit
        """,
    )
    fun searchScreen(
        match: String,
        app: String,
        since: LocalDate,
        until: LocalDate,
        limit: Int,
    ): List<ScreenNoteRow>

    @Query(
        """
        SELECT * FROM screen_note WHERE day >= :since AND day <= :until AND app_folded LIKE :app ESCAPE '\'
        ORDER BY at_millis DESC, id DESC LIMIT :limit
        """,
    )
    fun listScreen(
        app: String,
        since: LocalDate,
        until: LocalDate,
        limit: Int,
    ): List<ScreenNoteRow>

    @Query("DELETE FROM screen_note WHERE day < :cutoff")
    fun pruneScreen(cutoff: LocalDate): Int

    @Query("DELETE FROM screen_note WHERE day = :day")
    fun deleteScreenDay(day: LocalDate): Int

    @Query("DELETE FROM screen_note")
    fun deleteAllScreen(): Int

    // ---- Notifications ----
    @Insert fun insertNotification(row: NotificationRow): Long

    @Query("SELECT * FROM notification_note WHERE post_time >= :from AND post_time <= :to ORDER BY post_time, id")
    fun notificationsBetween(
        from: Long,
        to: Long,
    ): List<NotificationRow>

    @Query("DELETE FROM notification_note WHERE day < :cutoff")
    fun pruneNotifications(cutoff: LocalDate): Int

    // ---- Digests ----
    @Upsert fun upsertDigest(row: DigestRow)

    @Query("SELECT * FROM digest WHERE day = :day")
    fun digest(day: LocalDate): DigestRow?

    @Query("SELECT * FROM digest ORDER BY day DESC LIMIT 1")
    fun latestDigest(): DigestRow?

    @Query("SELECT * FROM digest ORDER BY day")
    fun allDigests(): List<DigestRow>

    @Query(
        """
        SELECT digest.* FROM digest JOIN digest_fts ON digest.rowid = digest_fts.rowid
        WHERE digest_fts MATCH :match AND digest.day >= :since AND digest.day <= :until
        ORDER BY digest.day DESC LIMIT :limit
        """,
    )
    fun searchDigests(
        match: String,
        since: LocalDate,
        until: LocalDate,
        limit: Int,
    ): List<DigestRow>

    @Query("DELETE FROM digest WHERE day = :day")
    fun deleteDigest(day: LocalDate): Int

    @Query("DELETE FROM digest")
    fun deleteAllDigests(): Int
}
