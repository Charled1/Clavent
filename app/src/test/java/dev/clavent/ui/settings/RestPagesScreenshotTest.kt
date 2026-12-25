package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.chat.Skill
import dev.clavent.chat.SkillDrafts
import dev.clavent.chat.SkillImport
import dev.clavent.chat.SkillLibraryItem
import dev.clavent.chat.SkillLibraryState
import dev.clavent.chat.SkillSource
import dev.clavent.chat.SkillToolUse
import dev.clavent.decision.DecisionConfig
import dev.clavent.decision.DecisionService
import dev.clavent.decision.DecisionStats
import dev.clavent.engine.BuiltinSubagentTemplates
import dev.clavent.engine.SubagentTemplateDef
import dev.clavent.keepalive.BackgroundHealthCheck
import dev.clavent.keepalive.BackgroundHealthFix
import dev.clavent.keepalive.BackgroundHealthRow
import dev.clavent.keepalive.BackgroundHealthStatus
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.mcp.Risk
import dev.clavent.selfadb.PrivilegedBackendChoice
import dev.clavent.selfadb.SelfAdbState
import dev.clavent.shizuku.ShizukuState
import dev.clavent.sports.FavTeam
import dev.clavent.sports.MemoryKv
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.sports.SportsPrefs
import dev.clavent.sports.UnsupportedSource
import dev.clavent.tools.screen.AccessibilityState
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.search.ArchiveFilesActions
import dev.clavent.ui.search.ArchiveFilesLines
import dev.clavent.ui.search.ArchiveFilesUi
import dev.clavent.ui.search.ArchiveFilter
import dev.clavent.ui.search.ArchiveHit
import dev.clavent.ui.search.ArchiveKind
import dev.clavent.ui.search.ArchiveSearchContent
import dev.clavent.ui.search.ArchiveSearchUiState
import dev.clavent.ui.search.groupArchiveHits
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.util.Locale

