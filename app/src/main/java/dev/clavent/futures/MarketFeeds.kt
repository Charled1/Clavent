package dev.clavent.futures

import android.content.SharedPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** Public observations only. Keep the first snapshot in each hour, bounded across watchlist changes. */
internal class MarketArchive(private val prefs: SharedPreferences) {
    @Synchronized fun load(
        symbol: String,
        tf: Timeframe,
    ): List<MarketReading> {
        val raw = prefs.getString("$symbol-${tf.name}", null) ?: return emptyList()
        return runCatching { Json.decodeFromString<List<MarketReading>>(raw) }.getOrDefault(emptyList())
    }

    @Synchronized fun record(row: MarketReading) {
        val key = "${row.symbol}-${row.timeframe.name}"
        val old = load(row.symbol, row.timeframe)
        val hour = Timeframe.H1.millis
        if (old.any { it.at / hour == row.at / hour }) return
        val rows = old.filter { row.at - it.at in 1..(500 * hour) }.takeLast(499) + row
        val edit = prefs.edit()
        val keys = prefs.getString("recent", "").orEmpty().split(',').filter { it.isNotEmpty() && it != key } + key
        keys.dropLast(100).forEach { edit.remove(it) }
        edit.putString("recent", keys.takeLast(100).joinToString(","))
        edit.putString(key, Json.encodeToString(rows)).apply()
    }
}

internal object LiquidationFeed {
    private val client by lazy { OkHttpClient.Builder().pingInterval(30, TimeUnit.SECONDS).build() }
    private val request = Request.Builder().url("wss://fstream.binance.com/market/ws/!forceOrder@arr").build()

    suspend fun watch(tape: LiquidationTape) {
        var backoff = 5000L
        while (currentCoroutineContext().isActive) {
            val ended = CompletableDeferred<Unit>()
            val listener =
                object : WebSocketListener() {
                    @Synchronized override fun onOpen(
                        webSocket: WebSocket,
                        response: Response,
                    ) {
                        if (!ended.isCompleted) tape.reset(System.currentTimeMillis())
                    }

                    @Synchronized override fun onMessage(
                        webSocket: WebSocket,
                        text: String,
                    ) {
                        if (!ended.isCompleted) tape.accept(text, System.currentTimeMillis())
                    }

                    @Synchronized fun finish() {
                        if (ended.complete(Unit)) tape.reset(null)
                    }

                    override fun onFailure(
                        webSocket: WebSocket,
                        t: Throwable,
                        response: Response?,
                    ) = finish()

                    override fun onClosing(
                        webSocket: WebSocket,
                        code: Int,
                        reason: String,
                    ) = finish()

                    override fun onClosed(
                        webSocket: WebSocket,
                        code: Int,
                        reason: String,
                    ) = finish()
                }
            val start = System.currentTimeMillis()
            val socket = client.newWebSocket(request, listener)
            try {
                ended.await()
            } finally {
                listener.finish()
                socket.cancel()
            }
            if (System.currentTimeMillis() - start > 60_000L) backoff = 5000L
            delay(backoff)
            backoff = minOf(300_000L, backoff * 2)
        }
    }
}
