package dev.clavent.quick

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.ExifInterface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.clavent.chat.ChatItem
import dev.clavent.ui.ChatRow
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.chat.DRAFT_SIDE
import dev.clavent.ui.chat.DraftFiles
import dev.clavent.ui.chat.WorkCloud
import dev.clavent.ui.chat.WorkShape
import dev.clavent.ui.chat.keepPicture
import dev.clavent.ui.chat.userPicture
import dev.clavent.ui.chat.workNow
import dev.clavent.ui.settings.SettingsShots
import dev.clavent.ui.theme.Space
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h844dp-xhdpi")
class QuickSheetScreenshotTest {
    private val folder = File(RuntimeEnvironment.getApplication().filesDir, "home/uploads")
    private val none = QuickActions({}, {}, null, emptyList())

    @Before fun picture() {
        // The face stands still, or the picture would wait for its endless loop.
        ReflectionHelpers.callStaticMethod<Unit>(ValueAnimator::class.java, "setDurationScale", ReflectionHelpers.ClassParameter.from(Float::class.java, 0f))
        folder.mkdirs()
        val b = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        val sky = Paint().apply { shader = LinearGradient(0f, 0f, 0f, 1200f, 0xff3f8f6b.toInt(), 0xfff3c24d.toInt(), Shader.TileMode.CLAMP) }
        Canvas(b).drawRect(0f, 0f, 1600f, 1200f, sky)
        File(folder, "foto.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        // Read beforehand: the shot does not wait for the reader in the background.
        keepPicture("foto.jpg", folder)
        keepPicture("foto.jpg", folder, DRAFT_SIDE)
    }

    @Test fun `a picture is read by its plain name only`() {
        assertNotNull(userPicture("foto.jpg", folder))
        assertNull(userPicture("../uploads/foto.jpg", folder))
        assertNull(userPicture("yok.jpg", folder))
        assertNull(userPicture("fatura.pdf", folder))
    }

    @Test fun working() =
        SettingsShots.shots("quick-sheet-working") {
            val head = workNow(listOf(ChatItem.Tool("t", "web_search", "")), emptyList(), false).head
            Column {
                QuickHead(quickMood(true, head), "0:51", false, none.copy(onStop = {}))
                Column(Modifier.padding(horizontal = Space.md)) {
                    ChatRow(ChatItem.Notice("n", "Durduruldu."))
                    ChatRow(ChatItem.User("u", "Bu dolabın kumaşını nereden bulurum?\n\n[Ek: /data/user/0/dev.clavent/files/home/uploads/foto.jpg]", listOf("foto.jpg")))
                    QuickNow(quickSentence(head, true))
                }
            }
        }

    @Test fun commands() =
        SettingsShots.shots("quick-sheet-commands") {
            fun ran(
                key: String,
                line: String,
                result: String? = "ok",
            ) = ChatItem.Tool(key, "bash", "command: $line", result)
            val items =
                listOf(
                    ChatItem.User("u", "Bu videoyu dikey yap"),
                    ran("1", "ls -la /sdcard/Download"),
                    ran("2", "ffprobe a.mp4"),
                    ran("3", "pip install pillow"),
                    ran("4", "python3 kes.py"),
                    ran("5", "ffmpeg -i a.mp4 b.mp4", null),
                )
            val work = rememberSmallWork(items, waiting = false)
            Column {
                QuickHead(quickMood(true, work.head), "26:07", false, none.copy(onStop = {}))
                Column(Modifier.padding(horizontal = Space.md)) {
                    quickRows(items, "", 8).forEach { ChatRow(it) }
                    SmallNow(work)
                }
            }
        }

    @Test fun forms() =
        SettingsShots.shots("work-forms") {
            Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                WorkShape.entries.forEach {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.xl), verticalAlignment = Alignment.CenterVertically) {
                        WorkCloud(it)
                        WorkCloud(it, size = 96.dp)
                        Text(it.name)
                    }
                }
            }
        }

    @Test fun `a photo taken upright is shown upright`() {
        val photo = File(folder, "dik.jpg")
        File(folder, "foto.jpg").copyTo(photo, overwrite = true)
        ExifInterface(photo.path).run {
            setAttribute(ExifInterface.TAG_ORIENTATION, "6")
            saveAttributes()
        }
        val shown = userPicture("dik.jpg", folder)!!
        org.junit.Assert.assertTrue("${shown.width}x${shown.height}", shown.height > shown.width)
    }

    @Test fun attached() =
        SettingsShots.shots("chat-attached") {
            Column(Modifier.padding(Space.md)) {
                DraftFiles(listOf("foto.jpg", "fatura-aralik-2026.pdf")) {}
            }
        }

    @Test fun resting() =
        SettingsShots.shots("quick-sheet-resting") {
            Column {
                QuickHead(BubbleMood.IDLE, "Chrome üzerinden", true, none)
                Column(Modifier.padding(horizontal = Space.md)) {
                    ChatRow(ChatItem.User("u", "\n\n[Ek: /x/uploads/fatura.pdf]", listOf("fatura.pdf")))
                    ChatRow(ChatItem.Assistant("a", "Faturanın son ödeme günü 28 Aralık."))
                }
            }
        }
}
