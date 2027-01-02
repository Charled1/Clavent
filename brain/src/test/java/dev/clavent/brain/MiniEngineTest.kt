package dev.clavent.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import kotlin.random.Random

class MiniEngineTest {
    private val now = LocalDateTime.of(2026, 12, 31, 9, 5)

    @Before fun library() = assumeTrue(MiniEngine.available)

    private fun page(
        source: String,
        state: String = "",
        event: MiniEvent = MiniEvent.Open,
    ) = MiniEngine.run(source, state, event, now, 7) as MiniAnswer.Page

    private fun samples() = File("../native/beyin/mini/ornek").listFiles().orEmpty().sorted()

    @Test fun everySampleOpens() {
        assertEquals(7, samples().size)
        for (f in samples()) assertTrue(f.name, page(f.readText()).parts.isNotEmpty())
    }

    @Test fun aTouchChangesThePageAndIsRememberedAfterClosing() {
        val su = File("../native/beyin/mini/ornek/su.mini").readText()
        val first = page(su)
        val at = first.parts.indexOfFirst { it is MiniPart.Button }
        val touched = page(su, first.state, MiniEvent.Touch(at, (first.parts[at] as MiniPart.Button).text))
        assertTrue(MiniPart.Big("1 bardak") in touched.parts)
        assertEquals(touched.parts, page(su, touched.state).parts)
    }

    @Test fun aToolIsOnlyAsked() {
        val source =
            """
            let s = "?"
            function geldi(t) { s = t }
            function sor() { tool("battery_status", { tam: true, n: 2, ad: "ğ" }, geldi) }
            function view() { text(s); button("Sor", sor) }
            """.trimIndent()
        val asked = page(source, event = MiniEvent.Touch(1, "Sor"))
        val want = asked.wants.single()
        assertEquals(mapOf("tam" to true, "n" to 2L, "ad" to "ğ"), want.args)
        assertEquals(MiniPart.Text("%80"), page(source, asked.state, MiniEvent.Answer(want.then, "%80")).parts.first())
    }

    @Test fun aGameSaysSo() = assertTrue(page(File("../native/beyin/mini/ornek/yakala.mini").readText()).game)

    @Test fun nonsenseIsAnsweredNotCrashedOn() {
        val rnd = Random(3)
        val sources = samples().map { it.readText() }
        repeat(1500) { i ->
            val s = StringBuilder(sources[i % sources.size])
            repeat(1 + rnd.nextInt(4)) {
                val at = rnd.nextInt(s.length)
                when (rnd.nextInt(3)) {
                    0 -> s.deleteCharAt(at)
                    1 -> s.insert(at, "{}()[];=+-*/.,\"'`$!<>&|x1 ş"[rnd.nextInt(27)])
                    else -> s.insert(at, sources.random(rnd).let { t -> t.substring(rnd.nextInt(t.length)).take(12) })
                }
            }
            val state = if (i % 3 == 0) "s3 abc" + "nsltfzo"[rnd.nextInt(7)] + rnd.nextInt(99) + " " + "x".repeat(rnd.nextInt(5)) else ""
            MiniEngine.run(s.toString(), state, MiniEvent.Touch(rnd.nextInt(6), "Geri al"), now, 7)
        }
    }

    @Test fun deepCallsStopInTime() {
        val deep = "function f(n) { let a = [n, n]; return f(n + 1) + a[0] }\nfunction view() { text(f(1)) }"
        assertEquals("iç içe çağrı çok derin", (MiniEngine.run(deep, "", MiniEvent.Open, now, 7) as MiniAnswer.Broken).why)
        val nested = "function view() { text(" + "(".repeat(3000) + "1" + ")".repeat(3000) + ") }"
        assertTrue((MiniEngine.run(nested, "", MiniEvent.Open, now, 7) as MiniAnswer.Broken).why.contains("iç içe"))
    }
}
