package dev.clavent.memory.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/** One saved route (İş 4b, ADR-0038). [steps] is NavPathCodec JSON; typed text is never part of it. */
@Entity(tableName = "nav_paths")
data class NavPathRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pkg: String,
    val request: String,
    val steps: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_used_at") val lastUsedAt: Long,
    val uses: Int,
    /** E9: [dev.clavent.navpaths.RouteState] name; rows from before v3 are ACTIVE. */
    @ColumnInfo(defaultValue = "'ACTIVE'") val state: String = "ACTIVE",
)

@Dao
interface NavPathDao {
    @Query("SELECT * FROM nav_paths ORDER BY last_used_at DESC")
    suspend fun all(): List<NavPathRow>

    @Upsert
    suspend fun upsert(row: NavPathRow): Long

    @Query("DELETE FROM nav_paths WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM nav_paths")
    suspend fun deleteAll()
}
