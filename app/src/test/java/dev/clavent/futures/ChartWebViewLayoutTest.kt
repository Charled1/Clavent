package dev.clavent.futures

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A WebView left at AndroidView's default WRAP_CONTENT height sizes its layout viewport from the content, so the
 * chart page's 100%/vh heights compute to 0 and the candles are drawn 2px tall (seen on cp_api34, 2026-11-27).
 */
class ChartWebViewLayoutTest {
    @Test fun `chart webview fills its parent`() {
        val text = File("src/main/java/dev/clavent/ui/futures/ChartTab.kt").readText()
        assertTrue(
            "ChartTab's WebView must use MATCH_PARENT layout params",
            Regex("""layoutParams\s*=\s*ViewGroup\.LayoutParams\(\s*ViewGroup\.LayoutParams\.MATCH_PARENT,\s*ViewGroup\.LayoutParams\.MATCH_PARENT""")
                .containsMatchIn(text),
        )
    }
}
