package dev.clavent.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest

/**
 * Side-effecting calls whose result is unknown (ADR-0040, audit C.11), per owner (a chat session or a task run). A
 * repeat of the exact same call is asked first instead of run blindly. In memory only: an app restart forgets it.
 * Keys are hashes, so the arguments themselves are never kept.
 */
class UnknownLedger(private val now: () -> Long = System::currentTimeMillis) {
    private class Entry(val owner: String, val tool: String, val at: Long)

    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized fun record(
        owner: String,
        tool: String,
        args: JsonObject,
    ) {
        val k = key(owner, tool, args)
        entries.remove(k)
        entries[k] = Entry(owner, tool, now())
        while (entries.size > MAX) entries.remove(entries.keys.first())
    }

    @Synchronized fun contains(
        owner: String,
        tool: String,
        args: JsonObject,
    ): Boolean {
        val k = key(owner, tool, args)
        val e = entries[k] ?: return false
        if (now() - e.at > TTL_MS) {
            entries.remove(k)
            return false
        }
        return true
    }

    @Synchronized fun clear(
        owner: String,
        tool: String,
        args: JsonObject,
    ) {
        entries.remove(key(owner, tool, args))
    }

    /** Capture only writes already pending when the read starts. A replacement has a new identity. */
    @Synchronized fun beginRead(
        owner: String,
        covers: (String) -> Boolean,
    ): () -> Unit {
        val pending = entries.filterValues { it.owner == owner && covers(it.tool) }
        return {
            synchronized(this) {
                for ((key, entry) in pending) entries.remove(key, entry)
            }
        }
    }

    @Synchronized fun dropOwner(owner: String) {
        entries.values.removeAll { it.owner == owner }
    }

    companion object {
        const val TTL_MS = 600_000L
        const val MAX = 64

        fun key(
            owner: String,
            tool: String,
            args: JsonObject,
        ): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest("$owner\u0000$tool\u0000${canonical(args)}".toByteArray())
            return bytes.joinToString("") { "%02x".format(it) }
        }

        /** Object keys sorted at every level, so argument order does not make two equal calls differ. */
        private fun canonical(e: JsonElement): String =
            when (e) {
                is JsonObject -> e.entries.sortedBy { it.key }.joinToString(",", "{", "}") { "\"${it.key}\":${canonical(it.value)}" }
                is JsonArray -> e.joinToString(",", "[", "]") { canonical(it) }
                else -> e.toString()
            }
    }
}
