package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Stitch 40 file-card variants (ADR-0060): each card over a real temp file with its real size (the zip
 * is a real 14-entry archive; the PDF page count and video duration are the sample values the mockup
 * shows, passed as the cards' known-values because their parsers do not run in this harness).
 * Record: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class FileCardsScreenshotTest {
    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        ClaventTheme(AppSettings.Theme.DARK) {
            Surface(
                color = Cp.colors.bgBase,
                contentColor = Cp.colors.labelPrimary,
            ) {
                Column(Modifier.width(390.dp).padding(Space.page)) { content() }
            }
        }
    }

    // Fixed relative fixtures (in the ignored build dir) keep the footer path in the goldens stable.
    private fun fixtureDir(): File = File("build/filecard-fixtures").apply { mkdirs() }

    private fun tempFile(
        name: String,
        bytes: Int,
    ): File = File(fixtureDir(), name).apply { writeBytes(ByteArray(bytes)) }

    private fun zipFile(): File {
        val zip = File(fixtureDir(), "fotograflar.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            repeat(14) { i ->
                out.putNextEntry(ZipEntry("foto-%02d.jpg".format(i + 1)))
                out.write(ByteArray(16) { it.toByte() })
                out.closeEntry()
            }
        }
        return zip
    }

    @Test fun spreadsheet() {
        val file = tempFile("giderler-aralik.xlsx", 12 * 1024)
        captureRoboImage(File("src/test/screenshots/file-card-spreadsheet.png")) {
            Frame {
                FileDocumentCard(
                    file,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                )
            }
        }
    }

    @Test fun document() {
        val file = tempFile("rapor.docx", 9 * 1024)
        captureRoboImage(File("src/test/screenshots/file-card-document.png")) {
            Frame {
                FileDocumentCard(
                    file,
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                )
            }
        }
    }

    @Test fun pdf() {
        val file = tempFile("rapor.pdf", 48 * 1024)
        captureRoboImage(File("src/test/screenshots/file-card-pdf.png")) {
            Frame { FileDocumentCard(file, "application/pdf", knownValues = FileCardKnownValues(pageCount = 2)) }
        }
    }

    @Test fun archive() {
        val file = zipFile()
        captureRoboImage(File("src/test/screenshots/file-card-archive.png")) {
            Frame {
                FileDocumentCard(
                    file,
                    "application/zip",
                    knownValues = FileCardKnownValues(entryCount = archiveEntryCount(file)),
                )
            }
        }
    }

    @Test fun video() {
        val file = tempFile("tatil-ozeti.mp4", 1024 * 1024)
        captureRoboImage(File("src/test/screenshots/file-card-video.png")) {
            Frame {
                FileVideoCard(file, "video/mp4", knownDurationMs = 42_000L) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF3A3049)))
                }
            }
        }
    }
}
