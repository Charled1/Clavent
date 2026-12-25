package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.mcp.BulkUndoItem
import dev.clavent.mcp.UndoEntry
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * "Ne yaptım?" (Stitch 45) visual lock: the stateless timeline over sample audit lines (a refused
 * message, a silent read, a task screen tap, a futures record, an allowed toggle), dark theme,
 * recorded once and compared after. Record:
 * ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class WhatDidIDoScreenshotTest {
    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        ClaventTheme(AppSettings.Theme.DARK) {
            Surface(
                color = Cp.colors.bgBase,
                contentColor = Cp.colors.labelPrimary,
            ) {
                Box(Modifier.width(390.dp).page().padding(Space.page)) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) { content() }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h1400dp")
    fun whatDidIDo() {
        captureRoboImage(File("src/test/screenshots/settings-what-did-i-do.png")) {
            Frame {
                val zone = ZoneOffset.UTC
                val actions =
                    parseWhatDidIActions(
                        listOf(
                            "2026-12-13T09:12:00Z dsh session=s1 tool=mcp__phone__sms_send DENY via=user_denied " +
                                "detail=Send a WhatsApp message to Ayse",
                            "2026-12-13T09:30:00Z dsh session=s1 tool=Read ALLOW via=read detail=/home/week.txt",
                            "2026-12-13T10:05:00Z phone task=t1 tool=mcp__phone__screen_tap ALLOW via=task allow-list",
                            "2026-12-13T11:40:00Z futures order complete position=p1",
                            "2026-12-13T12:02:00Z dsh session=s2 tool=mcp__phone__wifi_set ALLOW via=user " +
                                "detail=Turn Wi-Fi off",
                        ),
                    )
                val undoAt = Instant.parse("2026-12-13T12:00:00Z").toEpochMilli()
                WhatDidIContent(
                    groups =
                        groupWhatDidIActions(
                            filterWhatDidIActions(actions, WhatDidIFilter.TODAY, LocalDate.of(2026, 12, 13), zone),
                            zone,
                        ),
                    filter = WhatDidIFilter.TODAY,
                    header = WhatDidIDayHeader("13 December", zone),
                    onFilter = {},
                    undo =
                        BulkUndoUiState(
                            entries =
                                listOf(
                                    UndoEntry(
                                        "u-aaaa1111",
                                        "file_restore",
                                        "file_delete",
                                        undoAt,
                                    ),
                                    UndoEntry(
                                        "u-bbbb2222",
                                        "file_move",
                                        "file_move",
                                        undoAt + 60_000,
                                    ),
                                ),
                            selected = setOf("u-aaaa1111"),
                            results =
                                mapOf(
                                    "u-bbbb2222" to
                                        BulkUndoItem(
                                            "u-bbbb2222",
                                            "file_move",
                                            false,
                                            "NOT_FOUND: no undo token u-bbbb2222",
                                        ),
                                ),
                        ),
                )
            }
        }
    }
}
