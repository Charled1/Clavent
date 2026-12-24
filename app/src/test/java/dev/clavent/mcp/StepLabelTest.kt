package dev.clavent.mcp

import android.content.Context
import android.content.res.Configuration
import dev.clavent.policy.AutoPolicy
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/** What the bubble says for a real tool call: a short sentence in the phone's language, never an id or what was typed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class StepLabelTest {
    private data class Call(val tool: String, val args: String, val tr: String, val en: String)

    private val calls =
        listOf(
            Call("screen_read", "{}", "Ekran okunuyor", "Reading the screen"),
            Call(
                "screen_do",
                """{"steps":[{"action":"open","app":"WhatsApp"},{"action":"tap","target":"Ali"}]}""",
                "Ekranda işlem yapılıyor",
                "Working on the screen",
            ),
            Call("screen_tap", """{"node":"w12_n48"}""", "Ekrana dokunuluyor", "Tapping the screen"),
            Call("screen_tap", """{"text":"Bakiye 12.450 TL"}""", "Ekrana dokunuluyor", "Tapping the screen"),
            Call("screen_type", """{"text":"şifrem 1234"}""", "Metin yazılıyor", "Typing text"),
            Call("screen_scroll", """{"direction":"down"}""", "Ekran kaydırılıyor", "Scrolling the screen"),
            Call("screen_key", """{"key":"back"}""", "Tuşa basılıyor", "Pressing a key"),
            Call("screen_ocr", "{}", "Ekran okunuyor", "Reading the screen"),
            Call("app_open", """{"name":"WhatsApp"}""", "WhatsApp açılıyor", "Opening WhatsApp"),
            Call("app_open", """{"package":"com.example.shop"}""", "Uygulama açılıyor", "Opening an app"),
            Call("app_open", """{"uri":"https://wa.me/905550000000?text=selam"}""", "Bağlantı açılıyor", "Opening a link"),
            Call("notif_wait", """{"from":"Ayşe"}""", "Mesaj bekleniyor", "Waiting for a message"),
            Call("notif_reply", """{"text":"geliyorum"}""", "Mesaj gönderiliyor", "Sending a message"),
            Call("android_shell", """{"command":"settings get global adb_enabled"}""", "Komut çalıştırılıyor", "Running a command"),
            Call("web_search", """{"query":"hava"}""", "İnternette aranıyor", "Searching the web"),
            Call("web_fetch", """{"url":"https://example.com"}""", "Web sayfası okunuyor", "Reading a web page"),
            Call("bash", """{"command":"ls"}""", "Komut çalıştırılıyor", "Running a command"),
            Call("read", """{"file_path":"/a/b"}""", "Dosyalara bakılıyor", "Looking at files"),
            Call("write", """{"file_path":"/a/b","content":"x"}""", "Dosya yazılıyor", "Writing a file"),
            Call("todo_write", """{"todos":[]}""", "Plan yapılıyor", "Making a plan"),
            Call("subagent", """{"prompt":"x"}""", "Yardımcı çalışıyor", "A helper is working"),
            Call("budget_status", "{}", "Bütçeye bakılıyor", "Looking at the budget"),
            Call("budget_add", """{"amount":450}""", "Bütçe güncelleniyor", "Updating the budget"),
            Call("futures_account", "{}", "Piyasaya bakılıyor", "Looking at the market"),
            Call("calendar_add", """{"title":"Dişçi"}""", "Takvim güncelleniyor", "Updating the calendar"),
            Call("task_create", """{"name":"alarm"}""", "Görev ayarlanıyor", "Setting up a task"),
            Call("mcp__phone__device_info", "{}", "Telefona bakılıyor", "Checking the phone"),
            Call("mcp__github__create_issue", """{"title":"x"}""", "Bağlı servis kullanılıyor", "Using a linked service"),
            Call("brand_new_tool", """{"id":7}""", "İş sürüyor", "Working on it"),
        )

    @After fun restore() = speak(RuntimeEnvironment.getApplication())

    private fun speak(context: Context) = AgentStatus.init { res, args -> context.getString(res, *args) }

    private fun speak(tag: String) {
        val app = RuntimeEnvironment.getApplication()
        speak(app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }))
    }

    private fun label(
        tool: String,
        args: String = "{}",
    ) = AgentStatus.label(tool, Json.parseToJsonElement(args) as JsonObject)

    @Test fun `real calls read as a sentence in both languages`() {
        val wrong =
            listOf("tr" to Call::tr, "en" to Call::en).flatMap { (tag, want) ->
                speak(tag)
                calls.mapNotNull {
                        c ->
                    label(c.tool, c.args).takeIf { it != want(c) }?.let { "$tag ${c.tool} ${c.args}: \"$it\" instead of \"${want(c)}\"" }
                }
            }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `an app opened by its package shows its name, and a name too long for the pill gives way`() {
        val app = RuntimeEnvironment.getApplication()
        val context =
            app.createConfigurationContext(
                Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag("tr")) },
            )
        AgentStatus.init({ pkg -> if (pkg == "com.example.shop") "Çarşı" else null }) { res, args -> context.getString(res, *args) }
        assertEquals("Çarşı açılıyor", label("app_open", """{"package":"com.example.shop"}"""))
        assertEquals(
            "Instagram açıldı",
            AgentStatus.label("app_open", Json.parseToJsonElement("""{"name":"instagram"}""") as JsonObject, done = true),
        )
        assertEquals("Uygulama açılıyor", label("app_open", """{"name":"Çok Uzun Adlı Bir Alışveriş Uygulaması"}"""))
        assertEquals("Uygulama açılıyor", label("app_open", """{"name":"{\"x\":1}"}"""))
        assertEquals("Uygulama açılıyor", label("app_open", """{"package":"com.unknown"}"""))
    }

    @Test fun `every tool of the phone has words of its own that fit the pill`() {
        listOf("tr", "en").forEach { tag ->
            speak(tag)
            val other = label("brand_new_tool")
            val names = AutoPolicy.AUTO_OK + AutoPolicy.CARD_REQUIRED
            assertTrue(names.size > 100)
            val bad =
                names.map { it to label(it) }.filter {
                        (name, said) ->
                    said == other || said.isBlank() || '_' in said || name in said || said.length > 26
                }
            assertEquals("", bad.joinToString("\n"))
        }
    }
}
