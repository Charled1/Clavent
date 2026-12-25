package dev.clavent.chat

import android.content.Context
import dev.clavent.R
import dev.clavent.sourceText
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.localizedContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

/** User 2026-11-29: Vadeli scan runs piled up in the chat list; runs of one task fold into one drawer row. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class DrawerGroupsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun e(
        id: String,
        title: String,
        task: String? = null,
        pinned: Boolean = false,
    ) = ChatHistory.Entry(id, title, modified = 0, pinned = pinned, task = task)

    @Test
    fun runs_of_one_task_fold_into_a_group_where_the_newest_was() {
        val rows =
            drawerRows(
                listOf(
                    e("a", "Sohbet"),
                    e("r1", "Vadeli tarama", "t1"),
                    e("b", "Başka"),
                    e("r2", "Vadeli tarama", "t1"),
                ),
                emptySet(),
            )
        assertEquals(3, rows.size)
        assertEquals("a", (rows[0] as DrawerRow.Chat).entry.id)
        val g = rows[1] as DrawerRow.Group
        assertEquals("Vadeli tarama", g.title)
        assertEquals(2, g.count)
        assertEquals(false, g.expanded)
        assertEquals("b", (rows[2] as DrawerRow.Chat).entry.id)
    }

    @Test
    fun an_open_group_lists_its_runs_under_the_header() {
        val rows = drawerRows(listOf(e("r1", "Vadeli tarama", "t1"), e("r2", "Vadeli tarama", "t1")), setOf("task:t1"))
        assertEquals(listOf("group", "r1", "r2"), rows.map { if (it is DrawerRow.Chat) it.entry.id else "group" })
        assertEquals(true, (rows[1] as DrawerRow.Chat).inGroup)
    }

    @Test
    fun a_single_run_and_pinned_chats_stay_plain_rows() {
        val rows =
            drawerRows(
                listOf(
                    e("r1", "Bilanço", "t2"),
                    e("p", "Vadeli tarama", "t1", pinned = true),
                    e("r2", "Vadeli tarama", "t1"),
                ),
                emptySet(),
            )
        assertEquals(listOf("r1", "p", "r2"), rows.map { (it as DrawerRow.Chat).entry.id })
    }

    @Test
    fun older_runs_without_a_mark_group_by_the_task_name() {
        val rows =
            drawerRows(
                listOf(
                    e("o1", "Vadeli tarama"),
                    e("o2", "Vadeli tarama"),
                    e("c", "Sohbet"),
                    e("c2", "Sohbet"),
                ),
                emptySet(),
                taskNames = setOf("Vadeli tarama"),
            )
        assertEquals(3, rows.size)
        assertEquals(2, (rows[0] as DrawerRow.Group).count)
    }

    @Test fun history_remembers_which_task_made_a_chat() {
        val dsh = DshHistory(File(tmp.root, "dsh-log"))
        listOf("s1" to "tara", "s2" to "selam").forEachIndexed { i, (id, text) ->
            dsh.append(
                id,
                buildJsonObject {
                    put("type", "user/message")
                    put("seq", (i + 1).toLong())
                    put(
                        "data",
                        buildJsonObject {
                            put("id", "m-$id")
                            putJsonObject("source") { put("kind", "user") }
                            put("content", text)
                        },
                    )
                },
            )
        }
        val h = ChatHistory(File(tmp.root, "meta.properties"), dsh)
        h.markTask("s1", "t1")
        val byId = h.list().associateBy { it.id }
        assertEquals("t1", byId.getValue("s1").task)
        assertNull(byId.getValue("s2").task)
    }

    @Test fun group_toggle_strings_resolve_in_both_languages() {
        val en = localizedContext(Locale.ENGLISH)
        val tr = localizedContext(Locale("tr"))
        val ids =
            listOf(
                R.string.history_group_open,
                R.string.history_group_close,
            )
        ids.forEach { id ->
            val e = en.getString(id)
            val t = tr.getString(id)
            assertTrue("blank en text for $id", e.isNotBlank())
            assertTrue("blank tr text for $id", t.isNotBlank())
            assertNotEquals("tr falls back to en for $id", e, t)
        }
    }

    /**
     * Kept on purpose (source scan): the cross-module wiring that the task runner tags its chats
     * has no cheap behaviour harness (no end-to-end TaskRunner fixture exists); the marking
     * behaviour itself is covered above via ChatHistory.markTask.
     */
    @Test fun the_task_runner_marks_its_chats() {
        val src = sourceText("../automation/src/main/java/dev/clavent/automation/TaskRunner.kt")
        assertEquals(true, src.contains("history.markTask("))
    }

    @Test fun futures_scan_and_learning_chats_fold_by_their_title() {
        // Scan and learning runs carry no task id, so the drawer groups them by the title they are saved under.
        val context: Context = RuntimeEnvironment.getApplication()
        val scanTitle = context.getString(R.string.futures_scan_title)
        val learnTitle = context.getString(R.string.futures_learning_title)
        assertTrue(scanTitle.isNotBlank())
        assertTrue(learnTitle.isNotBlank())
        val entries =
            listOf(
                e("s1", scanTitle),
                e("x", "Sohbet"),
                e("s2", scanTitle),
                e("l1", learnTitle),
                e("l2", learnTitle),
            )
        val rows = drawerRows(entries, emptySet(), taskNames = setOf(scanTitle, learnTitle))
        val groups = rows.filterIsInstance<DrawerRow.Group>().associateBy { it.title }
        assertEquals(2, groups[scanTitle]?.count)
        assertEquals(2, groups[learnTitle]?.count)
        assertEquals(listOf("x"), rows.filterIsInstance<DrawerRow.Chat>().map { it.entry.id })
    }
}
