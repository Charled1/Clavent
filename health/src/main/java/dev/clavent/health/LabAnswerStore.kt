package dev.clavent.health

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Which test names the user said are one. A test's name says something about a person, so the file is sealed. */
class LabAnswerStore(
    context: Context,
    private val cipher: FieldCipher,
) {
    private val prefs = context.getSharedPreferences("health_labs", Context.MODE_PRIVATE)
    private val ticks = MutableStateFlow(0)
    val version: StateFlow<Int> = ticks

    /** An unreadable file (the key is gone) only means the questions come again. */
    fun read(): LabAnswers {
        val text = prefs.getString(KEY, null)?.let { runCatching { cipher.decrypt(it) }.getOrNull() } ?: return LabAnswers()
        val rows = text.lines().map { it.split('\t') }.filter { it.size == COLUMNS }
        return LabAnswers(
            same = rows.filter { it[0] == SAME }.associate { it[1] to it[2] },
            apart = rows.filter { it[0] == APART }.map { it[1] to it[2] }.toSet(),
        )
    }

    fun write(answers: LabAnswers) {
        val rows = answers.same.map { (a, b) -> listOf(SAME, a, b) } + answers.apart.map { (a, b) -> listOf(APART, a, b) }
        prefs.edit().putString(KEY, cipher.encrypt(rows.joinToString("\n") { it.joinToString("\t") })).apply()
        ticks.value++
    }

    private companion object {
        const val KEY = "names"
        const val SAME = "="
        const val APART = "!"
        const val COLUMNS = 3
    }
}
