package dev.clavent.memory

import java.time.LocalDate

/** Preserve independent raw records. Suppress matched rows before search results or summaries leave the store. */
class RecallScreens(private val source: ScreenNotes, private val memory: UserMemoryStore) : ScreenNotes by source {
    private fun visible(rows: List<VaultStore.Entry>): List<VaultStore.Entry> {
        val hidden = memory.hiddenFromRecall()
        return rows.filterNot { hidden(it.title + "\n" + it.text) }
    }

    override fun read(date: LocalDate) = visible(source.read(date))

    override fun search(
        query: String,
        app: String?,
        since: LocalDate?,
        until: LocalDate?,
        limit: Int,
    ) = visible(source.search(query, app, since, until, limit))
}

class RecallDigests(private val source: DigestStore, private val memory: UserMemoryStore) : DigestStore by source {
    override fun read(date: LocalDate): String? = source.read(date)?.takeUnless(memory.hiddenFromRecall())

    override fun latest(): Digest? = source.latest()?.takeUnless { memory.hiddenFromRecall()(it.note) }

    override fun search(
        query: String,
        since: LocalDate?,
        until: LocalDate?,
        limit: Int,
    ): List<Digest> = visible(source.search(query, since, until, limit))

    override fun all() = visible(source.all())

    override fun write(
        date: LocalDate,
        note: String,
    ) {
        check(!memory.hiddenFromRecall()(note)) { "Summary contains forgotten information" }
        source.write(date, note)
    }

    private fun visible(rows: List<Digest>): List<Digest> {
        val hidden = memory.hiddenFromRecall()
        return rows.filterNot { hidden(it.note) }
    }
}
