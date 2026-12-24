package dev.clavent.signal

import dev.clavent.diag.DiagLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

/** The user's word on one suggestion; it stays quiet for [QUIET_DAYS] afterwards. */
@Serializable
data class Answer(
    val id: String,
    val area: Area,
    val used: Boolean,
    @Serializable(with = DateText::class) val day: LocalDate,
) {
    companion object {
        const val QUIET_DAYS = 14L
        private const val COUNTED_DAYS = 90L

        fun feedback(
            all: List<Answer>,
            area: Area,
            today: LocalDate,
        ): Feedback {
            val own = all.filter { it.area == area && it.day >= today.minusDays(COUNTED_DAYS) }
            return Feedback(own.count { it.used }, own.count { !it.used })
        }
    }
}

/** The model's words for a finding; the numbers in them were checked against what it was given. */
@Serializable
data class Wording(
    val id: String,
    val title: String,
    val why: String,
    val request: String,
)

/** One time the model was asked. [manual]: the user pressed "Şimdi bak". */
@Serializable
data class Wake(
    val at: Long,
    val night: Boolean,
    val spoke: Boolean,
    val manual: Boolean = false,
)

@Serializable
data class MindMemory(
    val view: MindView? = null,
    val wording: Wording? = null,
    val answers: List<Answer> = emptyList(),
    val track: List<Prediction> = emptyList(),
    /** Days the phone itself forgets (screen time), kept as one number each. */
    val kept: Map<String, List<DayValue>> = emptyMap(),
    val wakes: List<Wake> = emptyList(),
    /** The last finding the model was asked about, and the last one the user was told about. */
    val askedFor: String? = null,
    val announced: String? = null,
) {
    fun remember(
        key: String,
        values: Map<LocalDate, Double>,
        today: LocalDate,
    ): MindMemory {
        val all = kept[key].orEmpty().associate { it.day to it.value } + values
        val days = all.filterKeys { it >= today.minusDays(KEEP_DAYS) }.toSortedMap().map { DayValue(it.key, it.value) }
        return copy(kept = kept + (key to days))
    }

    companion object {
        private const val KEEP_DAYS = 84L
        const val MAX_WAKES = 60
        const val MAX_ANSWERS = 300
    }
}

/**
 * `<dir>/mind.sealed` in app storage; the screen follows [state]. Health and money numbers are in it, so the app hands in
 * [seal] and [unseal]; without them the text is stored as it is. Nothing is read before [open], which may wait for the
 * key store and so belongs off the main thread.
 */
class MindStore(
    private val dir: File,
    private val seal: (String) -> String = { it },
    private val unseal: (String) -> String = { it },
) {
    private val file = File(dir, "mind.sealed")
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(MindMemory())
    private var opened = false
    val state: StateFlow<MindMemory> = _state

    @Synchronized
    fun open(): MindMemory {
        if (!opened) {
            _state.value = load()
            opened = true
        }
        return _state.value
    }

    @Synchronized
    fun update(change: (MindMemory) -> MindMemory): MindMemory {
        val old = open()
        val next = change(old)
        if (next == old) return next
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(seal(json.encodeToString(MindMemory.serializer(), next)))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        _state.value = next
        return next
    }

    /** The readable copy a backup carries; the backup itself is encrypted with the user's password. */
    fun export(to: File) {
        val memory = open()
        if (memory == MindMemory()) return
        to.parentFile?.mkdirs()
        to.writeText(json.encodeToString(MindMemory.serializer(), memory))
    }

    /** What came in with a backup is sealed with this phone's key and its readable copy removed. */
    private fun restored(): MindMemory? {
        val from = File(dir, EXPORT).takeIf { it.isFile } ?: return null
        val memory = runCatching { json.decodeFromString(MindMemory.serializer(), from.readText()) }.getOrNull()
        memory?.let { file.writeText(seal(json.encodeToString(MindMemory.serializer(), it))) }
        from.delete()
        return memory
    }

    /** Unreadable means the key or the file is gone. The next look works most of it out again; the file is set aside. */
    private fun load(): MindMemory {
        restored()?.let { return it }
        if (!file.isFile) return MindMemory()
        return runCatching { json.decodeFromString(MindMemory.serializer(), unseal(file.readText())) }.getOrElse {
            DiagLog.log("mind", "memory unreadable, starting empty")
            runCatching { file.copyTo(File(dir, "${file.name}.bak"), overwrite = true) }
            MindMemory()
        }
    }

    companion object {
        /** The copy a backup writes and a restore puts back into the same folder. */
        const val EXPORT = "mind.json"
    }
}