/** Helpers, decision model, phone control, skills and servers, archive search and sports, with invented names and values. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "tr-w390dp-h3600dp-xhdpi",
)
class RestPagesScreenshotTest {
    private val own =
        SubagentTemplateDef(
            id = "market-listesi",
            name = "Market listesi",
            description = "Haftalık market listesini hazırlar",
            instructions = "Listeyi bütçeye göre hazırla.",
            allowedTools = listOf("budget_status", "calendar_events"),
        )

    @Test fun helpers() = SettingsShots.shots("settings-helpers") { SubagentTemplatesContent(BuiltinSubagentTemplates.list + own) }

    @Test fun helperEditor() = SettingsShots.shots("settings-helper-edit") { SubagentTemplateEditor(own, emptySet(), {}) { null } }

    @Test fun decision() =
        SettingsShots.shots("settings-decision") {
            DecisionContent(
                DecisionUiState(
                    DecisionConfig(
                        enabled = true,
                        service = DecisionService.TYPESAFE,
                        filter = true,
                        screenState = true,
                        describedTap = true,
                        intent = true,
                        routes = false,
                    ),
                    offReason = null,
                    stats = DecisionStats.Snapshot(total = 12, answered = 10, timeouts = 1, failed = 1, avgMs = 420, chatOnlyOverridden = 2, last = recent),
                    hasKey = true,
                    chatProviders = emptyList(),
                ),
                DecisionActions({}, {}, {}, { 0.82 }, { _, _ -> }, {}),
            )
        }

    private val recent =
        listOf(
            DecisionStats.Entry(DecisionStats.Kind.SCREEN, DecisionStats.Outcome.ANSWERED, 380, 1_700_000_000_000L),
            DecisionStats.Entry(DecisionStats.Kind.TURN, DecisionStats.Outcome.TIMEOUT, 1200, 1_700_000_000_100L),
        )

    @Test fun phoneControl() =
        SettingsShots.shots("settings-phone-control") {
            Column {
                PhoneSaid(listOf(R.string.control_miss_listener, R.string.control_miss_battery), PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST) {}
                PlainSection(stringResource(R.string.phone_connections)) {
                    ShizukuLines(ShizukuState.READY, "battery: ok\nphantom: off", {}, {}, {})
                    SelfAdbConnectionCard(SelfAdbState.UNPAIRED, enabled = true) {}
                    AccessibilityRow(AccessibilityState.BOUND)
                    ListenerRow(granted = false)
                    UsageAccessRow(resumed = 0)
                }
                PlainSection(stringResource(R.string.set_background), stringResource(R.string.bg_health_desc)) {
                    Background(BackgroundHealthCheck.BATTERY, BackgroundHealthStatus.ACTION_NEEDED, BackgroundHealthFix.BATTERY_SETTINGS)
                    Background(BackgroundHealthCheck.KEEPALIVE_SERVICE, BackgroundHealthStatus.OK, BackgroundHealthFix.NONE)
                    Background(BackgroundHealthCheck.PHANTOM_KILLER, BackgroundHealthStatus.UNKNOWN, BackgroundHealthFix.APP_DETAILS)
                }
                PlainSection(stringResource(R.string.phone_layer_header)) { LayerOrder() }
            }
        }

    @Composable
    private fun Background(
        check: BackgroundHealthCheck,
        status: BackgroundHealthStatus,
        fix: BackgroundHealthFix,
    ) = BackgroundHealthLine(BackgroundHealthRow(check, status, fix), null) {}

    private val courier =
        SkillLibraryItem(
            name = "kargo-takibi",
            description = "SMS ve bildirimlerden kargo durumunu toplar.",
            source = SkillSource.IMPORTED,
            state = SkillLibraryState.DISABLED,
            managed = false,
            body = "# Kargo takibi\n\n1. `notif_read` ile bildirimi oku.\n2. `notif_reply` ile cevap yaz.\n3. `kargo_sorgula` çağır.",
            hash = null,
            tools =
                listOf(
                    SkillToolUse("notif_read", Risk.READ, cardRequired = false, known = true),
                    SkillToolUse("notif_reply", Risk.WRITE, cardRequired = true, known = true),
                    SkillToolUse("kargo_sorgula", null, cardRequired = false, known = false),
                ),
            risk = Risk.WRITE,
            canEnable = false,
            unknownTools = listOf("kargo_sorgula"),
        )

    @Test fun skillsAndServers() =
        SettingsShots.shots("settings-mcp") {
            Column {
                McpOpening(skills = 2, servers = 1, busy = false, trouble = null)
                PlainSection(stringResource(R.string.skill_drafts), stringResource(R.string.skill_drafts_note)) {
                    DraftRow(SkillDrafts.Draft("haftalik-rapor", "Haftalık özeti hazırlar", "adımlar", "0123456789ab"), last = true) {}
                }
                PlainSection(stringResource(R.string.mcp_skills_skills)) {
                    SkillRow(Skill("fatura-avcisi", "Bildirimlerden ve e-postadan faturaları toplar", true, false), courier, true, {}) {}
                    SkillRow(Skill("sabah-ozeti", "Takvim, hava ve bütçeden sabah özeti", true, false), null, true, {}) {}
                    SkillRow(Skill("kargo-takibi", courier.description, false, false), courier, true, {}) {}
                }
                PlainSection(stringResource(R.string.mcp_remote_header), stringResource(R.string.mcp_remote_untrusted)) {
                    RemoteServerRow(RemoteMcpServer("pc", "PC köprüsü", "http://10.0.0.9:8800/mcp"), true, {}, {}) {}
                    val old = RemoteMcpServer("eski", "Eski sunucu", "http://eski.example/mcp", enabled = false).apply { invalidReason = "scheme" }
                    RemoteServerRow(old, true, {}, {}) {}
                }
                PhoneServerLines(51234, {}) {}
            }
        }

    @Test fun skillPreview() =
        SettingsShots.shots("settings-skill-library") {
            SkillPreviewContent(courier, busy = false, actions = SkillPreviewActions(onEnable = {}, onDelete = {}, onDismiss = {}))
        }

    @Test fun skillImport() =
        SettingsShots.shots("settings-skill-import") {
            val body = "# PDF Özetleyici\n\n1. Seçilen PDF dosyasını bash ile metne çevir.\n2. Başlıkları çıkar."
            val preview =
                SkillImport.Preview(
                    name = "pdf-ozetleyici",
                    description = "Seçilen PDF dosyasını metne çevirir, ana başlıkları çıkarır.",
                    body = body,
                    rawText = "---\nname: pdf-ozetleyici\nversion: 1.2.0\npermissions: [bash]\n---\n\n$body",
                    sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                    warnings = listOf(SkillImport.Warning.IGNORED_FRONTMATTER, SkillImport.Warning.SHELL_MENTION),
                    ignoredKeys = listOf("permissions", "version"),
                    fromPackage = false,
                )
            SkillImportContent(preview, "SKILL.md", SkillImportFlags(busy = false, duplicateDraft = false, duplicateSkill = false)) {}
        }

    private val hits =
        listOf(
            ArchiveHit(ArchiveKind.DOCUMENT, "fatura-kasim.pdf", "Kulaklık faturası, kasım", LocalDate.of(2026, 11, 14), "/belge", detail = "Download/Faturalar"),
            ArchiveHit(ArchiveKind.SCREEN, "Örnek Mağaza · Sipariş özeti", "Siparişiniz teslim edildi: Kulaklık kargoda", LocalDate.of(2026, 11, 12), null),
            ArchiveHit(ArchiveKind.CHAT, "Kulaklığı iade etsem mi", "Kulaklığı iade etsem mi diye sormuştun", LocalDate.of(2026, 11, 20), "s1"),
        )

    @Test fun archiveSearch() =
        SettingsShots.shots("settings-archive-search") {
            Column {
                val groups = groupArchiveHits(hits, ArchiveFilter.ALL)
                ArchiveSearchContent(ArchiveSearchUiState("kulaklık", ArchiveFilter.ALL, groups, searching = false), {}, {}, Locale.forLanguageTag("tr")) {}
                PlainSection(stringResource(R.string.archive_files_section)) {
                    PlainSwitch(stringResource(R.string.archive_files_title), stringResource(R.string.archive_files_desc), true) {}
                    ArchiveFilesLines(
                        ArchiveFilesUi(true, false, "content://ornek/tree/primary%3ABelgeler%2FPDF", 48),
                        ArchiveFilesActions({ _, _ -> }, {}, {}, {}),
                    )
                }
            }
        }

    @Test fun sports() {
        val prefs = SportsPrefs(MemoryKv())
        prefs.followTeam(Sport.FOOTBALL, FavTeam("a", "Kuzey Yıldızı", "tur.1"), true)
        prefs.followTeam(Sport.FOOTBALL, FavTeam("b", "Boğazhisar", "tur.1"), true)
        val hub = SportsHub(UnsupportedSource, prefs, { 1_797_681_600_000L })
        SettingsShots.shots("settings-sports") { SportsPage(hub) }
    }
}
