package dev.clavent.goals

import dev.clavent.chat.ChatItem
import dev.clavent.signal.Area
import dev.clavent.signal.Share
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoalTalkTest {
    private val talk =
        listOf(
            ChatItem.User("1", "Haziranda tatile çıkmak için\n 60.000 lira   biriktirmek istiyorum"),
            ChatItem.Assistant("2", "Her ay 500 lira yatırmak istiyorum"),
        )

    @Test
    fun `only the user's own message counts as said`() {
        assertTrue(GoalTalk.said(talk, "tatile çıkmak için 60.000 lira biriktirmek istiyorum"))
        assertFalse("the agent's words", GoalTalk.said(talk, "Her ay 500 lira yatırmak istiyorum"))
        assertFalse(GoalTalk.said(talk, "Kitap okumak istiyorum"))
        assertFalse(GoalTalk.said(talk, "  "))
    }

    @Test
    fun `health numbers follow their own switch, the rest follows what Proaktif may show the model`() {
        assertFalse(GoalTalk.tells(MeterKind.DAYS_PER_WEEK, { Share.MODEL }, false))
        assertTrue(GoalTalk.tells(MeterKind.DAYS_PER_WEEK, { Share.PHONE }, true))
        assertFalse("health is off altogether", GoalTalk.tells(MeterKind.DAYS_PER_WEEK, { Share.OFF }, true))
        for (s in Share.entries) assertEquals(s == Share.MODEL, GoalTalk.tells(MeterKind.SAVING, { a -> if (a == Area.BUDGET) s else Share.MODEL }, true))
        assertTrue(GoalTalk.tells(MeterKind.STEPS_DONE, { Share.OFF }, false))
    }
}
