package dev.clavent.ui.chat

import dev.clavent.sourceText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G1/D5: work launched after the sheet dismisses must run in the app scope, not the
 * sheet's rememberCoroutineScope (cancelled when the sheet leaves composition).
 */
class PlusSheetScopeTest {
    private fun src(path: String) = File("src/main/java/dev/clavent/$path").readText()

    @Test fun `post-dismiss work launches in the app scope`() {
        val sheet = src("ui/chat/PlusSheet.kt")
        assertTrue(sheet, sheet.contains("app.scope.launch"))
        assertFalse(
            "bare sheet-scope launches remain",
            Regex("""(?<![\w.])scope\.launch""").containsMatchIn(sheet),
        )
    }

    @Test fun `the app scope is exposed for post-dismiss work`() {
        val app = sourceText("src/main/java/dev/clavent/ClaventApp.kt")
        assertTrue(app, app.contains("val scope = CoroutineScope"))
        assertFalse(app, app.contains("private val scope = CoroutineScope"))
    }
}
