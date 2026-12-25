package dev.clavent.memory

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** ADR-0073: per item extracted text is capped so one large PDF cannot bloat the on-device index. */
const val ARCHIVE_TEXT_CAP = 4_000

/** What an indexed personal file turned out to be; a receipt is the heuristic's call, not the source's. */
enum class ArchiveFileKind { PHOTO, PDF, RECEIPT }

/** Where a candidate came from, before its text is read: gallery bucket photo or SAF-folder PDF. */
enum class ArchiveSourceKind { PHOTO, PDF }

/**
 * One file the user chose to index: its stable [uri] (MediaStore or SAF document uri), display [title],
 * file [dateMs]/[modifiedMs]/[sizeBytes] fingerprint, the [path] OCR reads (null for SAF-only files),
 * the extracted [text] (capped at [ARCHIVE_TEXT_CAP]) and an [embedding] when a local embedder gave one.
 * The index file itself never leaves the device and its text is never logged.
 */
@Serializable
data class ArchiveFileEntry(
    val uri: String,
    val title: String,
    val kind: ArchiveFileKind,
    val dateMs: Long,
    val modifiedMs: Long,
    val sizeBytes: Long,
    val text: String,
    val path: String? = null,
    val embedding: List<Double>? = null,
)

/** One file an indexer found in a user-picked source; [ArchiveIndexUpdater] decides whether it needs reading. */
data class ArchiveCandidate(
    val uri: String,
    val title: String,
    val sourceKind: ArchiveSourceKind,
    val dateMs: Long,
    val modifiedMs: Long,
    val sizeBytes: Long,
    val path: String? = null,
)

/**
 * Pure receipt heuristic over extracted text (ADR-0073): a receipt names a total or VAT (TOPLAM / TOTAL /
 * KDV / FİŞ, Turkish letters folded) and shows a currency amount; a strong total word with a date and a
 * decimal amount also counts, for OCR that drops the currency sign. A price alone is not a receipt.
 */
object ReceiptHeuristic {
    private val KEYWORDS = setOf("toplam", "total", "kdv", "fis")
    private val STRONG_KEYWORDS = setOf("toplam", "total")
    private val AMOUNT_AFTER = Regex("""\d[\d.,]*\d\s*(?:₺|tl|usd|eur|\$|€)""")
    private val AMOUNT_BEFORE = Regex("""(?:\$|€|₺)\s*\d[\d.,]*\d""")
    private val DECIMAL = Regex("""\d+[.,]\d{2}""")
    private val DATE = Regex("""\d{1,2}([./-])\d{1,2}\1\d{2,4}|\d{4}-\d{2}-\d{2}""")
    private val SPLIT = Regex("""[^\p{L}\p{N}]+""")

    fun isReceipt(text: String): Boolean {
        val folded = VaultStore.fold(text)
        val words = folded.split(SPLIT).filter { it.isNotEmpty() }.toSet()
        val hasKeyword = words.any { it in KEYWORDS }
        val hasAmount = AMOUNT_AFTER.containsMatchIn(folded) || AMOUNT_BEFORE.containsMatchIn(folded)
        val strong =
            words.any { it in STRONG_KEYWORDS } && DATE.containsMatchIn(folded) && DECIMAL.containsMatchIn(folded)
        return text.length >= MIN_TEXT && hasKeyword && (hasAmount || strong)
    }

    private const val MIN_TEXT = 4
}

/** The on-device index store: load every entry, replace them all, or delete the index outright. */
interface ArchiveFileStore {
    fun load(): List<ArchiveFileEntry>

    fun save(entries: List<ArchiveFileEntry>)

    fun clear()
}

/** The index as one JSON file in app-private storage (ADR-0073): no schema, no migration, deleted whole. */
class JsonArchiveFileStore(private val file: File) : ArchiveFileStore {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }

    override fun load(): List<ArchiveFileEntry> =
        synchronized(lock) {
            if (!file.isFile) {
                emptyList()
            } else {
                runCatching { json.decodeFromString<List<ArchiveFileEntry>>(file.readText()) }.getOrDefault(emptyList())
            }
        }

    override fun save(entries: List<ArchiveFileEntry>) {
        synchronized(lock) {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(entries))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    override fun clear() {
        synchronized(lock) {
            file.delete()
        }
    }
}

/** Background gating (ADR-0073): opt-in on, a source picked, and charging or the phone idle. */
object ArchiveIndexing {
    fun shouldRun(
        enabled: Boolean,
        sourcesSelected: Boolean,
        charging: Boolean,
        interactive: Boolean,
    ): Boolean = enabled && sourcesSelected && (charging || !interactive)
}

/**
 * The incremental index update (ADR-0073), Android-free so the skip/delete logic is unit tested: while
 * the opt-in is off or no source is picked it returns 0 without reading or writing anything; otherwise a
 * candidate whose uri, modified time and size still match its entry is skipped unextracted, a changed or
 * new candidate is extracted (and classified), and entries whose file is gone from the sources are dropped.
 */
