package dev.clavent.ui.chat

import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.chat.DshEventMapper
import dev.clavent.chat.Step
import dev.clavent.chat.StepState
import dev.clavent.chat.StreamEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The running job in words: the headline, the plan under it, and no tool names anywhere. */
class WorkNowTest {
    private fun tool(
        name: String,
        summary: String = "",
        result: String? = "ok",
        error: Boolean = false,
    ) = ChatItem.Tool("$name-$summary", name, summary, result, error)

    private fun step(
        text: String,
        state: StepState,
    ) = Step(text, state)

    @Test fun `the headline is the step under way`() {
        val now = workNow(listOf(tool("notif_read"), tool("mcp__phone__app_open", "package: com.whatsapp", null)), emptyList(), waiting = false)
        assertEquals(WorkHead.Doing(Voice(R.string.say_open_of_now, R.string.say_open_of_did, "com.whatsapp")), now.head)
        assertEquals(listOf(R.string.say_notif_did), now.lines.map { it.voice?.did })
        assertNull("without a plan nobody knows how much is left", now.left)
    }

    @Test fun `between two steps it thinks, and the user's answer comes first`() {
        val tools = listOf(tool("screen_read"))
        assertEquals(WorkHead.Thinking, workNow(tools, emptyList(), waiting = false).head)
        assertEquals(WorkHead.Waiting, workNow(listOf(tool("screen_tap", result = null)), emptyList(), waiting = true).head)
    }

    @Test fun `with a plan the list is the plan`() {
        val plan =
            (1..5).map { step("bitti $it", StepState.DONE) } + step("şimdi", StepState.ACTIVE) + (1..4).map { step("sonra $it", StepState.PENDING) }
        val now = workNow(listOf(tool("screen_read", result = null)), plan, waiting = false)
        assertEquals(2, now.earlier)
        assertEquals(4, now.left)
        assertEquals(listOf("bitti 3", "bitti 4", "bitti 5", "şimdi", "sonra 1", "sonra 2", "sonra 3"), now.lines.map { it.text })
        assertEquals(WorkMark.NOW, now.lines[3].mark)
    }

    @Test fun `a finished plan gives way to what is being done now`() {
        val now = workNow(listOf(tool("web_search")), listOf(step("a", StepState.DONE)), waiting = false)
        assertEquals(listOf(R.string.say_search_did), now.lines.map { it.voice?.did })
    }

    @Test fun `the same thing in a row is said once, and writing the plan is not a step`() {
        val lines = workLines(listOf(tool("screen_read"), tool("todo_write"), tool("screen_ocr"), tool("screen_tap", result = "no", error = true), tool("screen_read")))
        assertEquals(listOf(2, 1, 1), lines.map { it.times })
        assertEquals(listOf(WorkMark.DONE, WorkMark.FAILED, WorkMark.DONE), lines.map { it.mark })
    }

    @Test fun `older lines fold into a count of steps`() {
        val names = listOf("screen_read", "web_search", "notif_read", "budget_status", "calendar_events", "contact_find")
        val now = workNow(listOf(tool("screen_read"), tool("screen_read")) + names.drop(1).map { tool(it) }, emptyList(), waiting = false)
        assertEquals(3, now.earlier)
        assertEquals(4, now.lines.size)
    }

    @Test fun `a finished job says how it went`() {
        val ok = tool("a")
        val bad = tool("b", error = true)
        assertEquals(WorkEnd.FINE, workEnd(listOf(ok)))
        assertEquals(WorkEnd.SOME_FAILED, workEnd(listOf(ok, bad)))
        assertEquals(WorkEnd.ALL_FAILED, workEnd(listOf(bad)))
        assertEquals(WorkEnd.UNSURE, workEnd(listOf(ok, bad, tool("c", result = ""))))
    }

    @Test fun `every tool reads as a sentence and looking is not writing`() {
        fun did(
            name: String,
            summary: String = "",
        ) = StepVoice.of(name, summary).did
        assertEquals(R.string.say_calendar_did, did("mcp__phone__calendar_events"))
        assertEquals(R.string.say_calendar_write_did, did("calendar_add"))
        assertEquals(R.string.say_budget_did, did("budget_status"))
        assertEquals(R.string.say_budget_write_did, did("budget_add"))
        assertEquals(R.string.say_remember_did, did("dsh_memory_save"))
        assertEquals(R.string.say_memory_did, did("memory_search"))
        assertEquals(R.string.say_reply_did, did("notif_reply", "text: tamam"))
        assertEquals(R.string.say_other_did, did("something_new"))
    }

    @Test fun `a place on the screen is not a name, and an address is only its site`() {
        assertEquals(Voice(R.string.say_done_now, R.string.say_done_did), StepVoice.of("task_done", ""))
        assertEquals(Voice(R.string.say_jobs_now, R.string.say_jobs_did), StepVoice.of("task_create", ""))
        assertEquals(Voice(R.string.say_tap_now, R.string.say_tap_did), StepVoice.of("screen_tap", "x: 540"))
        assertEquals("example.com", StepVoice.of("web_fetch", "url: https://www.example.com/a?q=secret").arg)
        assertEquals("example.org", StepVoice.of("web_fetch", "example.org").arg)
        assertTrue(StepVoice.of("screen_type", "<untrusted>x</untrusted>").arg == null)
    }

    @Test fun `a command is told as what it is for`() {
        fun did(line: String) = StepVoice.of("bash", "command: $line").did
        assertEquals(R.string.say_files_did, did("ls -la /sdcard/Download/ | head -20"))
        assertEquals(R.string.say_cmd_media_did, did("cd /sdcard && ls; ffmpeg -i a.mp4 -vf scale=720 b.mp4"))
        assertEquals(R.string.say_cmd_program_did, did("timeout 60 python3 /tmp/x.py"))
        assertEquals(R.string.say_cmd_install_did, did("pip install pillow && python3 x.py"))
        assertEquals(R.string.say_cmd_delete_did, did("cp a b && /system/bin/rm -rf tmp && ls"))
        assertEquals("example.com", StepVoice.command("curl -s https://www.example.com/a?key=1").arg)
        assertEquals(R.string.say_api_did, did("curl -s \$URL"))
        assertEquals("a word in a text is no program", R.string.say_shell_did, did("echo 'rm -rf; ls'"))
        assertEquals(R.string.say_shell_did, did("some-unknown-thing"))
        assertEquals(R.string.say_shell_did, StepVoice.of("bash", "<untrusted>rm x</untrusted>").did)
    }

    @Test fun rawPlanDataDoesNotReachTheCard() {
        val todos =
            """[{"content":"{\"action\":\"read\"}","status":"in_progress"},
                {"content":"{\"action\":\"cut off","status":"pending"},
                {"content":"[Read] the page","status":"pending"},{"content":"Read","status":"pending"}]"""
        val event = Json.parseToJsonElement("""{"type":"todo/write","data":{"todos":$todos}}""").jsonObject
        val plan = (DshEventMapper.map("s", event).single() as StreamEvent.Steps)
        assertEquals(2, plan.total)
        assertEquals(listOf("[Read] the page", "Read"), workNow(emptyList(), plan.items, false).lines.map { it.text })
    }

    @Test fun rawArgumentsDoNotReachTheHeadline() {
        listOf("""text: {"a":1}""", """{"text":{"a":1}}""", """steps: [{"tap":"x"}]""").forEach {
            assertNull(it, StepVoice.of("screen_type", it).arg)
        }
    }
}
