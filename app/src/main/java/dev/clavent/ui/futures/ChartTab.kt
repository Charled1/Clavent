package dev.clavent.ui.futures

import android.graphics.Bitmap
import android.graphics.Color
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.clavent.R
import dev.clavent.futures.BinanceFutures
import dev.clavent.futures.Candle
import dev.clavent.futures.ChartPayload
import dev.clavent.futures.ChartRenderGate
import dev.clavent.futures.Drawing
import dev.clavent.futures.PaperEngine
import dev.clavent.futures.Position
import dev.clavent.futures.RegimeReplay
import dev.clavent.futures.Side
import dev.clavent.futures.Timeframe
import dev.clavent.futures.Trend
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpFilterChip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.text.DateFormat
import java.util.Date

@Composable
fun ChartTab(
    client: BinanceFutures,
    feeRoundTrip: Double,
    symbol: String?,
    drawings: List<Drawing>,
    positions: List<Position>,
    timeframe: Timeframe,
    onTimeframe: (Timeframe) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var details by remember(symbol, timeframe) { mutableStateOf(false) }
    var retry by remember(symbol, timeframe) { mutableIntStateOf(0) }
    var loading by remember(symbol, timeframe) { mutableStateOf(true) }
    var candles by remember(symbol, timeframe) { mutableStateOf<List<Candle>>(emptyList()) }
    val gate = remember(context, symbol, timeframe) { ChartRenderGate() }
    val webView =
        remember(context, symbol, timeframe) {
            WebView(context).apply {
                // AndroidView defaults to WRAP_CONTENT; a wrap-content WebView sizes its viewport from the content,
                // so the page's 100%/vh heights become 0 and the chart collapses.
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.domStorageEnabled = true
                settings.setSupportZoom(false)
                overScrollMode = WebView.OVER_SCROLL_NEVER
                setBackgroundColor(Color.rgb(21, 21, 23))
                webViewClient =
                    object : WebViewClient() {
                        override fun onPageStarted(
                            view: WebView?,
                            url: String?,
                            favicon: Bitmap?,
                        ) {
                            gate.pageLoading()
                        }

                        override fun onPageFinished(
                            view: WebView?,
                            url: String?,
                        ) {
                            gate.pageReady()?.let { view?.evaluateJavascript(it, null) }
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean = true

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): WebResourceResponse? {
                            val url = request?.url?.toString().orEmpty()
                            return if (url.startsWith("file:///android_asset/chart/")) {
                                null
                            } else {
                                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                            }
                        }
                    }
                loadUrl("file:///android_asset/chart/index.html")
            }
        }
    // G1/D7: release the WebView with the tab — remembered per context, it otherwise
    // leaks its renderer (and the activity it holds) on every visit.
    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            webView.destroy()
        }
    }
    WhileStartedEffect(symbol, timeframe, retry) {
        loading = true
        if (symbol != null) {
            candles =
                withContext(Dispatchers.IO) {
                    runCatching { client.klines(symbol, timeframe, 300) }
                        .onFailure { if (it is CancellationException) throw it }
                        .getOrDefault(emptyList())
                }
        }
        loading = false
    }
    val market = stringResource(if (client.isTestnet) R.string.field_demo else R.string.field_market)
    val caption = stringResource(R.string.field_caption, market, candles.size)
    LaunchedEffect(candles, drawings, positions, caption) {
        if (candles.isNotEmpty()) {
            val payload = ChartPayload.build(candles, drawings, positions, caption)
            gate.submit(payload.toString())?.let { webView.evaluateJavascript(it, null) }
        }
    }

    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Timeframe.entries.forEach { tf ->
                CpFilterChip(
                    selected = timeframe == tf,
                    onClick = { onTimeframe(tf) },
                    label = tf.binance,
                )
            }
        }
        if (loading || candles.isEmpty()) {
            Text(
                stringResource(if (loading) R.string.field_loading else R.string.field_missing),
                Modifier.padding(horizontal = 16.dp),
                color = Cp.colors.labelSecondary,
            )
            if (!loading) {
                CpButton(
                    stringResource(R.string.field_retry),
                    { retry++ },
                    Modifier.padding(horizontal = 16.dp),
                )
            }
        } else {
            val study = remember(candles, timeframe, retry) { RegimeReplay.study(candles, timeframe, System.currentTimeMillis()) }
            if (study != null) {
                val regime =
                    when (study.trend) {
                        Trend.UP -> R.string.field_up
                        Trend.DOWN -> R.string.field_down
                        Trend.FLAT -> R.string.field_flat
                    }
                Text(
                    stringResource(R.string.field_regime, stringResource(regime), study.bars),
                    Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.titleSmall,
                    color = Cp.colors.labelPrimary,
                )
                if (details) {
                    AlertDialog(
                        onDismissRequest = { details = false },
                        title = { Text(stringResource(R.string.field_method_title)) },
                        text = {
                            Column(
                                Modifier.verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ReplayScenarios(study, feeRoundTrip)
                                Text(
                                    stringResource(
                                        R.string.field_method,
                                        "$market · ${symbol.orEmpty()}",
                                        timeframe.binance,
                                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                            .format(Date(candles[study.bars - 1].openTime + timeframe.millis)),
                                    ),
                                )
                            }
                        },
                        confirmButton = { CpButton(stringResource(android.R.string.ok), { details = false }) },
                    )
                }
                Text(
                    if (study.returns.size < RegimeReplay.MIN_WINDOWS) {
                        stringResource(R.string.field_few)
                    } else {
                        stringResource(R.string.field_replay, study.returns.size, study.positive, study.returns.average())
                    },
                    Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelSecondary,
                )
            }
            if (study != null) CpChip(stringResource(R.string.field_how), { details = true }, Modifier.padding(horizontal = 12.dp))
        }
        key(webView) {
            AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize().alpha(if (loading || candles.isEmpty()) 0f else 1f))
        }
    }
}

@Composable
private fun ReplayScenarios(
    study: RegimeReplay,
    feeRoundTrip: Double,
) {
    val long = study.scenario(Side.LONG, feeRoundTrip) ?: return
    val short = study.scenario(Side.SHORT, feeRoundTrip) ?: return
    Text(stringResource(R.string.replay_windows, study.returns.size), style = MaterialTheme.typography.titleSmall)
    for ((label, sample) in listOf(R.string.futures_long to long, R.string.futures_short to short)) {
        Column {
            Text(
                stringResource(R.string.replay_side, stringResource(label), sample.average),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.replay_delay, sample.delayedAverage, sample.positive, sample.erased),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    Text(
        stringResource(R.string.replay_costs, feeRoundTrip * 100, PaperEngine.SLIPPAGE * 100),
        style = MaterialTheme.typography.bodySmall,
    )
}
