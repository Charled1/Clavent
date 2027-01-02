package dev.clavent.acceptance

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.chat.ChatHistory
import dev.clavent.chat.DshHistory
import dev.clavent.engine.CrewStore
import dev.clavent.engine.StartArea
import dev.clavent.settings.AppSettings
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Run seed in an empty forge install, replace only the target APK, then run verify. */
@RunWith(AndroidJUnit4::class)
class MigrationAcceptanceTest {
    @Test fun upgrade() {
        val phase = InstrumentationRegistry.getArguments().getString("migration") ?: return
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        check(ctx.packageName == "dev.clavent.yeni.forge")
        val store = CrewStore(ctx.filesDir)
        val settings = AppSettings(ctx)
        val log = DshHistory(File(ctx.filesDir, "dsh-log"))
        val history = ChatHistory(File(ctx.filesDir, "chat_meta.properties"), log)
        val id = "migration50"
        if (phase == "seed") {
            check(!CrewStore.fileIn(ctx.filesDir).exists() && history.list().isEmpty())
            assertNull(store.start(setOf(StartArea.BUDGET)))
            assertNull(store.change("fon") { it.copy(out = true, provider = "fixture", model = "offline") })
            settings.setAutoArchive(false)
            settings.setDshProvider("fixture")
            // Instrumentation terminates the process on return. Flush pending apply() writes first.
            check(
                ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean("migration50Seeded", true).commit(),
            )
            log.append(
                id,
                buildJsonObject {
                    put("type", "user/message")
                    put("seq", 1)
                    putJsonObject("data") {
                        put("id", "example")
                        putJsonObject("source") { put("kind", "user") }
                        put("content", "Example history")
                    }
                },
            )
            history.setPinned(id, true)
            history.setProject(id, "sample")
        } else {
            check(phase == "verify")
        }
        val state = store.state()
        assertTrue(state.shows(StartArea.BUDGET))
        assertFalse(state.shows(StartArea.FUTURES))
        assertTrue(state.card("fon").out)
        assertEquals("fixture", state.card("fon").provider)
        assertEquals("offline", state.card("fon").model)
        assertFalse(settings.autoArchive.value)
        assertEquals("fixture", settings.dshProvider.value)
        assertTrue(history.list().any { it.id == id })
        assertTrue(history.isPinned(id))
        assertEquals("sample", history.project(id))
    }
}
