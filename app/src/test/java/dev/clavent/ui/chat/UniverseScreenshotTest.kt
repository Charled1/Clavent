package dev.clavent.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.quick.BubbleMood
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ApprovalChatModePill
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.home.AreaHue
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Looks
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.panelFill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The universe at phone size, at rest: the home page, a named app, a waiting question, and the open keyboard's small map. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w412dp-h915dp-xhdpi")
class UniverseScreenshotTest {
    private val names =
        listOf(
            "Mesajlar" to 0x34C759, "Fotoğraflar" to 0xF2A33A, "Takvim" to 0x3B82F6, "Müzik" to 0xEC4899, "Haritalar" to 0x22A565,
            "Posta" to 0xE5533D, "Kamera" to 0x64748B, "Notlar" to 0xEAB308, "Tarayıcı" to 0x4F8DF5, "Video" to 0xDC2626,
            "Kişiler" to 0x0EA5A4, "Hava Durumu" to 0x38BDF8, "Podcast" to 0x9333EA, "Telefon" to 0x16A34A, "Dosyalar" to 0x2563EB, "Saat" to 0x475569,
        )

    /** A drawn logo: the rounded square a launcher gives, in the app's own colour. */
    private fun logo(
        name: String,
        rgb: Int,
    ) = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).also { b ->
        val canvas = Canvas(b)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFF000000.toInt() or rgb
        canvas.drawRoundRect(4f, 4f, 140f, 140f, 40f, 40f, paint)
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 76f
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        canvas.drawText(name.take(1), 72f, 99f, paint)
    }

    private val apps =
        names.map { (name, rgb) ->
            val icon = logo(name, rgb)
            UniverseApp(name, name, "$name uygulamasını aç", AtlasMatch.emoji(name, -1), icon.asImageBitmap(), lightOf(icon))
        }
    private val areas =
        listOf(
            UniverseArea("budget", "Bütçe", CpIcons.Wallet, AreaHue.VIOLET),
            UniverseArea("futures", "Vadeli", CpIcons.Candles, AreaHue.GREEN),
            UniverseArea("health", "Sağlık", CpIcons.Heart, AreaHue.PINK),
            UniverseArea("sports", "Spor", CpIcons.Ball, AreaHue.AMBER),
            UniverseArea("goals", "Hedefler", CpIcons.ListChecks, AreaHue.GREEN),
            UniverseArea("tasks", "Görevler", CpIcons.Clock, AreaHue.BLUE),
        )

    private fun shot(
        name: String,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        lit: Int = 2,
        typed: String? = null,
        mood: BubbleMood = BubbleMood.IDLE,
        asks: Boolean = false,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Column(Modifier.fillMaxSize().page()) {
                CpTopBar(
                    stringResource(R.string.app_name),
                    leading = { CpIconButton(CpIcons.Menu, stringResource(R.string.chat_menu), {}, tint = Cp.colors.labelPrimary) },
                    actions = {
                        ApprovalChatModePill(stringResource(R.string.full_approval_label)) {}
                        CpIconButton(CpIcons.MoreVertical, stringResource(R.string.chat_more), {}, tint = Cp.colors.labelPrimary)
                    },
                )
                Box(Modifier.weight(1f).padding(horizontal = Space.page)) {
                    AtlasPage(UniverseUi(apps, areas, lit, typed != null, mood, asks, still = true), UniverseActs()) {}
                }
                Box(Modifier.fillMaxWidth().padding(Space.page)) {
                    Box(Modifier.fillMaxWidth().clip(Radius.xl).panelFill().padding(Space.lg)) {
                        Text(typed ?: stringResource(R.string.composer_hint), color = if (typed == null) Cp.colors.labelTertiary else Cp.colors.labelPrimary)
                    }
                }
            }
        }
    }

    @Test fun home() = shot("universe-dark")

    @Test fun homeInLight() = shot("universe-light", AppSettings.Theme.LIGHT)

    @Test fun homeInGlass() = inLook(AppSettings.Look.GLASS) { shot("universe-glass", lit = 5) }

    @Test fun homeInNotebook() = inLook(AppSettings.Look.NOTEBOOK) { shot("universe-notebook", AppSettings.Theme.LIGHT, lit = 3) }

    @Test fun homeInContrast() = inLook(AppSettings.Look.CONTRAST) { shot("universe-contrast", lit = 0) }

    private fun inLook(
        look: AppSettings.Look,
        block: () -> Unit,
    ) {
        Looks.now = look
        try {
            block()
        } finally {
            Looks.now = AppSettings.Look.CLAVENT
        }
    }

    private fun drawer(
        name: String,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        open: Boolean = false,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Column(Modifier.width(360.dp).height(760.dp).page().padding(horizontal = Space.md, vertical = Space.lg)) {
                DrawerOrbit(
                    listOf(
                        DrawerPlace(CpIcons.Candles, "Vadeli", AreaHue.GREEN, "2 pozisyon") {},
                        DrawerPlace(CpIcons.Heart, "Sağlık", AreaHue.PINK, "118/76") {},
                        DrawerPlace(CpIcons.Wallet, "Bütçe", AreaHue.VIOLET, "Ana para 12.400 ₺") {},
                        DrawerPlace(CpIcons.Clock, "Görevler", AreaHue.BLUE, "çalışıyor") {},
                        DrawerPlace(CpIcons.Ball, "Spor", AreaHue.AMBER) {},
                        DrawerPlace(CpIcons.ListChecks, "Hedefler", AreaHue.GREEN) {},
                    ),
                    waiting = 2,
                    open = open,
                ) {}
                DrawerMore(
                    listOf(
                        DrawerPlace(CpIcons.Bell, "Proaktif", AreaHue.PINK, badge = 3) {},
                        DrawerPlace(CpIcons.Database, "Hafıza", AreaHue.BLUE) {},
                        DrawerPlace(CpIcons.List, "Listeler", AreaHue.VIOLET) {},
                        DrawerPlace(CpIcons.Notebook, "Defterim", AreaHue.AMBER) {},
                        DrawerPlace(CpIcons.Chart, "Ne yaptı?", AreaHue.GREEN) {},
                        DrawerPlace(CpIcons.Mic, "Sesli sohbet", AreaHue.PINK) {},
                        DrawerPlace(CpIcons.Layers, "Mini uygulamalar", AreaHue.GREEN) {},
                    ),
                    open,
                ) {}
                ChatsHead {}
            }
        }
    }

    @Test fun drawerFolded() = drawer("drawer-orbit")

    @Test fun drawerInGlass() = inLook(AppSettings.Look.GLASS) { drawer("drawer-orbit-glass", open = true) }

    @Test fun drawerInLight() = drawer("drawer-orbit-light", AppSettings.Theme.LIGHT)

    @Test fun theOrbitIsWidestInTheMiddle() {
        val xs = (0 until 6).map { orbitX(it, 6) }
        assertEquals(xs, xs.reversed())
        assertTrue(xs[2] > xs[1] && xs[1] > xs[0] && xs[0] > 40f)
        // One area may be switched off; five still stand on it.
        assertEquals(96f, orbitX(2, 5), 0.01f)
    }

    @Test fun questionWaits() = shot("universe-waiting", lit = 9, mood = BubbleMood.WAITING, asks = true)

    @Test
    @Config(qualifiers = "tr-w360dp-h560dp-xhdpi")
    fun namedWithTheKeyboardOpen() = shot("universe-typing", lit = 11, typed = "Hava durumuna bak")
}
