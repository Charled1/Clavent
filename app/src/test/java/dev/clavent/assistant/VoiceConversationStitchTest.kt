package dev.clavent.assistant

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ApplicationProvider
import dev.clavent.R
import dev.clavent.policy.GrantSpan
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Stitch 26 structure checks under Robolectric: the real stateless screen is composed in an
 * activity and its buttons are tapped through the semantics tree, so Onayla / Reddet / hang up
 * (and the quiet row, mic, keyboard and speaker) must reach their callbacks.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class VoiceConversationStitchTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var approved = false
    private var rejected = false
    private var hungUp = false
    private var micToggled = false
    private var keyboardOpened = false
    private var speakerToggled = false
    private var quietValue: Boolean? = null

    private fun sampleState() =
        VoiceConversationUiState(
            sttLabel = "Türkçe · Yerel STT",
            elapsedLabel = "02:16",
            liveTranscript = "Alarm kur",
            spokenText = null,
            isListening = true,
            stateCaption = "Dinliyorum…",
            statusLines = listOf(VoiceStatusUi(text = "Alarm kuruldu", isResult = true)),
            orbLevel = ORB_LEVEL,
            orbState = VoiceOrbState.LISTENING,
            room = 0f,
            liveFrame = null,
            lastReply = "Alarm 08:00'e kuruldu.",
            approval =
                VoiceApprovalUi(
                    title = "Mesaj gönder: Ayşe",
                    detail = "Merhaba",
                    effectText = null,
                    scopeLine = null,
                    options = listOf(GrantSpan.ONCE, GrantSpan.TASK),
                    selectedSpan = GrantSpan.ONCE,
                    needsBiometric = false,
                    quietable = true,
                    quietAfter = false,
                    timeLeftLabel = null,
                    timeLeftFraction = null,
                    rejectLabel = REJECT_LABEL,
                ),
            notice = null,
            grantChip = null,
            micActive = true,
            spokenRepliesOn = true,
        )

    private fun sampleActions() =
        VoiceConversationActions(
            onMicToggle = { micToggled = true },
            onHangUp = { hungUp = true },
            onKeyboard = { keyboardOpened = true },
            onSpeakerToggle = { speakerToggled = true },
            onApprovalSpanChange = {},
            onQuietChange = { quietValue = it },
            onApprove = { approved = true },
            onReject = { rejected = true },
        )

    private fun compose(state: VoiceConversationUiState = sampleState()): SemanticsOwner {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java)
        val activity = controller.create().start().resume().visible().get()
        val composeView = ComposeView(activity)
        activity.setContentView(composeView)
        composeView.setContent {
            ClaventTheme(AppSettings.Theme.DARK) {
                VoiceConversationStitch(state = state, actions = sampleActions())
            }
        }
        // No looper idle here: the orb's infinite pulse keeps the choreographer posting frames
        // forever, and any idle that advances the clock never drains. The visible activity has
        // already composed and laid out synchronously by the time we get here.
        return composeView.owner()
    }

    // ComposeView hides its AndroidComposeView; the owner getter is library-restricted,
    // so the test reaches it through the child view (or delegated field) it already owns.
    private fun ComposeView.owner(): SemanticsOwner {
        fun findInChildren(root: View): View? {
            val stack = ArrayDeque<View>().apply { add(root) }
            while (stack.isNotEmpty()) {
                val view = stack.removeFirst()
                if (view.javaClass.name == ANDROID_COMPOSE_VIEW_CLASS) return view
                if (view is ViewGroup) {
                    for (i in 0 until view.childCount) stack.add(view.getChildAt(i))
                }
            }
            return null
        }

        fun findInFields(): View? {
            var cls: Class<*>? = javaClass
            while (cls != null) {
                val field = cls.declaredFields.firstOrNull { it.type.name == ANDROID_COMPOSE_VIEW_CLASS }
                if (field != null) {
                    field.isAccessible = true
                    return field.get(this) as? View
                }
                cls = cls.superclass
            }
            return null
        }
        val androidComposeView = findInChildren(this) ?: findInFields()
        val target = checkNotNull(androidComposeView) { "no AndroidComposeView inside ComposeView" }
        return target.javaClass.getMethod("getSemanticsOwner").invoke(target) as SemanticsOwner
    }

    private fun SemanticsNode.collectAll(out: MutableList<SemanticsNode>) {
        out += this
        children.forEach { it.collectAll(out) }
    }

    private fun SemanticsOwner.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        rootSemanticsNode.collectAll(out)
        return out
    }

    private fun SemanticsNode.subtree(): List<SemanticsNode> = mutableListOf<SemanticsNode>().also { collectAll(it) }

    private fun SemanticsNode.clickable(): Boolean {
        return config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
    }

    private fun SemanticsOwner.clickByText(text: String): Boolean =
        nodes().firstOrNull { node ->
            node.config.getOrNull(SemanticsActions.OnClick) != null &&
                node.subtree().any {
                    it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == text } == true
                }
        }?.clickable() == true

    private fun SemanticsOwner.clickByContentDescription(label: String): Boolean =
        nodes().firstOrNull { node ->
            node.config.getOrNull(SemanticsActions.OnClick) != null &&
                node.subtree().any {
                    it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                }
        }?.clickable() == true

    private fun SemanticsOwner.hasText(text: String): Boolean =
        nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }

    @Test
    fun onaylaReachesTheApprovalCallback() {
        val owner = compose()
        assertTrue(owner.hasText(context.getString(R.string.voice_approval_waiting)))
        assertTrue("approve tap missed", owner.clickByText(context.getString(R.string.approve_allow)))
        assertTrue(approved)
    }

    @Test
    fun reddetReachesTheRejectCallback() {
        val owner = compose()
        assertTrue("reject tap missed", owner.clickByText(REJECT_LABEL))
        assertTrue(rejected)
    }

    @Test
    fun hangUpReachesTheEndCallback() {
        val owner = compose()
        assertTrue("hang up tap missed", owner.clickByContentDescription(context.getString(R.string.voice_close)))
        assertTrue(hungUp)
    }

    @Test
    fun quietRowReachesTheQuietCallback() {
        val owner = compose()
        assertTrue("quiet tap missed", owner.clickByText(context.getString(R.string.approval_quiet)))
        assertTrue("quiet row passed $quietValue", quietValue == true)
    }

    @Test
    fun readyMicStartsOnlyOnTap() {
        val owner = compose(sampleState().copy(micActive = false, isListening = false, approval = null, orbState = VoiceOrbState.IDLE))
        assertTrue(!micToggled)
        assertTrue(owner.clickByContentDescription(context.getString(R.string.voice_mic)))
        assertTrue(micToggled)
    }

    @Test
    fun micKeyboardAndSpeakerReachTheirCallbacks() {
        val owner = compose()
        assertTrue("finish tap missed", owner.clickByContentDescription(context.getString(R.string.cl_finish)))
        assertTrue("keyboard tap missed", owner.clickByContentDescription(context.getString(R.string.voice_type)))
        assertTrue(
            "speaker tap missed",
            owner.clickByContentDescription(context.getString(R.string.voice_mute_replies)),
        )
        assertTrue(micToggled && keyboardOpened && speakerToggled)
    }

    private companion object {
        const val ORB_LEVEL = 0.6f
        const val REJECT_LABEL = "Reddet"
        const val ANDROID_COMPOSE_VIEW_CLASS = "androidx.compose.ui.platform.AndroidComposeView"
    }
}
