package dev.clavent.tools.notify

import dev.clavent.mcp.ToolContext
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSearchTest {
    private fun store() =
        NotificationStore().apply {
            add(NotificationEntry("k1", "com.whatsapp", "Ayşe", "Akşam yemeğe geliyor musun?", postTime = 1_000))
            add(NotificationEntry("k2", "com.getir", "Getir", "Siparişin yolda", postTime = 2_000))
            add(NotificationEntry("k3", "com.whatsapp", "Mehmet", "Yarın toplantı İPTAL", postTime = 3_000))
        }

    @Test fun matchesTitleOrTextIgnoringCaseAndTurkishLetters() {
        assertEquals(listOf("k3"), store().search("iptal", null, 0, 10).map { it.key })
        assertEquals(listOf("k1"), store().search("ayse", null, 0, 10).map { it.key })
    }

    @Test fun filtersByPackageAndTimeNewestFirst() {
        val s = store()
        assertEquals(listOf("k3", "k1"), s.search("", "com.whatsapp", 0, 10).map { it.key })
        assertEquals(listOf("k3", "k2"), s.search("", null, 2_000, 10).map { it.key })
        assertEquals(1, s.search("", null, 0, 1).size)
    }

    @Test fun removedNotificationsAreStillFoundButNotPosted() {
        val s = store()
        s.markRemoved("k2")
        assertTrue(s.search("getir", null, 0, 10).single().let { !s.isPosted(it.key) })
    }
}

class NotifDismissToolTest {
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = true
        }

    @Test fun dismissByPackageClearsOnlyPostedOnesAndReportsOngoing() =
        kotlinx.coroutines.runBlocking {
            val s =
                NotificationStore().apply {
                    add(NotificationEntry("a", "com.whatsapp", "A", "x", 1))
                    add(NotificationEntry("b", "com.whatsapp", "B", "y", 2))
                    add(NotificationEntry("c", "com.getir", "C", "z", 3))
                }
            val asked = mutableListOf<String>()
            val tool =
                notifSearchTools(s, cancel = { keys ->
                    asked += keys
                    keys.filter { it != "b" }.forEach(s::markRemoved)
                    true
                }).single { it.name == "notif_dismiss" }
            val r = tool.execute(kotlinx.serialization.json.buildJsonObject { put("package", JsonPrimitive("com.whatsapp")) }, ctx)
            assertEquals(setOf("a", "b"), asked.toSet())
            assertTrue(r.text, r.text.contains("Cleared 1 of 2") && r.text.contains("ongoing"))
            assertTrue(s.isPosted("c"))
        }
}
