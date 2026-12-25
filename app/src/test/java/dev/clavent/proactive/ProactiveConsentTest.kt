package dev.clavent.proactive

import dev.clavent.decision.Answer
import dev.clavent.decision.NoulAnswer
import dev.clavent.decision.Question
import dev.clavent.tools.notify.NotificationEntry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** E6: proactive consent, chosen apps and the daily request cap (spec 2026-11-28-proactive-consent-design). */
class ProactiveConsentTest {
    private val day = 24 * 3600_000L
    private val now = 100 * day

    private fun n(
        pkg: String,
        title: String = "Ali",
        text: String = "selam",
        ago: Long = 3600_000L,
    ) = NotificationEntry("k$pkg$title$ago", pkg, title, text, now - ago)

    @Test
    fun `messaging, dialer and bill or campaign senders are pre-ticked and others listed unticked`() {
        val entries =
            listOf(
                n("com.whatsapp"),
                n("com.miui.voip", title = "Cevapsız arama"),
                n("com.turkcell.app", title = "Faturanız hazır", text = "Son ödeme tarihi 05.12, tutar 250 TL"),
                n("com.trendyol", title = "Büyük indirim", text = "Tüm ürünlerde %50 indirim kampanyası"),
                n("com.weather", title = "Hava", text = "Yarın yağmurlu"),
                n("com.old", ago = 8 * day),
                n("dev.clavent"),
            )
        val list = ProactiveApps.suggest(entries, since = now - 7 * day, own = "dev.clavent") { it.substringAfterLast('.') }
        val ticked = list.filter { it.suggested }.map { it.pkg }.toSet()
        assertEquals(setOf("com.whatsapp", "com.miui.voip", "com.turkcell.app", "com.trendyol"), ticked)
        assertEquals(listOf("com.weather"), list.filterNot { it.suggested }.map { it.pkg })
        assertTrue(list.take(4).all { it.suggested })
    }

    @Test
    fun `only chosen apps pass and an unknown choice passes nothing`() {
        assertTrue(ProactiveApps.allowed("com.whatsapp", setOf("com.whatsapp")))
        assertFalse(ProactiveApps.allowed("com.trendyol", setOf("com.whatsapp")))
        assertFalse(ProactiveApps.allowed(null, setOf("com.whatsapp")))
        assertFalse(ProactiveApps.allowed("com.whatsapp", emptySet()))
    }

    @Test
    fun `the cap allows up to the limit, then nothing, and resets the next day`() {
        val d1 = LocalDate.of(2026, 11, 28)
        var u = RequestDay(null, 0)
        repeat(3) { u = ProactiveBudget.take(u, d1, 3)!! }
        assertNull(ProactiveBudget.take(u, d1, 3))
        assertEquals(3, ProactiveBudget.used(u, d1))
        assertEquals(0, ProactiveBudget.used(u, d1.plusDays(1)))
        assertEquals(RequestDay("2026-11-29", 1), ProactiveBudget.take(u, d1.plusDays(1), 3))
    }

    @Test
    fun `over the cap the model is not asked`() =
        runBlocking {
            var calls = 0
            var left = 1
            val ask: suspend (String?, JsonObject, List<Question>) -> Map<String, Answer>? = { _, _, _ ->
                calls++
                mapOf("urgent" to NoulAnswer(0.9))
            }
            val guarded = ProactiveBudget.guard({ left-- > 0 }, ask)
            assertTrue(guarded("p", buildJsonObject {}, emptyList()) != null)
            assertNull(guarded("p", buildJsonObject {}, emptyList()))
            assertEquals(1, calls)
        }

    @Test
    fun `defaults are off, 100 a day, 25 to 500`() {
        assertEquals(100, ProactiveBudget.DEFAULT_DAILY)
        assertEquals(25..500, ProactiveBudget.RANGE)
        val src = File("../settings/src/main/java/dev/clavent/settings/AppSettings.kt").readText()
        assertTrue(src.contains("prefs.getBoolean(\"proactiveEnabled\", false)"))
    }
}
