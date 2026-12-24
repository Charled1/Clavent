package dev.clavent.decision

import dev.clavent.tools.screen.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Truth tables of spec 2026-11-27-decision-model-design §5.2 (plan Task 3). */
class DecisionRulesTest {
    private fun node(
        text: String? = "x",
        focused: Boolean = false,
        editable: Boolean = false,
        viewId: String? = null,
        className: String = "android.widget.TextView",
    ) = UiNode(className, text, null, viewId = viewId, left = 0, top = 0, right = 10, bottom = 10, focused = focused, editable = editable)

    @Test
    fun `protected nodes are never hidden`() {
        val nodes =
            listOf(
                node(focused = true),
                node(editable = true),
                node(viewId = "android:id/button1"),
                node(),
                node(),
            )
        val hidden = DecisionRules.hidden(nodes, mapOf(0 to 0.0, 1 to 0.0, 2 to 0.0, 3 to 0.2, 4 to 0.5))
        assertEquals(setOf(3), hidden)
    }

    @Test
    fun `flags need 0_7`() {
        val f = DecisionRules.flags(mapOf(DecisionQuestions.LOADING to NoulAnswer(0.69), DecisionQuestions.OVERLAY to NoulAnswer(0.7)))
        assertFalse(f.loading)
        assertTrue(f.overlay)
        assertFalse(f.login)
        assertFalse(f.error)
    }

    @Test
    fun `tap needs both thresholds`() {
        assertEquals("e1", DecisionRules.pickTarget(0.7, mapOf("e1" to 0.6, "e2" to 0.4)))
        assertNull(DecisionRules.pickTarget(0.69, mapOf("e1" to 0.9)))
        assertNull(DecisionRules.pickTarget(0.9, mapOf("e1" to 0.59, "e2" to 0.41)))
        assertNull(DecisionRules.pickTarget(null, mapOf("e1" to 0.9)))
        assertNull(DecisionRules.pickTarget(0.9, null))
    }

    @Test
    fun `the conversation is mid-task when the last turn used a tool`() {
        val tool = dev.clavent.chat.ChatItem.Tool("t", "mcp__phone__screen_read", "read", "ok")
        val user = dev.clavent.chat.ChatItem.User("u", "open settings")
        val reply = dev.clavent.chat.ChatItem.Assistant("a", "done")
        assertTrue(DecisionRules.midTask(listOf(user, tool, reply)))
        assertFalse(DecisionRules.midTask(listOf(user, reply)))
        assertFalse(DecisionRules.midTask(listOf(tool, user, reply)))
        assertFalse(DecisionRules.midTask(emptyList()))
    }

    @Test
    fun `chat only below 0_15`() {
        assertTrue(DecisionRules.chatOnly(0.15))
        assertFalse(DecisionRules.chatOnly(0.16))
        assertFalse(DecisionRules.chatOnly(null))
    }

    @Test
    fun `own data words and a previous question are never chat only`() {
        val jobs =
            listOf(
                "Bütçemde ne kadar kaldı?",
                "Yarın takvimimde ne var?",
                "Dünkü adım sayım kaç?",
                "Bunu hatırla: yarın erken kalkacağım",
                "Her sabah 8'de özet gönder",
                "Şu konuyu webde araştırıp özetle",
                "Bana bir sayaç mini uygulaması yap",
                "Son gelen SMS kimden?",
                "How much budget do I have left?",
                "What's on my calendar tomorrow?",
                "How many steps did I take yesterday?",
                "Remind me to call mum at 8",
                "Send me a summary every morning at 8",
                "Research this on the web and summarize it",
                "Make me a counter mini app",
                "Who sent the last SMS?",
            )
        jobs.forEach { assertFalse(it, DecisionRules.chatOnly(0.05, it, null)) }
        assertFalse(DecisionRules.chatOnly(0.05, "evet", "Böyle yapayım mı?"))
        assertFalse(DecisionRules.chatOnly(0.05, "yes", "Shall I do that? "))
        assertFalse(DecisionRules.chatOnly(0.15, "tamam", "İstiyor musun?"))
    }

    @Test
    fun `true small talk stays chat only`() {
        listOf("teşekkürler", "naber", "haha güzelmiş", "thanks", "how's it going?", "haha nice").forEach {
            assertTrue(it, DecisionRules.chatOnly(0.05, it, null))
        }
        assertTrue(DecisionRules.chatOnly(0.15, "teşekkürler", "Anlaşıldık."))
        assertFalse(DecisionRules.chatOnly(0.16, "teşekkürler", null))
        assertTrue(DecisionRules.chatOnly(0.05, "naber", null))
    }

    @Test
    fun `sensitive apps`() {
        assertTrue(DecisionRules.sensitive("com.ykb.android", "Yapı Kredi Banka"))
        assertTrue(DecisionRules.sensitive("com.x8bit.bitwarden", "Bitwarden"))
        assertTrue(DecisionRules.sensitive("com.agilebits.onepassword", "1Password"))
        assertFalse(DecisionRules.sensitive("com.android.chrome", "Chrome"))
        assertFalse(DecisionRules.sensitive(null, null))
    }

    @Test
    fun `a progress bar means loading`() {
        assertTrue(DecisionRules.codeSaysLoading(listOf(node(className = "android.widget.ProgressBar", text = null))))
        assertFalse(DecisionRules.codeSaysLoading(listOf(node())))
    }
}
