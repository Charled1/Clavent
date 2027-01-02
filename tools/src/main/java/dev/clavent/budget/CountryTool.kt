package dev.clavent.budget

import dev.clavent.country.CountryStore
import dev.clavent.country.Known
import dev.clavent.country.Reading
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate

/**
 * The agent writes down what it read about the user's country, one source at a time. Whether a number is good enough is not
 * its decision: the code settles that, and the user says yes before a sum uses it.
 */
class CountryTool(
    private val store: CountryStore,
    private val today: () -> LocalDate = LocalDate::now,
) : PhoneTool {
    override val name = "country_note"
    override val description =
        """
        Writes down one value you read on one page about the user's country. what: inflation (last published yearly consumer
        price inflation, percent), fund_tax (withholding on a private investor's fund gains, percent) or holidays (bank
        holidays of the next 12 months, dates like 2027-03-09, comma separated). value: a plain number with a dot, or the
        dates. site: the page's domain. official: true only for the country's own statistics office, central bank, tax office
        or government. period: the day the value is for (YYYY-MM-DD; for a month its last day). One call for each source; the
        app compares them. Never write a value you did not read on that page. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val needsUnlock = false
    override val group = "budget"
    override val inputSchema =
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("what") {
                    put("type", "string")
                    putJsonArray("enum") { KINDS.forEach { add(JsonPrimitive(it)) } }
                }
                listOf("value", "site", "period").forEach { putJsonObject(it) { put("type", "string") } }
                putJsonObject("official") { put("type", "boolean") }
            }
            putJsonArray("required") { listOf("what", "value", "site").forEach { add(JsonPrimitive(it)) } }
        }

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        fun text(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val site = text("site").removePrefix("https://").removePrefix("http://").substringBefore('/').take(SITE).ifEmpty { throw ToolArgumentException("site is required") }
        val value = text("value")
        return when (val what = text("what")) {
            "holidays" -> holidays(value, site)
            "inflation", "fund_tax" -> number(what, value, site, text("period"), (args["official"] as? JsonPrimitive)?.booleanOrNull == true)
            else -> throw ToolArgumentException("what is one of ${KINDS.joinToString()}")
        }
    }

    private fun number(
        what: String,
        value: String,
        site: String,
        period: String,
        official: Boolean,
    ): ToolResult {
        value.toBigDecimalOrNull() ?: throw ToolArgumentException("value is a plain number like 2.6")
        val day = runCatching { LocalDate.parse(period) }.getOrNull() ?: throw ToolArgumentException("period is a date like 2026-11-30")
        if (day > today()) throw ToolArgumentException("period lies in the future")
        val reading = Reading(value, site, official, day.toString())

        // A site's newer word replaces its older one.
        fun List<Reading>.with(r: Reading) = (filter { it.site != r.site } + r).takeLast(MOST)
        val doc = store.update { if (what == "inflation") it.copy(inflation = it.inflation.with(reading)) else it.copy(tax = it.tax.with(reading)) }
        val known = if (what == "inflation") doc.inflation(today()) else doc.tax(today())
        val state =
            when (known) {
                is Known.Yes -> "Settled: ${known.value.toPlainString()} (${known.sites.joinToString()}). The user confirms it on their country page."
                is Known.No ->
                    when (known.why) {
                        Known.Why.NO_SOURCE -> "Not settled: the value is too old or out of range."
                        Known.Why.DISAGREE -> "Not settled: the sources disagree. Look for an official one."
                        Known.Why.ONE_UNOFFICIAL -> "Not settled: one unofficial source is not enough. Find a second or an official one."
                    }
            }
        return ToolResult("Written down. $state", Effect.CHANGED)
    }

    private fun holidays(
        value: String,
        site: String,
    ): ToolResult {
        val days =
            value.split(',', ' ', '\n').filter { it.isNotBlank() }.map { d ->
                runCatching { LocalDate.parse(d.trim()) }.getOrNull() ?: throw ToolArgumentException("$d is not a date like 2027-03-09")
            }.filter { it >= today() }.distinct().sorted()
        if (days.isEmpty()) throw ToolArgumentException("no day ahead was given")
        store.update { it.copy(holidays = days.map(LocalDate::toString), holidaysFrom = site) }
        return ToolResult("Written down: ${days.size} days from $site. The user confirms them on their country page.", Effect.CHANGED)
    }

    private companion object {
        val KINDS = listOf("inflation", "fund_tax", "holidays")
        const val MOST = 6
        const val SITE = 80
    }
}
