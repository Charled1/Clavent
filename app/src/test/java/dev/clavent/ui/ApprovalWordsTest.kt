package dev.clavent.ui

import androidx.compose.ui.graphics.Color
import dev.clavent.R
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import dev.clavent.policy.TaskCalls
import dev.clavent.sourceText
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.sentence
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The approval as one question: what goes out is shown exactly, and no tool name or data reaches the headline. */
class ApprovalWordsTest {
    private fun ask(
        tool: String,
        title: String,
        detail: String,
        action: String? = null,
        app: String? = null,
        options: List<GrantSpan> = listOf(GrantSpan.ONCE),
    ) = ApprovalCenter.Pending(
        1,
        tool,
        title,
        detail,
        CompletableDeferred(),
        scope = if (action == null && app == null) null else TaskCalls.ApprovalScope(tool, "pkg", app, TaskCalls.ApprovalScope.Kind.MESSAGE, action, null),
        options = options,
    )

    @Test fun `a reply shows the exact text and asks to send it`() {
        val w = approvalWords(ask("notif_reply", "Orion: notif_reply", "Akşam eve\nerken geleceğim.", "SEND", "WhatsApp"))
        assertNull(w.title)
        assertEquals(R.string.ask_send_on to "WhatsApp", w.ask to w.arg)
        assertEquals("line breaks stay as they go out", "Akşam eve\nerken geleceğim.", w.outgoing)
        assertNull(w.about)
        assertNull(w.raw)
    }

    @Test fun `typing into a chat that sends is a message too`() {
        val w = approvalWords(ask("screen_type", "Orion: screen_type · WhatsApp", """screen_type {"text":"Olur, 10'da ararım.","submit":true}""", "SEND", "WhatsApp"))
        assertEquals("Olur, 10'da ararım.", w.outgoing)
        assertTrue("the request itself stays readable", w.raw!!.contains("submit"))
    }

    @Test fun `a tap asks about the word it taps`() {
        val w = approvalWords(ask("screen_tap", "Orion: screen_tap", """screen_tap {"text":"Faturalarım"}"""))
        assertEquals(R.string.ask_tap_of to "Faturalarım", w.ask to w.arg)
        assertNull(w.outgoing)
        assertNull("nothing left to add", w.about)
    }

    @Test fun `the id of a place on the screen is not a word`() {
        val w = approvalWords(ask("screen_tap", "Clavent: screen_tap", """screen_tap {"node":"w12_n4"}"""))
        assertEquals(R.string.ask_tap to null, w.ask to w.arg)
        assertEquals("the sheet of the app hides nothing", listOf("node" to "w12_n4"), w.given)
        val named = approvalWords(ask("screen_tap", "Clavent: screen_tap", """screen_tap {"node":"w12_n4","text":"Faturalarım"}"""))
        assertEquals("Faturalarım", named.arg)
    }

    @Test fun `other data reads as lines, not as json`() {
        val w = approvalWords(ask("calendar_add", "Orion: calendar_add", """calendar_add {"title":"Dişçi","at_time":"16:30","tags":[1]}"""))
        assertEquals(R.string.ask_calendar, w.ask)
        assertEquals(listOf("title" to "Dişçi", "at_time" to "16:30"), w.given)
        assertNull("fields are not told twice", w.about)
        assertEquals(R.string.ask_key_title, givenLabel("title"))
        assertNull("a field without a word keeps its own name", givenLabel("reduce_only"))
    }

    @Test fun `a question the asker wrote stays as it is`() {
        val w = approvalWords(ask("dsh_bash", "Komut çalıştırılsın mı?", "ls /sdcard"))
        assertEquals("Komut çalıştırılsın mı?", w.title)
        assertEquals("ls /sdcard", w.about)
    }

    @Test fun `reading messages is not sending`() {
        assertFalse(approvalSends("sms_read", null))
        assertFalse(approvalSends("call_log_read", "READ"))
        assertFalse(approvalSends("screen_type", "TAP"))
        assertTrue(approvalSends("mcp__phone__notif_reply", null))
    }

    @Test fun `the next time offers only what the card may offer`() {
        val spans = listOf(GrantSpan.ONCE, GrantSpan.HOUR)
        val message = nextTimes(approvalPresentation(ask("notif_reply", "t", "d", options = spans)))
        assertEquals(listOf(NextTime(), NextTime(GrantSpan.HOUR), NextTime(quiet = true)), message)
        assertEquals("one way is not a choice", emptyList<NextTime>(), nextTimes(approvalPresentation(ask("calendar_add", "t", "d"))))
        assertEquals("money is asked every time", emptyList<NextTime>(), nextTimes(approvalPresentation(ask("money_transfer", "t", "d", options = spans))))
    }

    @Test fun `words of a sentence know where they stand`() {
        val (text, ranges) = sentence("Bundan sonra %1\$s, sonra %2\$s.", listOf(SentenceWord("yine sor") {}, SentenceWord("dur") {}), Color.Red)
        assertEquals("Bundan sonra yine sor, sonra dur.", text.text)
        assertEquals(listOf("yine sor", "dur"), ranges.map { text.text.substring(it.first, it.last + 1) })
    }

    @Test fun `recipient text joins the label and the masked number`() {
        assertEquals("Ayşe (+90 5** *** 42)", approvalRecipientText("Ayşe", "+90 5** *** 42"))
        assertEquals("(+90 5** *** 42)", approvalRecipientText(null, "+90 5** *** 42"))
        assertNull(approvalRecipientText(" ", ""))
    }

    @Test fun `facts appear only for real values`() {
        assertEquals(
            listOf(R.string.approval_field_app, R.string.approval_field_recipient, R.string.approval_field_effect),
            approvalFields("WhatsApp", "Ayşe", "geri alamam").map { it.label },
        )
        assertEquals(emptyList<ApprovalField>(), approvalFields(" ", null, null))
    }

    private fun src(path: String) = File("src/main/java/dev/clavent/$path").readText()

    @Test fun `the reasons fold behind their link and the bar carries the mode`() {
        val why = src("ui/ApprovalWhy.kt")
        assertTrue("ApprovalWhyLink {" in why)
        assertTrue("ApprovalWhySection(" in why)
        assertTrue("ChatModePill(app)" in sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt"))
    }
}
