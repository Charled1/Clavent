package dev.clavent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.checklist.Checklist
import dev.clavent.settings.AppSettings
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w392dp-h1400dp")
class ListPageTest {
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

    private val market =
        Checklist(
            "a",
            "Market",
            "- [ ] Süt\n- [ ] Yumurta, 15’li\n- [ ] Domates, 1 kilo\n- [ ] Zeytinyağı\n- [x] Ekmek\n- [x] Yoğurt",
            emptyList(),
            1,
        )
    private val items =
        listOf(
            market,
            market.copy(id = "b", title = "Tatil hazırlığı", content = "- [ ] Bilet\n- [x] Pasaport"),
            market.copy(id = "c", title = "Kütüphane", content = "- [x] Kitap"),
        )
    private var updated = ""
    private var created = false

    @Composable private fun content(empty: Boolean = false) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            ChecklistPreview(
                if (empty) emptyList() else items,
                { created = true },
                { ChecklistCardActions({}, {}, {}, {}, {}) },
                { _, text ->
                    updated = text
                    true
                },
                { it("Elma") },
            )
        }
    }

    @Test fun dark() = shot("lists-dark") { content() }

    @Test fun light() = shot("lists-light", true) { content() }

    @Test
    @Config(fontScale = 1.5f)
    fun large() = shot("lists-large", tall = 1100) { content() }

    @Test fun empty() = shot("lists-empty", tall = 350) { content(true) }

    @Test fun toggleAndOpenFinished() {
        val page = screen.render { content() }
        screen.click(page, "Süt")
        assertEquals(market.content.replace("[ ] Süt", "[x] Süt"), updated)
        screen.click(page, "Göster")
        screen.assertTextShown(page, "Kütüphane")
        screen.click(page, "Aç")
        screen.assertTextShown(page, "Bilet")
    }

    @Test fun newList() {
        val page = screen.render { content(true) }
        screen.click(page, "Yeni liste")
        assertTrue(created)
    }
}
