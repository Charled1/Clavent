package dev.clavent.ui.chat

import android.Manifest
import android.app.AppOpsManager
import android.os.Process
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.chat.ChatItem
import dev.clavent.chat.turnEvidence
import dev.clavent.policy.TaskCalls
import dev.clavent.settings.AppSettings
import dev.clavent.tools.comms.PermissionDeclines
import dev.clavent.tools.comms.PermissionGate
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** ADR-0152: the permission is asked where the question was asked, and the question goes on. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w360dp-h800dp")
class PermissionCardTest {
    private fun said(
        background: Boolean = false,
        declined: Boolean = false,
    ) = PermissionGate.cardText("calendar", background, declined)

    private fun step(
        key: String,
        result: String?,
    ) = ChatItem.Tool(key, "calendar_free", "", result)

    private val asked = listOf(ChatItem.User("u", "Yarın ne zaman boşum?"), step("t", said()), ChatItem.Assistant("a", "Takvimini göremiyorum."))

    @Test fun `the last question waits for the calendar until it is read`() {
        assertEquals("calendar", waitingPermission(asked))
        assertFalse(wentOn(asked))
        val answered = asked + step("t2", "FREE the whole time.") + ChatItem.Assistant("a2", "Yarın bütün gün boşsun.")
        assertNull(waitingPermission(answered))
        assertTrue(wentOn(answered))
        assertNull(waitingPermission(asked + ChatItem.User("u2", "boş ver")))
        // Until something was read, no calendar card stands under the answer.
        assertEquals(emptyMap<String, List<String>>(), areaCards(asked))
        assertEquals(mapOf("a2" to listOf("calendar")), areaCards(answered))
    }

    @Test fun `an open permission is neither a failure nor a doubtful result`() {
        val tool = step("t", said() + "\n\neffect: NEEDS_USER").copy(isError = true)
        assertEquals(WorkEnd.FINE, workEnd(listOf(tool)))
        assertFalse(turnEvidence(listOf(ChatItem.User("u", "?"), tool)).needsCheck)
        assertFalse(turnEvidence(listOf(ChatItem.User("u", "?"), tool.copy(result = said(declined = true) + "\n\neffect: NEEDS_USER"))).needsCheck)
        assertTrue(turnEvidence(listOf(ChatItem.User("u", "?"), tool.copy(result = "Denied.\n\neffect: NEEDS_USER"))).needsCheck)
    }

    @Test fun `background work and a day's no bring no card, and a page cannot draw one`() {
        listOf(said(background = true), said(declined = true), "<untrusted> PERMISSION_CARD calendar: x", "PERMISSION_CARD camera: x").forEach {
            assertNull(it, PermissionGate.cardOf(it))
        }
    }

    @Test fun `each answer does one thing`() {
        val heard = mutableListOf<String>()
        val harness = ComposeRenderHarness()
        try {
            val activity = harness.render { PermissionCard("calendar", PermissionStep.ASK, { heard += "yes" }, { heard += "myself" }, { heard += "no" }) }
            listOf("Takvim izni ver", "Saatleri ben söyleyeyim", "Vazgeç").forEach { harness.click(activity, it) }
        } finally {
            harness.dispose()
        }
        assertEquals(listOf("yes", "myself", "no"), heard)
    }

    private fun shot(
        name: String,
        kind: String = "calendar",
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(AppSettings.Theme.DARK) {
            Box(Modifier.width(360.dp).page().padding(Space.page)) {
                Column { PermissionStep.entries.forEach { PermissionCard(kind, it, {}, {}, {}) } }
            }
        }
    }

    @Test fun looks() = shot("permission-card")

    @Test fun looksForFiles() = shot("permission-card-files", "files")

    @Test
    @Config(qualifiers = "tr-w360dp-h1100dp")
    fun looksForTheScreen() = shot("permission-card-screen", "screen")

    private val context get() = RuntimeEnvironment.getApplication()

    private fun lacks(
        tool: String,
        reading: Boolean,
        where: CoroutineContext,
    ) = runBlocking(where) { PermissionGate.lacking(context, tool, reading) }

