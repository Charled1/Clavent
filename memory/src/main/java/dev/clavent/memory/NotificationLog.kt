package dev.clavent.memory

import dev.clavent.assistant.SuggestionRules
import dev.clavent.policy.Hardline
import dev.clavent.tools.notify.NotificationEntry
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Notification history kept in the Obsidian vault next to screen memory (ADR-0013, "Bildirim geçmişi"): one note per day,
 * one line per notification. It lets suggestion cards survive a restart. Only files named `YYYY-MM-DD.md` directly inside
 * [dir] are ever written or deleted.
 *
 * Line: `- HH:mm · <app> · <title> — <text> <!-- pkg:<package> -->`
 */
class NotificationLog(private val dir: () -> File, private val zone: () -> ZoneId = { ZoneId.systemDefault() }) : NotificationHistory {
    private val lock = Any()

    override fun append(
        e: NotificationEntry,
        label: String,
    ): Boolean =
        synchronized(lock) {
            runCatching {
                val at = Instant.ofEpochMilli(e.postTime).atZone(zone())
                val folder = dir().apply { mkdirs() }
                val file = File(folder, "${at.toLocalDate()}.md")
                val head = if (file.exists()) "" else "---\ntags: [$TAG]\ndate: ${at.toLocalDate()}\n---\n"
                val body = "- ${TIME.format(at)}$SEP${clean(label)}$SEP${clean(e.title)}$DASH${clean(e.text)}".take(MAX_LINE)
                file.appendText("$head$body <!-- pkg:${clean(e.packageName)} -->\n")
            }.isSuccess
        }

    /** Notifications of the last [hours] hours, oldest first; keys are `restored:<date>:<line>`. */
    override fun recent(
        now: Instant,
        hours: Long,
    ): List<NotificationEntry> =
        synchronized(lock) {
            val from = now.minusSeconds(hours * 3600)
            val today = now.atZone(zone()).toLocalDate()
            (hours / 24 + 1 downTo 0).map { today.minusDays(it) }.flatMap { day -> read(day) }
                .filter { !Instant.ofEpochMilli(it.postTime).isBefore(from) && !Instant.ofEpochMilli(it.postTime).isAfter(now) }
        }

    /** Deletes day notes older than [keepDays] days (0 = keep forever). */
    override fun prune(
        keepDays: Int,
        today: LocalDate,
    ): Int =
        synchronized(lock) {
            if (keepDays <= 0) return 0
            val cutoff = today.minusDays(keepDays.toLong())
            (dir().listFiles() ?: emptyArray()).count { f ->
                val d = DAY.matchEntire(f.name)?.let { runCatching { LocalDate.parse(it.groupValues[1]) }.getOrNull() }
                d != null && d.isBefore(cutoff) && f.delete()
            }
        }

    /** Deletes every day note (only `YYYY-MM-DD.md` files directly in the folder). */
    fun deleteAll(): Int = synchronized(lock) { (dir().listFiles() ?: emptyArray()).count { DAY.matches(it.name) && it.delete() } }

    /** Every logged notification with its app label, oldest first: read once by the Room migration (ADR-0035). */
    fun all(): List<Pair<NotificationEntry, String>> =
        synchronized(lock) {
            (dir().listFiles() ?: emptyArray())
                .mapNotNull { f -> DAY.matchEntire(f.name)?.let { runCatching { LocalDate.parse(it.groupValues[1]) }.getOrNull() } }
                .sorted()
                .flatMap { readLabelled(it) }
        }

    private fun read(day: LocalDate): List<NotificationEntry> = readLabelled(day).map { it.first }

    private fun readLabelled(day: LocalDate): List<Pair<NotificationEntry, String>> {
        val f = File(dir(), "$day.md")
        if (!f.isFile) return emptyList()
        return runCatching { f.readLines() }.getOrDefault(emptyList()).mapIndexedNotNull { i, line -> parse(day, i, line) }
    }

