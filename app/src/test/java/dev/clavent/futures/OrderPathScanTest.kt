package dev.clavent.futures

import dev.clavent.sourceText
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OrderPathScanTest {
    private fun sources(): List<File> =
        File("..").listFiles().orEmpty().map { File(it, "src/main/java") }.filter { it.isDirectory }
            .flatMap { it.walkTopDown().toList() }
            .filter { it.isFile && it.extension == "kt" }

    @Test fun `exchange order calls exist only in the executor and its position steps`() {
        val calls = listOf(".limitOrder(", ".stopMarketClose(", ".takeProfitClose(", ".closeMarket(")
        val violations =
            sources().flatMap { file ->
                calls.filter { file.readText().contains(it) }.map { "${file.name}:$it" }
            }.filterNot { it.startsWith("OrderExecutor.kt:") || it.startsWith("PositionSteps.kt:") }
        assertTrue("the scan sees the futures module", sources().any { it.name == "OrderExecutor.kt" })
        assertTrue(violations.toString(), violations.isEmpty())
    }

    @Test fun `ui has no manual watchlist entry`() {
        val banned = listOf("setWatchlist(", "watchlistDraft", "futures_watchlist_hint")
        val violations =
            File("src/main/java/dev/clavent/ui/futures").walkTopDown().filter { it.isFile && it.extension == "kt" }
                .flatMap { file -> banned.filter { file.readText().contains(it) }.map { "${file.name}:$it" } }
                .toList()
        assertTrue(violations.toString(), violations.isEmpty())
    }

    @Test fun `futures settings section has no nested vertical scroll`() {
        val text = sourceText("src/main/java/dev/clavent/ui/futures/FuturesSettingsSection.kt")
        assertTrue("verticalScroll would crash inside the Settings scroll", !text.contains("verticalScroll("))
    }

    @Test fun `biometric tap creation exists only in ConfirmGate`() {
        val violations =
            sources()
                .filter { it.readText().contains("ConfirmedTap.fromBiometric(") }
                .filterNot { it.path.replace('\\', '/').endsWith("ui/futures/ConfirmGate.kt") }
                .map { it.path }
        assertTrue(violations.toString(), violations.isEmpty())
    }
}