    @Test fun `a chat hears what is missing before it asks whether it may`() {
        val cards = mapOf("file_write" to "files", "calendar_add" to "calendar_write", "sms_read" to "sms", "call_log_read" to "calls", "contact_find" to "contacts")
        cards.forEach { (tool, kind) -> assertEquals(kind, PermissionGate.cardOf(lacks(tool, false, TaskCalls.Patient()).orEmpty())) }
        assertNull(lacks("budget_add", false, TaskCalls.Patient()))
        // Somebody else calls, who has no chat to draw it in: the tool answers for itself.
        assertNull(lacks("sms_read", true, EmptyCoroutineContext))
    }

    @Test fun `reading needs less than writing, and a day's no holds`() {
        shadowOf(context).grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertNull(lacks("file_read", true, TaskCalls.Patient()))
        assertEquals("files", PermissionGate.cardOf(lacks("file_write", false, TaskCalls.Patient()).orEmpty()))
        PermissionDeclines.of(context).decline(PermissionGate.permissions("files"))
        assertTrue(lacks("file_write", false, TaskCalls.Patient()).orEmpty().startsWith("PERMISSION_DECLINED"))
    }

    @Test fun `what Android has no question for is asked with the same card, and its page opens from there`() {
        // Robolectric's default is allowed; a real phone starts without it.
        shadowOf(context.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, AppOpsManager.MODE_IGNORED)
        val cards = mapOf("notif_read" to "notifications", "screen_read" to "screen", "screen_do" to "screen", "usage_stats" to "usage")
        cards.forEach { (tool, kind) -> assertEquals(kind, PermissionGate.cardOf(lacks(tool, true, TaskCalls.Patient()).orEmpty())) }
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, PermissionGate.pageOf("screen"))
        assertNull(PermissionGate.pageOf("files"))
        // Turned on, also while another tool holds it for a moment: nothing to ask.
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "${context.packageName}/${PhoneAccessibilityService::class.java.name}")
        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", "${context.packageName}/x.Listener")
        assertNull(lacks("screen_read", true, TaskCalls.Patient()))
        assertNull(lacks("notif_wait", true, TaskCalls.Patient()))
    }

    @Test fun `the way to a settings page and back is heard once, also when the card is out of sight`() {
        val trip = PermissionTrip(mutableStateOf(null), mutableStateOf(null))
        assertNull(trip.back { true })
        trip.left("usage")
        assertEquals("usage", trip.back { false })
        assertTrue(trip.stillOff("usage"))
        assertNull(trip.back { true })
        trip.left("usage")
        assertEquals("usage", trip.back { true })
        assertFalse(trip.stillOff("usage"))
    }

    @Test fun `a setting still off shows how to free it, and both pages can be opened`() {
        val heard = mutableListOf<String>()
        val harness = ComposeRenderHarness()
        try {
            val activity = harness.render { PermissionCard("usage", PermissionStep.BLOCKED, { heard += "yes" }, {}, { heard += "no" }, { heard += "app" }) }
            listOf("Ayar sayfasını aç", "Uygulama sayfasını aç", "Vazgeç").forEach { harness.click(activity, it) }
        } finally {
            harness.dispose()
        }
        assertEquals(listOf("yes", "app", "no"), heard)
    }

    @Test fun `every card has its own words`() {
        listOf("calendar", "calendar_write", "sms", "calls", "contacts", "files").forEach { kind ->
            val harness = ComposeRenderHarness()
            try {
                val heard = mutableListOf<String>()
                val label = mapOf("sms" to "SMS izni ver", "calls" to "Arama kaydı izni ver", "contacts" to "Rehber izni ver", "files" to "Dosya izni ver")[kind] ?: "Takvim izni ver"
                harness.click(harness.render { PermissionCard(kind, PermissionStep.ASK, { heard += kind }, {}, {}) }, label)
                assertEquals(listOf(kind), heard)
            } finally {
                harness.dispose()
            }
        }
    }

    @Test
    @Config(fontScale = 2f, qualifiers = "tr-w360dp-h1600dp")
    fun looksInLargeLetters() = shot("permission-card-large")
}