    private fun parse(
        day: LocalDate,
        index: Int,
        line: String,
    ): Pair<NotificationEntry, String>? {
        val m = LINE.matchEntire(line) ?: return null
        val time = runCatching { LocalTime.parse(m.groupValues[1]) }.getOrNull() ?: return null
        val rest = m.groupValues[2]
        val afterApp = rest.substringAfter(SEP, "")
        return NotificationEntry(
            key = "restored:$day:$index",
            packageName = m.groupValues[3],
            title = afterApp.substringBefore(DASH),
            text = afterApp.substringAfter(DASH, ""),
            postTime = day.atTime(time).atZone(zone()).toInstant().toEpochMilli(),
        ) to rest.substringBefore(SEP)
    }

    companion object {
        const val TAG = "claude-phone/bildirim"
        private const val SEP = " · "
        private const val DASH = " — "
        private const val MAX_LINE = 300
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
        private val DAY = Regex("""(\d{4}-\d{2}-\d{2})\.md""")
        private val LINE = Regex("""- (\d{2}:\d{2}) · (.*) <!-- pkg:([^ ]*) -->""")

        /** One-time codes and money: words that keep a notification out of the vault whatever app posted it (bank SMS come from Messages). */
        private val SENSITIVE_TEXT =
            Regex(
                """(doğrulama|dogrulama|onay|tek kullanımlık|tek kullanimlik|şifre|sifre|parola|""" +
                    """verification|one-time|otp|passcode|security code).{0,40}\b\d{4,8}\b|""" +
                    """\b\d{4,8}\b.{0,40}(doğrulama|dogrulama|şifre|sifre|kod|code|otp)|""" +
                    """\d[\d.,]*\s?(tl|try|usd|eur)\b|₺\s?\d|\d\s?₺""",
                RegexOption.IGNORE_CASE,
            )

        /** A notification posted before this process started: the listener's catch-up at connect, already logged earlier. */
        fun isCatchUp(
            postTime: Long,
            startedAt: Long,
        ): Boolean = postTime < startedAt

        /** Content that never goes to the vault: a finance sender, a one-time code, an amount, or a bill. */
        fun sensitive(
            pkg: String,
            label: String?,
            title: String,
            text: String,
        ): Boolean =
            Hardline.isFinancialApp(pkg, label) || (pkg in SMS_PACKAGES && Hardline.isFinancialApp(null, title)) ||
                SENSITIVE_TEXT.containsMatchIn("$title $text") || SuggestionRules.isBill(title, text)

        /** Whose money notification this is: its id and the name to show; null when it is no bank's. A bank SMS is told by its sender. */
        fun bankOf(
            pkg: String,
            label: String?,
            title: String,
        ): Pair<String, String>? =
            when {
                Hardline.isFinancialApp(pkg, label) -> pkg to (label ?: pkg)
                pkg in SMS_PACKAGES && Hardline.isFinancialApp(null, title) -> "$pkg#${title.trim()}" to title.trim()
                else -> null
            }

        /**
         * SMS apps: there the title is the sender (a bank SMS says "Garanti BBVA"), so a finance word in it counts. In a chat
         * app the title is a person or group name, which says nothing about finance (İş 6 §5.5).
         */
        private val SMS_PACKAGES =
            setOf("com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging", "com.miui.smsextra")

        /** The folder next to the screen memory folder: `<parent>/Bildirimler`. */
        fun dirFor(memoryDir: String): File = File(File(memoryDir).parentFile, "Bildirimler")

        /** Same strict line as screen memory: no finance app (no exemption loosens it), no excluded app, not our own. */
        fun allowed(
            pkg: String,
            label: String?,
            ownPackage: String,
            excluded: Set<String>,
        ): Boolean = pkg != ownPackage && pkg !in excluded && !Hardline.isFinancialApp(pkg, label)

        /** One line, without our separators' look-alikes breaking the parse or the HTML comment. */
        private fun clean(s: String): String = s.replace(Regex("\\s+"), " ").trim().replace("<!--", "<!-").replace("-->", "->").replace(DASH, " - ")
    }
}