class ArchiveIndexUpdater(
    private val store: ArchiveFileStore,
    private val embed: (String) -> List<Double>? = { null },
) {
    fun update(
        enabled: Boolean,
        sourcesSelected: Boolean,
        candidates: List<ArchiveCandidate>,
        extract: (ArchiveCandidate) -> String?,
    ): Int {
        if (!enabled || !sourcesSelected) return 0
        val existing = store.load().associateBy { it.uri }
        val out =
            candidates
                .distinctBy { it.uri }
                .mapNotNull { candidate -> indexedEntry(candidate, existing[candidate.uri], extract) }
        val indexed = out.count { existing[it.uri] != it }
        if (indexed > 0 || out.map { it.uri }.toSet() != existing.keys) {
            store.save(out.sortedByDescending { it.dateMs })
        }
        return indexed
    }

    /** The kept entry for [candidate]: old when the fingerprint matches, else a fresh read, else null. */
    private fun indexedEntry(
        candidate: ArchiveCandidate,
        old: ArchiveFileEntry?,
        extract: (ArchiveCandidate) -> String?,
    ): ArchiveFileEntry? {
        val unchanged = old != null && sameFingerprint(old, candidate)
        val text = if (unchanged) null else runCatching { extract(candidate) }.getOrNull()?.take(ARCHIVE_TEXT_CAP)
        val kind =
            when {
                text != null && ReceiptHeuristic.isReceipt(text) -> ArchiveFileKind.RECEIPT
                candidate.sourceKind == ArchiveSourceKind.PDF -> ArchiveFileKind.PDF
                else -> ArchiveFileKind.PHOTO
            }
        val embedding = text?.let { runCatching { embed(it) }.getOrNull()?.takeIf { v -> v.isNotEmpty() } }
        return if (unchanged) {
            old
        } else {
            text?.let {
                ArchiveFileEntry(
                    candidate.uri,
                    candidate.title,
                    kind,
                    candidate.dateMs,
                    candidate.modifiedMs,
                    candidate.sizeBytes,
                    it,
                    candidate.path,
                    embedding,
                )
            }
        }
    }

    private fun sameFingerprint(
        old: ArchiveFileEntry,
        candidate: ArchiveCandidate,
    ): Boolean = old.modifiedMs == candidate.modifiedMs && old.sizeBytes == candidate.sizeBytes && old.title == candidate.title
}

/**
 * Search over the file index (ADR-0073): the saved search's rule (every query word at the start of a
 * word, Turkish letters folded), title matches worth more than text matches, newest wins a tie. When a
 * query embedding and entry embeddings exist, cosine similarity adds in — a meaning-only match above
 * [MIN_COSINE] joins the results below the keyword hits, never above them.
 */
object ArchiveFileSearch {
    data class Hit(
        val entry: ArchiveFileEntry,
        val score: Double,
    )

    private const val MIN_COSINE = 0.35
    private const val TITLE_WEIGHT = 3.0
    private const val TEXT_WEIGHT = 1.0
    private const val SEMANTIC_ONLY_WEIGHT = 0.5
    private val SPLIT = Regex("""[^\p{L}\p{N}]+""")

    fun search(
        query: String,
        entries: List<ArchiveFileEntry>,
        limit: Int = 20,
        queryEmbedding: List<Double>? = null,
    ): List<Hit> {
        val queryWords = words(query)
        return if (limit <= 0 || queryWords.isEmpty()) {
            emptyList()
        } else {
            entries
                .mapNotNull { entry -> score(entry, queryWords, queryEmbedding)?.let { Hit(entry, it) } }
                .sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.entry.dateMs })
                .take(limit)
        }
    }

    private fun score(
        entry: ArchiveFileEntry,
        queryWords: List<String>,
        queryEmbedding: List<Double>?,
    ): Double? {
        val titleWords = words(entry.title)
        val textWords = words(entry.text)
        var keyword = 0.0
        for (word in queryWords) {
            keyword +=
                when {
                    titleWords.any { it.startsWith(word) } -> TITLE_WEIGHT
                    textWords.any { it.startsWith(word) } -> TEXT_WEIGHT
                    else -> 0.0
                }
        }
        val cosine =
            if (queryEmbedding == null) {
                0.0
            } else {
                EmbeddingRecall.cosine(queryEmbedding, entry.embedding.orEmpty())
            }
        return when {
            keyword > 0 -> keyword + cosine
            cosine >= MIN_COSINE -> cosine * SEMANTIC_ONLY_WEIGHT
            else -> null
        }
    }

    private fun words(text: String): List<String> = VaultStore.fold(text).split(SPLIT).filter { it.isNotEmpty() }
}
