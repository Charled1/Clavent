package dev.clavent.navpaths

import dev.clavent.memory.db.NavPathDao
import dev.clavent.memory.db.NavPathRow

/** Saved routes, most recently used first. */
interface NavPathStore {
    suspend fun all(): List<NavPath>

    /** id 0 inserts; returns the row id. */
    suspend fun upsert(p: NavPath): Long

    suspend fun delete(id: Long)

    suspend fun deleteAll()
}

class RoomNavPathStore(private val dao: () -> NavPathDao) : NavPathStore {
    override suspend fun all(): List<NavPath> =
        dao().all().mapNotNull { r ->
            // A row that no longer decodes (older format) is skipped, never a crash.
            runCatching {
                val state = runCatching { RouteState.valueOf(r.state) }.getOrDefault(RouteState.ACTIVE)
                NavPath(r.id, r.pkg, r.request, NavPathCodec.decode(r.steps), r.createdAt, r.lastUsedAt, r.uses, state)
            }.getOrNull()
        }

    override suspend fun upsert(p: NavPath): Long {
        val id = dao().upsert(NavPathRow(p.id, p.pkg, p.request, NavPathCodec.encode(p.steps), p.createdAt, p.lastUsedAt, p.uses, p.state.name))
        return if (p.id != 0L) p.id else id
    }

    override suspend fun delete(id: Long) = dao().delete(id)

    override suspend fun deleteAll() = dao().deleteAll()
}
