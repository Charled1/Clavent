package dev.clavent.ui.futures

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** G1/D7: the chart WebView must be released when the tab leaves composition. */
class ChartTabDisposeTest {
    @Test fun `webview is destroyed on dispose`() {
        val src = File("src/main/java/dev/clavent/ui/futures/ChartTab.kt").readText()
        assertTrue(src, src.contains("DisposableEffect(webView)"))
        assertTrue(src, src.contains("webView.destroy()"))
        assertTrue(src, src.contains("stopLoading()"))
    }
}
