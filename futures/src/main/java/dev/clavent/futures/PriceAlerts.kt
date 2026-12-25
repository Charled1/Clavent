package dev.clavent.futures

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.sports.Kv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.util.UUID

/**
 * A one-shot price alert on a Binance USDⓈ-M symbol (gap list 2026-12-05 item 3, P2). Model-free: the keep-alive loop
 * reads the public mark price once a minute, posts a notification when the level is reached and drops the alert.
 * [above] is decided at creation from the price then: the alert fires when the price reaches [level] from that side.
 */
@Serializable
data class PriceAlert(
    val id: String,
    val symbol: String,
    val above: Boolean,
    val level: Double,
    val note: String?,
    val createdAt: Long,
)

object PriceAlerts {
    /** The alerts whose level the price reached; a symbol without a price this round never fires. */
    fun fired(
        alerts: List<PriceAlert>,
        prices: Map<String, Double>,
    ): List<PriceAlert> =
        alerts.filter { a ->
            val p = prices[a.symbol] ?: return@filter false
            if (a.above) p >= a.level else p <= a.level
        }
}

/** Kept in one preferences value as JSON: a small list that never needs a query (no Room table, no migration). */
class PriceAlertStore(private val kv: Kv) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(PriceAlert.serializer())

    @Synchronized
    fun all(): List<PriceAlert> = kv.get(KEY)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    @Synchronized
    fun add(alert: PriceAlert): Boolean {
        val now = all()
        if (now.size >= MAX) return false
        save(now + alert)
        return true
    }

    @Synchronized
    fun remove(ids: Set<String>): Int {
        val now = all()
        val kept = now.filter { it.id !in ids }
        if (kept.size != now.size) save(kept)
        return now.size - kept.size
    }

    private fun save(list: List<PriceAlert>) = kv.put(KEY, if (list.isEmpty()) null else json.encodeToString(serializer, list))

    companion object {
        const val KEY = "price_alerts"
        const val MAX = 20
    }
}

/** One check: reads each alerted symbol once, posts what fired and removes it. A failed read keeps that alert. */
class PriceAlertWatcher(
    private val store: PriceAlertStore,
    private val price: suspend (String) -> Double,
    private val post: (PriceAlert, Double) -> Unit,
) {
    suspend fun tick() {
        val alerts = store.all()
        if (alerts.isEmpty()) return
        val prices =
            alerts.map { it.symbol }.distinct().mapNotNull { s ->
                runCatching { s to price(s) }.getOrNull()
            }.toMap()
        val fired = PriceAlerts.fired(alerts, prices)
        if (fired.isEmpty()) return
        store.remove(fired.map { it.id }.toSet())
        fired.forEach { post(it, prices.getValue(it.symbol)) }
    }
}

private val SYMBOL = Regex("^[A-Z0-9]{2,20}$")

private fun fmt(v: Double) = BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()

fun priceAlertTools(
    store: PriceAlertStore,
    price: suspend (String) -> Double,
    clock: () -> Long = System::currentTimeMillis,
): List<PhoneTool> =
    listOf(
        object : SimpleTool(
            "price_alert_create",
            "futures",
            Risk.WRITE,
            "Notify the user once when a Binance USDⓈ-M futures symbol (e.g. BTCUSDT) reaches a price. Up or down is " +
                "taken from the current mark price; the alert is removed after it fires. Works without an API key and " +
                "without the model (checked once a minute). At most ${PriceAlertStore.MAX} alerts.\nPolicy: runs directly.",
            {
                string("symbol", "USDⓈ-M symbol, e.g. BTCUSDT", required = true)
                string("price", "The level as a decimal number, e.g. 65000 or 0.4521", required = true)
                string("note", "Optional short note shown in the notification")
            },
        ) {
            override suspend fun run(
                args: Args,
                ctx: ToolContext,
            ): ToolResult {
                val symbol = args.reqStr("symbol").trim().uppercase()
                if (!SYMBOL.matches(symbol)) return ToolResult("Invalid symbol '$symbol'.", Effect.FAILED)
                val level =
                    args.reqStr("price").trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
                        ?: return ToolResult("price must be a positive decimal number, e.g. 65000.", Effect.FAILED)
                if (store.all().size >= PriceAlertStore.MAX) {
                    return ToolResult("There are already ${PriceAlertStore.MAX} price alerts; delete one first.", Effect.FAILED)
                }
                val now =
                    try {
                        withContext(Dispatchers.IO) { price(symbol) }
                    } catch (e: BinanceError) {
                        return ToolResult(untrusted("binance", "Could not read $symbol: ${e.message}"), Effect.FAILED)
                    }
                if (now == level) return ToolResult("$symbol is at ${fmt(now)} already; pick a level above or below it.", Effect.FAILED)
                val alert =
                    PriceAlert(
                        "pa-" + UUID.randomUUID().toString().take(8),
                        symbol,
                        above = level > now,
                        level = level,
                        note = args.str("note")?.trim()?.take(NOTE_MAX)?.ifEmpty { null },
                        createdAt = clock(),
                    )
                if (!store.add(alert)) return ToolResult("There are already ${PriceAlertStore.MAX} price alerts; delete one first.", Effect.FAILED)
                val way = if (alert.above) "rises to" else "falls to"
                return ToolResult("Alert ${alert.id}: notify when $symbol $way ${fmt(level)} (now ${fmt(now)}).", Effect.CHANGED)
            }
        },
        object : SimpleTool(
            "price_alert_list",
            "futures",
            Risk.READ,
            "List the waiting price alerts.\nPolicy: read runs directly.",
        ) {
            override suspend fun run(
                args: Args,
                ctx: ToolContext,
            ): ToolResult {
                val all = store.all()
                if (all.isEmpty()) return ToolResult("No price alerts.", Effect.NO_CHANGE)
                val lines =
                    all.joinToString("\n") { a ->
                        "- ${a.id}: ${a.symbol} ${if (a.above) "≥" else "≤"} ${fmt(a.level)}" + (a.note?.let { " ($it)" } ?: "")
                    }
                return ToolResult(untrusted("price_alerts", lines), Effect.NO_CHANGE)
            }
        },
        object : SimpleTool(
            "price_alert_delete",
            "futures",
            Risk.WRITE,
            "Delete a waiting price alert by id (from price_alert_list).\nPolicy: runs directly.",
            { string("id", "Alert id, e.g. pa-1a2b3c4d", required = true) },
        ) {
            override suspend fun run(
                args: Args,
                ctx: ToolContext,
            ): ToolResult {
                val id = args.reqStr("id")
                return if (store.remove(setOf(id)) == 1) {
                    ToolResult("Deleted $id.", Effect.CHANGED)
                } else {
                    ToolResult("No price alert $id.", Effect.FAILED)
                }
            }
        },
    )

private const val NOTE_MAX = 120
