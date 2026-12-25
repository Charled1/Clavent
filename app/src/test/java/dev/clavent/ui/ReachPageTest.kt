package dev.clavent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.mcp.UndoEntry
import dev.clavent.settings.AppSettings
import dev.clavent.ui.settings.*
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.*

/** How the page says a deleted file. */
private const val DONE = "Dosyaları düzenledim"

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w392dp-h1400dp")
class ReachPageTest {
    private val screen = ComposeRenderHarness()

    @After fun dispose() = screen.dispose()

    private fun shot(
        name: String,
        light: Boolean = false,
        tall: Int = 844,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(if (light) AppSettings.Theme.LIGHT else AppSettings.Theme.DARK) {
            Box(Modifier.width(392.dp).height(tall.dp).page()) { content() }
        }
    }

    private val now = ZonedDateTime.parse("2026-12-23T09:21:00+03:00")

    private fun item(
        mins: Long,
        title: String,
        kind: ApprovalKind,
        refused: Boolean = false,
    ) = WhatDidIAction(
        now.minusMinutes(mins).toInstant(),
        "demo",
        title,
        if (refused) WhatDidIStatus.REFUSED else WhatDidIStatus.ALLOWED,
        if (refused) WhatDidIVia.USER_DENIED else WhatDidIVia.USER,
        kind,
    )

    private val actions =
        listOf(
            item(15, "Fotoğrafları klasöre taşı", ApprovalKind.OTHER),
            item(36, "Ayşe’ye mesaj", ApprovalKind.MESSAGE, true),
            item(63, "Mehmet’e mesaj", ApprovalKind.MESSAGE),
            item(87, "Faturayı aç", ApprovalKind.SCREEN),
            item(111, "Sabah özetini yaz", ApprovalKind.OTHER),
        )
    private val entry = UndoEntry("demo", "file_restore", "file_delete", now.minusMinutes(9).toInstant().toEpochMilli())

    @Composable private fun content(empty: Boolean = false) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            ReachContent(reachDay(if (empty) emptyList() else actions, now), if (empty) emptyList() else listOf(entry))
        }
    }

    @Test fun dark() = shot("reach-dark") { content() }

    @Test fun light() = shot("reach-light", true) { content() }

    @Test
    @Config(fontScale = 1.5f)
    fun large() = shot("reach-large", tall = 1350) { content() }

    @Test fun empty() = shot("reach-empty", tall = 500) { content(true) }

    @Test fun filterKeepsUndoAndRestoresAll() {
        val page = screen.render { content() }
        screen.click(page, "Dışarıya")
        screen.assertTextGone(page, "Faturayı aç")
        screen.assertTextShown(page, "Ayşe’ye mesaj")
        screen.assertTextShown(page, DONE)
        screen.click(page, "Hepsi")
        screen.assertTextShown(page, "Faturayı aç")
    }

    @Test fun undoRequiresConfirmation() {
        var dispatched = false
        val page = screen.render { ReachContent(reachDay(actions, now), listOf(entry)) { dispatched = true } }
        screen.click(page, DONE)
        screen.click(page, "Seçilenleri geri al")
        assertFalse(dispatched)
    }
}
