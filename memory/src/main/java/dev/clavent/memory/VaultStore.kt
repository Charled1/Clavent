package dev.clavent.memory

import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Screen memory kept as plain Markdown in an Obsidian vault folder (ADR-0013): one note per day, one `##` section per
 * captured screen. The notes are the only store — there is no index — so Obsidian and other tools read the same data.
 *
 * Only files named `YYYY-MM-DD.md` directly inside [dir] are ever written or deleted; nothing else in the vault is touched.
 */
class VaultStore(private val dir: () -> File, private val zone: () -> ZoneId = { ZoneId.systemDefault() }) : ScreenNotes {
    /** One captured screen. */
    data class Capture(val atMillis: Long, val app: String, val title: String, val text: String)

    /** One stored section. [text] is the whole section body. */
    data class Entry(val date: LocalDate, val time: String, val app: String, val title: String, val text: String)

    private val lock = Any()

    /** Appends a section to the day's note, creating the folder and the note (with its YAML header) as needed. */
    override fun append(c: Capture): Boolean =
        synchronized(lock) {
            runCatching {
                val at = Instant.ofEpochMilli(c.atMillis).atZone(zone())
                val folder = dir().apply { mkdirs() }
                val file = File(folder, "${at.toLocalDate()}.md")
                val head = if (file.exists()) "" else "---\ntags: [$TAG]\ndate: ${at.toLocalDate()}\n---\n"
                val heading = listOf(TIME.format(at), oneLine(c.app), oneLine(c.title)).filter { it.isNotEmpty() }.joinToString(SEP)
                file.appendText("$head\n## $heading\n${escape(c.text)}\n")
            }.isSuccess
        }

    /** Whether the folder exists (or can be made) and accepts files. */
    override fun writable(): Boolean = runCatching { dir().let { (it.isDirectory || it.mkdirs()) && it.canWrite() } }.getOrDefault(false)

    /** Days that have a note, newest first. */
    override fun days(): List<LocalDate> = noteFiles().map { it.first }.sortedDescending()

    /** Sections of one day in the order they were written. */
    override fun read(date: LocalDate): List<Entry> {
        val file = File(dir(), "$date.md").takeIf { it.isFile } ?: return emptyList()
        return runCatching { parse(date, file.readText()) }.getOrDefault(emptyList())
    }

    /**
     * Sections whose app, title or text contain every word of [query] (case- and Turkish-letter-insensitive), newest
     * first. [app] narrows to app names containing it. An empty query lists everything in the range.
     */
    override fun search(
        query: String,
        app: String?,
        since: LocalDate?,
        until: LocalDate?,
        limit: Int,
    ): List<Entry> {
        val words = fold(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
        val appFilter = app?.let(::fold)?.takeIf { it.isNotBlank() }
        val out = ArrayList<Entry>()
        for (day in days()) {
            if (since != null && day < since) break
            if (until != null && day > until) continue
            for (e in read(day).asReversed()) {
                if (appFilter != null && appFilter !in fold(e.app)) continue
                val hay = fold(e.app + "\n" + e.title + "\n" + e.text)
                if (words.all { it in hay }) {
                    out += e
                    if (out.size >= limit) return out
                }
            }
        }
        return out
    }

    /** Deletes day notes older than [keepDays] days (0 = keep forever). Returns how many were removed. */
    override fun prune(
        keepDays: Int,
        today: LocalDate,
    ): Int {
        if (keepDays <= 0) return 0
        val cutoff = today.minusDays(keepDays.toLong())
        return synchronized(lock) { noteFiles().count { (day, file) -> day < cutoff && file.delete() } }
    }

    override fun deleteDay(date: LocalDate): Boolean =
        synchronized(lock) { noteFiles().any { (day, file) -> day == date && file.delete() } }

    /** Removes every day note (and the folder when that leaves it empty). Other files in the folder stay. */
    override fun deleteAll(): Int =
        synchronized(lock) {
            val n = noteFiles().count { it.second.delete() }
            dir().takeIf { it.isDirectory && it.list().isNullOrEmpty() }?.delete()
            n
        }

    private fun noteFiles(): List<Pair<LocalDate, File>> =
        dir().listFiles().orEmpty().mapNotNull { f ->
            if (!f.isFile || !NAME.matches(f.name)) return@mapNotNull null
            runCatching { LocalDate.parse(f.name.removeSuffix(".md")) }.getOrNull()?.let { it to f }
        }

    companion object {
        const val TAG = "ekran-hafizasi"
        private const val SEP = " · "
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
        private val NAME = Regex("\\d{4}-\\d{2}-\\d{2}\\.md")
        private val HEADING = Regex("^## (\\d{2}:\\d{2})(?: · (.*))?$")

        /** Lower-cases and maps Turkish letters to ASCII so "İstanbul", "istanbul" and "ISTANBUL" all match. */
        fun fold(s: String): String =
            buildString(s.length) {
                for (ch in s) append(
                    when (ch) {
                        'İ', 'I', 'ı', 'i' -> 'i'
                        'Ş', 'ş' -> 's'
                        'Ğ', 'ğ' -> 'g'
                        'Ü', 'ü' -> 'u'
                        'Ö', 'ö' -> 'o'
                        'Ç', 'ç' -> 'c'
                        else -> ch.lowercaseChar()
                    },
                )
            }

        fun parse(
            date: LocalDate,
            note: String,
        ): List<Entry> {
            val out = ArrayList<Entry>()
            var time: String? = null
            var app = ""
            var title = ""
            val body = StringBuilder()

            fun flush() {
                time?.let { out += Entry(date, it, app, title, body.toString().trim('\n')) }
                body.clear()
            }
            for (line in note.lineSequence()) {
                val m = HEADING.matchEntire(line)
                if (m != null) {
                    flush()
                    time = m.groupValues[1]
                    val rest = m.groupValues[2].split(SEP, limit = 2)
                    app = rest.getOrElse(0) { "" }
                    title = rest.getOrElse(1) { "" }
                } else if (time != null) {
                    body.append(unescape(line)).append('\n')
                }
            }
            flush()
            return out
        }

        private fun oneLine(s: String) = s.replace('\n', ' ').replace('\r', ' ').replace("·", "-").trim().take(80)

        /** Screen text must not be able to start a section or a front-matter block of its own. */
        private fun escape(text: String) =
            text.lineSequence().joinToString("\n") { if (it.startsWith("#") || it.startsWith("---")) "\\$it" else it }

        private fun unescape(line: String) = if (line.startsWith("\\#") || line.startsWith("\\---")) line.drop(1) else line
    }
}
