package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.policy.ApprovalCenter
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ApprovalChatModePill
import dev.clavent.ui.ApprovalSheet
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.CompletableDeferred
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Mikrokosmos (Tur 3) görsel kilidi (ADR-0060): 24 uygulamalık harita ve onay bekleyen hâli,
 * indirgenmiş hareketle statik kare olarak kaydedilir. Kayıt:
 * ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class MikrokosmosScreenshotTest {
    private val names =
        listOf(
            "Mesajlar", "Fotoğraflar", "Takvim", "Notlar", "Müzik", "Haritalar", "Posta", "Dosyalar",
            "Saat", "Kamera", "Hava Durumu", "Hesap Makinesi", "Kişiler", "Tarayıcı", "Video", "Ses Kaydı",
            "Telefon", "Sağlık", "Çeviri", "Podcast", "Ev", "Oyunlar", "Ayarlar", "Ulaşım",
        )
    private val nodes = names.mapIndexed { i, name -> MikrokosmosNode(name, "$name example request $i", null) }

    @Test fun mapWith24Apps() {
        captureRoboImage(java.io.File("src/test/screenshots/mikrokosmos-24.png")) {
            Box(
                Modifier
                    .width(390.dp)
                    .height(582.dp)
                    .background(Color(0xFF0F0E16))
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                val input = MikrokosmosInput(nodes, MikrokosmosMode.IDLE, primaryIndex = 2, reduceMotion = true)
                MikrokosmosMap(input, onPick = {}, modifier = Modifier.fillMaxSize())
            }
        }
    }

    @Test fun mapWaitingForApproval() {
        val ctx = RuntimeEnvironment.getApplication()
        val approvals =
            ApprovalCenter(
                ctx,
                iconRes = android.R.drawable.ic_dialog_info,
                channelNameRes = R.string.app_name,
                allowRes = R.string.approve_allow,
                denyRes = R.string.approve_deny,
            )
        val pending =
            ApprovalCenter.Pending(
                id = 1,
                tool = "phone_send_message",
                title = "Annene mesaj gönderilsin mi?",
                detail = "Akşam eve erken geleceğim.",
                answer = CompletableDeferred(),
            )
        captureRoboImage(java.io.File("src/test/screenshots/mikrokosmos-waiting.png")) {
            Column(Modifier.width(390.dp).background(Color(0xFF0F0E16)).padding(12.dp)) {
                val input = MikrokosmosInput(nodes, MikrokosmosMode.WAITING, primaryIndex = 0, reduceMotion = true)
                MikrokosmosMap(input, onPick = {}, modifier = Modifier.fillMaxWidth().height(488.dp))
                ApprovalSheet(pending, approvals)
            }
        }
    }

    /**
     * The whole new-chat screen at phone size (412x915dp, 2026-12-13): top bar with one mode pill, the compact
     * grid toggle right under it, then header + map + the slot under the map filling the rest down to the
     * composer placeholder — no empty band, nothing below the fold.
     */
    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun mapFitsPhoneScreen() {
        captureRoboImage(java.io.File("src/test/screenshots/mikrokosmos-phone-fit.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Column(Modifier.width(412.dp).height(915.dp).background(Color(0xFF0F0E16))) {
                    CpTopBar(
                        title = stringResource(R.string.chat_new),
                        subtitle = listOf(stringResource(R.string.app_name), "muse-ember-1.1-free").joinToString(" · "),
                        leading = { CpIconButton(CpIcons.Menu, stringResource(R.string.chat_menu), {}) },
                        actions = {
                            ApprovalChatModePill(stringResource(R.string.full_approval_label)) {}
                            CpIconButton(CpIcons.MoreVertical, stringResource(R.string.chat_more), {})
                        },
                    )
                    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Space.page)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = Space.lg),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = {}) { Text(stringResource(R.string.atlas_show_grid)) }
                        }
                        AtlasMapBody(
                            input =
                                MikrokosmosInput(
                                    nodes,
                                    MikrokosmosMode.IDLE,
                                    primaryIndex = 2,
                                    reduceMotion = true,
                                ),
                            onPick = {},
                            modifier = Modifier.weight(1f),
                        ) {
                            SlotPill()
                        }
                    }
                    ComposerPlaceholder()
                }
            }
        }
    }

    /** The example-request pill under the map, at the slot height the fit reserves for idle mode. */
    @Composable
    private fun SlotPill() {
        Box(
            Modifier
                .fillMaxWidth()
                .height(AtlasFit.slotDp(MikrokosmosMode.IDLE).dp)
                .padding(top = Space.sm),
            contentAlignment = Alignment.TopCenter,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1E1B29))
                    .padding(horizontal = Space.md, vertical = Space.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Text(
                    nodes[2].example,
                    Modifier.weight(1f, fill = false),
                    color = Color(0xFFF3F1FF),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.atlas_ask),
                    color = Color(0xFFA78BFA),
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }

    /** The composer box the fitted screen must end above. */
    @Composable
    private fun ComposerPlaceholder() {
        Box(Modifier.fillMaxWidth().padding(Space.page)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Space.xl))
                    .background(Color(0xFF1E1B29))
                    .padding(Space.lg),
            ) {
                Text(stringResource(R.string.chat_hint), color = Color(0xFFA7A3B8))
            }
        }
    }
}
