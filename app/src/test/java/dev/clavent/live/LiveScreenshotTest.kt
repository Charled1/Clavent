package dev.clavent.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.mcp.Effect
import dev.clavent.policy.ApprovalCenter
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.settings.SettingsShots
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The strip, its faces, and the summary of a talk (maketler-6-canli). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h2000dp-xhdpi")
class LiveScreenshotTest {
    private val tape =
        listOf(
            LiveSpan(LiveLane.YOU, 1_000, 3_600),
            LiveSpan(LiveLane.CLAVENT, 4_200, 6_400),
            LiveSpan(LiveLane.HANDS, 4_600, 6_600, "Menüyü okuyor"),
            LiveSpan(LiveLane.HANDS, 7_200, 9_400, "Lahmacun ekliyor"),
            LiveSpan(LiveLane.YOU, 11_000, 12_800),
            LiveSpan(LiveLane.CLAVENT, 13_400, null),
            LiveSpan(LiveLane.HANDS, 14_000, null, "Ayran ekliyor"),
        )
    private val live = LiveView(LivePhase.LIVE, tape = tape, at = 16_000)
    private val working =
        live.copy(
            voice = LiveVoice.SPEAKING,
            hands = LiveHandsState.WORKING,
            said = "Tamam, o da giriyor.",
            job = LiveJob("clavent", "Ayran ekliyor", 14_000),
        )
    private val pay = card(1, "money_transfer", "Siparişi vereyim mi?", "2 lahmacun, 1 ayran\nToplam 255 ₺, kapıda kart")

    private fun card(
        id: Int,
        tool: String,
        title: String,
        detail: String,
        must: Boolean = false,
    ) = ApprovalCenter.Pending(id, tool, title, detail, CompletableDeferred(), mustAsk = must)

    @Composable
    private fun All(content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(20.dp)) { content() }

    @Composable
    private fun Dock(
        view: LiveView,
        card: ApprovalCenter.Pending? = null,
        wide: Boolean = false,
    ) = LiveDockUi(view, card, wide, LiveDockActs())

    @Test fun strip() =
        SettingsShots.shots("live-strip") {
            All {
                Dock(live.copy(voice = LiveVoice.LISTENING, heard = "Bir de ayran ekler misin"))
                Dock(working)
                Dock(working.copy(muted = true))
                Dock(live.copy(hands = LiveHandsState.USER_HAS_IT))
            }
        }

    @Test fun background() =
        SettingsShots.shots("live-background") {
            Column(horizontalAlignment = Alignment.End) {
                LivePip(null, null, wide = false) {}
                Dock(working)
            }
        }

    @Test fun between() =
        SettingsShots.shots("live-between") {
            All {
                Dock(working, pay)
                Dock(working, card(3, "screen_tap", "Bu 3 fotoğrafı sileyim mi?", "Galeri, Silinenler'e gider", must = true))
                Dock(working, card(2, "sms_send", "Elif'e bu mesajı göndereyim mi?", "Yemek yolda, 20 dakikaya sofrada."))
                Dock(live.copy(phase = LivePhase.PAUSED, paused = LivePause.CALL))
                Dock(live.copy(phase = LivePhase.ENDED, summary = LiveSummary(LiveEnd.TIME, 600_000, null, emptyList())))
            }
        }

    @Test fun summary() =
        SettingsShots.shots("live-summary") {
            LiveSummaryView(
                LiveSummary(
                    LiveEnd.USER,
                    252_000,
                    null,
                    listOf(
                        LiveDone("clavent", "İki lahmacun ekle, adres ev olsun", Effect.CHANGED),
                        LiveDone("clavent", "Bir de ayran", Effect.CHANGED),
                        LiveDone("clavent", "Kuponu kullan", Effect.FAILED),
                    ),
                    tape.map { it.copy(to = it.to ?: 16_000) },
                ),
            ) {}
        }

    @Test fun `the card's buttons and the strip's buttons do what they say`() {
        val harness = ComposeRenderHarness()
        try {
            val seen = mutableListOf<Any>()
            val acts = LiveDockActs(seen::add, { seen += "mute" }, { seen += "allow" }, { seen += "deny" })
            val a = harness.render { LiveDockUi(working, pay, false, acts) }
            harness.click(a, a.getString(R.string.approval_fingerprint))
            harness.click(a, a.getString(R.string.ask_give_up))
            val b = harness.render { LiveDockUi(working, null, false, acts) }
            harness.click(b, b.getString(R.string.live_stop))
            assertEquals(listOf("allow", "deny", LiveAct.STOP_WORK), seen)
        } finally {
            harness.dispose()
        }
    }
}
