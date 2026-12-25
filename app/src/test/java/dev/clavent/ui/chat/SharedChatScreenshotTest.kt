package dev.clavent.ui.chat

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.assistant.AssistContext
import dev.clavent.assistant.ScreenLine
import dev.clavent.assistant.SpokenActs
import dev.clavent.assistant.SpokenChat
import dev.clavent.assistant.SpokenView
import dev.clavent.bubble.BubbleLookStrip
import dev.clavent.chat.ChatItem
import dev.clavent.policy.ApprovalCenter
import dev.clavent.quick.BubbleMood
import dev.clavent.quick.ChatHead
import dev.clavent.quick.QuickActions
import dev.clavent.quick.QuickHead
import dev.clavent.quick.SmallChat
import dev.clavent.quick.SmallTalk
import dev.clavent.quick.SmallWork
import dev.clavent.quick.rememberSmallWork
import dev.clavent.settings.AppSettings.Look
import dev.clavent.ui.ApprovalSheet
import dev.clavent.ui.ChatRow
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.SendSlot
import dev.clavent.ui.settings.LookChoices
import dev.clavent.ui.settings.SettingsShots
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Looks
import dev.clavent.ui.theme.Space
import dev.clavent.voice.VoiceState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** One chat, two sizes (design 15): the field, the spoken state and the small chat over another app. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h844dp-xhdpi")
class SharedChatScreenshotTest {
    private val talk =
        listOf(
            ChatItem.User("u", "Bu kulaklık yarın elime geçer mi?"),
            ChatItem.Assistant("a", "Evet. Satıcı bugün 17.00'ye kadar verilen siparişi yarın teslim ediyor."),
        )

    @Before fun still() {
        ReflectionHelpers.callStaticMethod<Unit>(ValueAnimator::class.java, "setDurationScale", ReflectionHelpers.ClassParameter.from(Float::class.java, 0f))
    }

    @Composable
    private fun Field(
        text: String,
        slot: SendSlot,
        busy: Boolean = false,
        speakToo: Boolean = false,
    ) = ComposerField(text, {}, slot, busy, false, true, FocusRequester(), FieldActions({}, {}, {}, {}), speakToo) {
        CpIconButton(CpIcons.Plus, "Ekle", {})
    }

