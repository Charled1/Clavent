package dev.clavent.health.ui

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.health.DangerRun
import dev.clavent.health.HealthCard
import dev.clavent.health.HealthMetric
import dev.clavent.health.InMemoryHealthRepo
import dev.clavent.health.MINUTE_MS
import dev.clavent.health.Measurement
import dev.clavent.health.MemoryDangerStore
import dev.clavent.health.Reading
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** ADR-0113 slice 4: the card under a reply is the phone's own, and the home screen part says no number. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w411dp-h900dp-xhdpi")
class HealthChatCardTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val today = LocalDate.of(2026, 12, 23)
    private val now = at(0, 9)
    private val repo = InMemoryHealthRepo()

    private fun at(
        back: Int,
        hour: Int,
    ) = today.minusDays(back.toLong()).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun put(
        metric: HealthMetric,
        back: Int,
        v: Double,
        v2: Double? = null,
        hour: Int = 8,
    ) = runBlocking { repo.upsert(Measurement(metric = metric, takenAt = at(back, hour), reading = Reading(v, v2), source = "manual")) }

    private fun mornings(todayValue: Double? = 131.0) {
        for (d in 1..34) put(HealthMetric.BLOOD_PRESSURE, d, 126.0 + abs(d * 7 % 13 - 6) * (if (d % 2 == 0) 1 else -1), 80.0)
        todayValue?.let { put(HealthMetric.BLOOD_PRESSURE, 0, it, 84.0) }
    }

    private fun card(
        metric: HealthMetric?,
        time: Long = now,
        store: MemoryDangerStore = MemoryDangerStore(),
        tracked: (HealthMetric) -> Boolean = { true },
    ) = runBlocking { readCard(repo, tracked, HealthCard.Ref(metric, time), zone, store, now) }

    private fun step(
        key: String,
        metric: HealthMetric,
        tool: String = "health_query",
    ) = ChatItem.Tool(key, tool, "", HealthCard.answer(HealthCard.Ref(metric, now)))

    @Test fun `the card stands under the reply that ends its turn`() {
        val chat =
            listOf(
                ChatItem.User("u1", "tansiyonum nasıl"),
                ChatItem.Assistant("a0", "bakıyorum", interim = true),
                step("t1", HealthMetric.BLOOD_PRESSURE),
                step("t2", HealthMetric.BLOOD_PRESSURE),
                ChatItem.Assistant("a1", "Cevap kartta."),
                ChatItem.User("u2", "teşekkürler"),
                ChatItem.Assistant("a2", "Rica ederim."),
                ChatItem.User("u3", "nabzım"),
                step("t3", HealthMetric.PULSE, "web_fetch"),
                ChatItem.Assistant("a3", "Bir sayfa."),
            )
        assertEquals(mapOf("a1" to listOf(HealthCard.Ref(HealthMetric.BLOOD_PRESSURE, now))), healthCards(chat))
    }

    @Test fun `an old card keeps the answer of its own day`() {
        mornings()
        put(HealthMetric.BLOOD_PRESSURE, 5, 150.0, 95.0, hour = 7)
        val then = card(HealthMetric.BLOOD_PRESSURE, at(5, 7)).lead!!
        assertEquals(150.0, then.today!!, 0.0)
        assertEquals(29, then.days.size)
        assertEquals(131.0, card(HealthMetric.BLOOD_PRESSURE).lead!!.today!!, 0.0)
    }

    @Test fun `what has no own range is told as its latest record, water as the whole day`() {
        put(HealthMetric.GLUCOSE, 1, 96.0)
        put(HealthMetric.WATER, 0, 250.0, hour = 7)
        put(HealthMetric.WATER, 0, 500.0, hour = 8)
        val all = card(null)
        assertNull(all.lead)
        assertEquals(listOf(96.0, 750.0), all.latest.map { it.reading.v1 })
        assertEquals(listOf(HealthMetric.GLUCOSE), card(null) { it == HealthMetric.GLUCOSE }.latest.map { it.metric })
        assertTrue(card(HealthMetric.PULSE).empty)
    }

    @Test fun `a dangerous reading is said with its fixed sentence, only while it is the latest one`() {
        mornings(todayValue = 186.0)
        val store = MemoryDangerStore()
        store.save(HealthMetric.BLOOD_PRESSURE, DangerRun(1, listOf(at(0, 8))))
        val near = runBlocking { readCard(repo, { true }, HealthCard.Ref(HealthMetric.BLOOD_PRESSURE, at(0, 8)), zone, store, at(0, 8) + 5 * MINUTE_MS) }
        assertEquals(186.0, near.dangers.single().last.reading.v1, 0.0)
        assertTrue(card(HealthMetric.BLOOD_PRESSURE, at(2, 9), store).dangers.isEmpty())
    }

    @Test fun cardInTheChat() {
        mornings()
        val data = card(HealthMetric.BLOOD_PRESSURE)
        for ((name, theme) in listOf("dark" to AppSettings.Theme.DARK, "light" to AppSettings.Theme.LIGHT)) {
            captureRoboImage(File("src/test/screenshots/health-chat-$name.png")) {
                ClaventTheme(theme) {
                    Column(Modifier.width(411.dp).background(Cp.colors.bgBase).padding(Space.page)) { HealthCardView(data, zone) {} }
                }
            }
        }
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun part(tracked: (HealthMetric) -> Boolean = { true }) = runBlocking { NormalWidget.leading(repo, tracked, now, zone) }

    private fun words(v: View): List<String> =
        when (v) {
            is TextView -> if (v.visibility == View.VISIBLE) listOf(v.text.toString()) else emptyList()
            is android.view.ViewGroup -> (0 until v.childCount).flatMap { words(v.getChildAt(it)) }
            else -> emptyList()
        } + listOfNotNull(v.contentDescription?.toString())

    private fun shown(n: Normal?) = words(NormalWidget.views(context, n).apply(context, FrameLayout(context)))

    @Test fun `the home screen part has no digit in it`() {
        assertEquals(listOf("Henüz kayıt yok", "Sağlığım"), shown(part()))
        for (d in 1..4) put(HealthMetric.BLOOD_PRESSURE, d, 128.0, 82.0)
        assertEquals("Bandın için gün birikiyor", shown(part()).first())
        for (v in listOf(null, 90.0, 121.0, 126.0, 131.0, 190.0)) {
            runBlocking { repo.between(HealthMetric.BLOOD_PRESSURE, 0, Long.MAX_VALUE).let { all -> repo.delete(all.map { it.id }) } }
            mornings(v)
            val said = shown(part())
            assertFalse("$said", said.joinToString().any(Char::isDigit))
            assertEquals("Ölçtüm", said.last())
        }
        assertEquals("Bandının dışındasın", shown(part()).first())
        assertEquals("Henüz kayıt yok", shown(part { false }).first())
    }

    @Test fun homeScreenPart() {
        mornings()
        captureRoboImage(File("src/test/screenshots/health-widget.png")) {
            AndroidView({ NormalWidget.views(it, part()).apply(it, FrameLayout(it)) }, Modifier.size(340.dp, 160.dp))
        }
    }
}
