package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.chat.JobInfo
import dev.clavent.chat.Step
import dev.clavent.chat.StepState
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import dev.clavent.policy.TaskCalls
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ApprovalSheet
import dev.clavent.ui.ChatRow
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import kotlinx.coroutines.CompletableDeferred
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The job under way and the approval, as they look in the chat (docs/design/leap/maketler-8-kalan.html). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h844dp-xhdpi")
class WorkShotsTest {
    private val approvals =
        ApprovalCenter(
            RuntimeEnvironment.getApplication(),
            iconRes = android.R.drawable.ic_dialog_info,
            channelNameRes = R.string.app_name,
            allowRes = R.string.approve_allow,
            denyRes = R.string.approve_deny,
        )

    private val plan =
        listOf(
            Step("Bildirimlerde faturaları bul", StepState.DONE),
            Step("E-postadaki doğalgaz faturasını oku", StepState.DONE),
            Step("Turkcell'de son faturayı aç", StepState.ACTIVE),
            Step("Hepsini bütçedeki ödemelerle karşılaştır", StepState.PENDING),
        )

    private val tools =
        listOf(
            ChatItem.Tool("1", "notif_search", "query: fatura", "2 bildirim"),
            ChatItem.Tool("2", "app_open", "name: Turkcell", "ok"),
            ChatItem.Tool("3", "screen_read", "", "ok"),
            ChatItem.Tool("4", "screen_read", "", "ok"),
            ChatItem.Tool("5", "screen_tap", "text: Kapat", "yok", isError = true),
            ChatItem.Tool("6", "screen_tap", "text: Faturalarım"),
        )

    private fun shot(
        name: String,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Box(Modifier.width(390.dp).page().padding(Space.page)) { Column { content() } }
        }
    }

    @Composable
    private fun Job(
        steps: List<Step>,
        running: Boolean = true,
        screen: Boolean = true,
    ) {
        ChatRow(ChatItem.User("u", "Bu ayın faturalarını bul, ödenmeyenleri söyle"))
        JobStepsCard(
            tools = if (running) tools else tools.dropLast(1),
            running = running,
            approvals = approvals,
            showApproval = false,
            plan = steps,
            since = System.currentTimeMillis() - 34_500L,
            screen = if (screen) ({ MiniScreen("Ekran", {}) { Box(Modifier.fillMaxSize().background(Cp.colors.bgLayer2)) } }) else null,
        )
    }

    @Composable
    private fun Message() {
        ApprovalSheet(
            ApprovalCenter.Pending(
                id = 22,
                tool = "notif_reply",
                title = "Orion: notif_reply",
                detail = "Bu ay 2 ödenmemiş fatura var: Turkcell 349 ₺ ve doğalgaz 612 ₺. İkisinin de son günü 28 Aralık.",
                answer = CompletableDeferred(),
                scope =
                    TaskCalls.ApprovalScope(
                        "notif_reply",
                        "com.whatsapp",
                        "WhatsApp",
                        TaskCalls.ApprovalScope.Kind.MESSAGE,
                        "SEND",
                        TaskCalls.ApprovalScope.Target("f", "0532 ••• 41 07", "Annem"),
                    ),
                options = GrantSpan.entries,
                startedAt = System.currentTimeMillis() - 17_500L,
            ),
            approvals,
        )
    }

    @Test fun workWithPlanDark() = shot("work-plan-dark") { Job(plan) }

    @Test fun workWithPlanLight() = shot("work-plan-light", AppSettings.Theme.LIGHT) { Job(plan) }

    @Test fun workWithoutPlan() = shot("work-plain-dark") { Job(emptyList(), screen = false) }

    private val command = JobInfo("j", "bash", "ls -la /sdcard/Download/; command -v ffprobe ffmpeg python3", 0, "completed", 2_000, "exit code: 0")

    /** Commands of a finished job are told inside it; one that still runs is a line with its own stop. */
    @Composable
    private fun Commands() {
        val done = tools.dropLast(1).flatMapIndexed { i, t -> listOf(t, ChatItem.Job("j$i", command.copy(id = "j$i"))) }
        JobStepsCard(tools.dropLast(1), running = false, approvals, showApproval = false, transcript = done)
        JobLine(command.copy(id = "r", status = JobInfo.RUNNING, finishedAt = null), now = 14_000, stop = {}, output = {})
        JobLine(command.copy(id = "f", status = "failed", detail = "exit code: 1"), now = 14_000, output = {})
        JobLine(command, now = 14_000, output = {})
    }

    @Test fun commandsDark() = shot("work-commands-dark") { Commands() }

    @Test fun commandsLight() = shot("work-commands-light", AppSettings.Theme.LIGHT) { Commands() }

    @Test
    @Config(fontScale = 1.5f)
    fun commandsLargeText() = shot("work-commands-large") { Commands() }

    @Test fun workDone() = shot("work-done-dark") { Job(emptyList(), running = false) }

    @Test
    @Config(fontScale = 1.5f)
    fun workLargeText() = shot("work-plan-large") { Job(plan) }

    @Test fun approvalMessageDark() = shot("approval-message-dark") { Message() }

    @Test fun approvalMessageLight() = shot("approval-message-light", AppSettings.Theme.LIGHT) { Message() }

    @Test
    @Config(fontScale = 1.5f)
    fun approvalLargeText() = shot("approval-message-large") { Message() }

    @Test fun approvalMoney() =
        shot("approval-money-dark") {
            ApprovalSheet(
                ApprovalCenter.Pending(
                    id = 23,
                    tool = "money_transfer",
                    title = "Orion: money_transfer",
                    detail = """money_transfer {"name":"Örnek Market","amount":"250 TL"}""",
                    answer = CompletableDeferred(),
                    startedAt = System.currentTimeMillis() - 17_500L,
                ),
                approvals,
            )
        }
}