    @Composable
    private fun Line() =
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ToolLine(CpIcons.Shield, "Tam onay", Cp.colors.labelSecondary) {}
            ToolLine(CpIcons.Sparkles, "deepseek-chat", Cp.colors.labelSecondary) {}
        }

    @Test fun field() =
        SettingsShots.shots("shared-field") {
            Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                Field("", SendSlot.MIC)
                Field("Yarın için hatırlat", SendSlot.SEND)
                Field("", SendSlot.SEND, speakToo = true)
                Field("", SendSlot.MIC, busy = true)
                Field("Bir de fiyatına bak", SendSlot.STEER, busy = true)
                Line()
            }
        }

    @Test fun spoken() =
        SettingsShots.shots("shared-spoken") {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                ThreadVoice(VoiceState.LISTENING, MutableStateFlow(0.6f), "Yarın sabah yedide beni uyandır", {}, {}, false to {})
                ThreadVoice(VoiceState.IDLE, MutableStateFlow(0f), "", {}, {}, true to {})
            }
        }

    @Composable
    private fun Small(
        items: List<ChatItem>,
        busy: Boolean,
        extra: @Composable () -> Unit,
    ) = Box(Modifier.height(720.dp)) {
        SmallChat(false, {}) {
            QuickHead(
                if (busy) BubbleMood.THINKING else BubbleMood.IDLE,
                if (busy) "0:08" else "Chrome üzerinden",
                false,
                QuickActions({}, {}, if (busy) ({}) else null, listOf(R.string.quick_open_app to {})),
            )
            SmallTalk(items, busy, false, rememberSmallWork(items, false))
            extra()
        }
    }

    @Test fun overAnApp() =
        SettingsShots.shots("shared-small-app") {
            Small(talk, false) {
                BubbleLookStrip({}, more = listOf(R.string.card_act_summarize to {}, R.string.card_act_translate to {}))
                Column(Modifier.padding(Space.sm)) {
                    Field("", SendSlot.MIC)
                    Line()
                }
            }
        }

    @Test fun byThePowerButton() =
        SettingsShots.shots("shared-small-power") {
            Small(talk + ChatItem.User("u2", "O zaman sepete ekle"), true) {
                ScreenLine(AssistContext.Ctx("Trendyol", "Kablosuz kulaklık")) {}
                Column(Modifier.padding(Space.sm)) { Field("", SendSlot.MIC, busy = true) }
            }
        }

    private fun view(
        items: List<ChatItem>,
        voice: VoiceState,
        caption: String,
        heard: String = "",
        busy: Boolean = false,
    ) = SpokenView(
        items, busy,
        SmallWork(
            WorkHead.Thinking,
            false,
        ),
        if (voice == VoiceState.LISTENING) BubbleMood.LISTENING else BubbleMood.IDLE, if (busy) "0:08" else null, voice, caption, heard, aloud = true,
    )

    @Composable
    private fun Spoken(
        view: SpokenView,
        approvals: @Composable () -> Unit = {},
    ) = Box(Modifier.height(780.dp)) { SpokenChat(view, MutableStateFlow(0.6f), SpokenActs({}, {}, {}, {}, {}, {}), approvals) }

    @Test fun spokenChat() = SettingsShots.shots("shared-spoken-chat") { Spoken(view(talk, VoiceState.LISTENING, "Dinliyorum…", "O zaman sepete")) }

    @Test fun spokenReady() = SettingsShots.shots("shared-spoken-ready") { Spoken(view(emptyList(), VoiceState.IDLE, "Başlamak için mikrofona dokun")) }

    @Test fun spokenApproval() {
        val approvals = approvals()
        val ask = ApprovalCenter.Pending(7, "screen_tap", "Sepete ekleyeyim mi?", "Kablosuz kulaklık, 2.499 TL", CompletableDeferred())
        SettingsShots.shots("shared-spoken-approval") {
            Spoken(view(talk + ChatItem.User("u2", "O zaman sepete ekle"), VoiceState.IDLE, "Onayını bekliyorum", busy = true)) { ApprovalSheet(ask, approvals) }
        }
    }

    /** The same chat in every look. */
    @Test fun looks() {
        val approvals = approvals()
        val ask = ApprovalCenter.Pending(8, "screen_tap", "Sepete ekleyeyim mi?", "Kablosuz kulaklık, 2.499 TL", CompletableDeferred())
        try {
            Look.entries.forEach { look ->
                Looks.now = look
                SettingsShots.shots("look-${look.name.lowercase()}") {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                        ChatHead(BubbleMood.IDLE, null, QuickActions({}, {}, null, listOf(R.string.quick_open_app to {})))
                        Column(Modifier.padding(horizontal = Space.md)) { talk.forEach { ChatRow(it) } }
                        ApprovalSheet(ask, approvals)
                        Column(Modifier.padding(Space.sm)) {
                            Field("", SendSlot.MIC)
                            Line()
                        }
                    }
                }
            }
        } finally {
            Looks.now = Look.CLAVENT
        }
    }

    @Test fun lookChoices() = SettingsShots.shots("look-choices") { Column(Modifier.padding(Space.page)) { LookChoices(Look.PLAIN, Cp.colors.isDark) {} } }

    private fun approvals() =
        ApprovalCenter(
            RuntimeEnvironment.getApplication(),
            iconRes = android.R.drawable.ic_dialog_info,
            channelNameRes = R.string.app_name,
            allowRes = R.string.approve_allow,
            denyRes = R.string.approve_deny,
        )
}
