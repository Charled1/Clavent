package dev.clavent.country

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/** What is known of the user's country: what the phone said, what the user chose, and what the agent read, each with its source. */
@Serializable
data class CountryDoc(
    /** The user's own choice; empty while the phone's country stands. */
    val region: String = "",
    /** The user said "that's right". Until then nothing below is used in a sum. */
    val confirmed: Boolean = false,
    /** Where Vadeli's day begins, fixed the first time (see TradingDay). */
    val tradingZone: String = "",
    val inflation: List<Reading> = emptyList(),
    val tax: List<Reading> = emptyList(),
    /** ISO days; [holidaysFrom] is where they were read, empty while nobody knows them. */
    val holidays: List<String> = emptyList(),
    val holidaysFrom: String = "",
    val asked: String = "",
) {
    fun inflation(today: LocalDate): Known = settle(inflation, today, INFLATION_DAYS, INFLATION)

    fun tax(today: LocalDate): Known = settle(tax, today, TAX_DAYS, PERCENT)

    /** Another country knows nothing of the first one's numbers. */
    fun movedTo(code: String): CountryDoc = CountryDoc(region = code, tradingZone = tradingZone)

    companion object {
        private const val INFLATION_DAYS = 100L
        private const val TAX_DAYS = 400L
        private val INFLATION = BigDecimal(-20)..BigDecimal(1000)
        private val PERCENT = BigDecimal.ZERO..BigDecimal(100)
    }
}

class CountryStore(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(read())
    val state: StateFlow<CountryDoc> = _state

    @Synchronized
    fun update(change: (CountryDoc) -> CountryDoc): CountryDoc {
        val next = change(_state.value)
        if (next == _state.value) return next
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(CountryDoc.serializer(), next))
        // renameTo does not replace an existing file on Windows, where the tests also run.
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        _state.value = next
        return next
    }

    private fun read(): CountryDoc = runCatching { json.decodeFromString(CountryDoc.serializer(), file.readText()) }.getOrDefault(CountryDoc())
}
