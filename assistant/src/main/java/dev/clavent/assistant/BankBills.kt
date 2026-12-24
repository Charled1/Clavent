package dev.clavent.assistant

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Bill notifications from finance apps never go to the vault. To keep their card after a restart, only the app and the
 * time are kept here (no amount, no text), newest per app, for 24 hours.
 */
class BankBills(private val read: () -> String?, private val write: (String) -> Unit) {
    @Serializable private data class Item(val pkg: String, val at: Long)

    private val lock = Any()

    fun record(
        pkg: String,
        postTime: Long,
    ) = synchronized(lock) {
        save((load().filterNot { it.pkg == pkg } + Item(pkg, postTime)).filter { it.at >= postTime - DAY })
    }

    fun recent(now: Long): List<Pair<String, Long>> =
        synchronized(lock) {
            load().filter { it.at in (now - DAY)..now }.sortedByDescending { it.at }.distinctBy { it.pkg }.map { it.pkg to it.at }
        }

    fun remove(pkg: String) = synchronized(lock) { save(load().filterNot { it.pkg == pkg }) }

    private fun load(): List<Item> = runCatching { Json.decodeFromString(LIST, read().orEmpty()) }.getOrDefault(emptyList())

    private fun save(items: List<Item>) = write(Json.encodeToString(LIST, items))

    private companion object {
        const val DAY = 24 * 3_600_000L
        val LIST = ListSerializer(Item.serializer())
    }
}
