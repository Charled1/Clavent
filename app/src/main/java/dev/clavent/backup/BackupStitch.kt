package dev.clavent.backup

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.settings.DiagGo
import dev.clavent.ui.settings.PageSaid
import dev.clavent.ui.settings.PlainSection
import dev.clavent.ui.settings.said
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordChoices

/** The page's display state: parallel work, the secrets opt-in and the last outcome line. */
internal data class BackupContentState(
    val busy: Boolean,
    val includeSecrets: Boolean,
    val message: String?,
)

/** One line of "what's in the backup": a part of the real catalog in the user's words. */
internal enum class BackupPart(
    @StringRes val title: Int,
    @StringRes val detail: Int,
    /** The databases and file roots of [BackupCatalog] this line speaks for; empty for the settings files. */
    val holds: List<String>,
) {
    RECORDS(
        R.string.bak_records,
        R.string.bak_records_detail,
        listOf("budget.db", "health.db", "memory.db", "futures.db", "budget/migrated-from-notes", "memory/migrated-from-vault"),
    ),
    SETTINGS(
        R.string.backup_contents_settings,
        R.string.backup_contents_settings_detail,
        listOf(
            "approval_grants.json",
            "agent-muted.txt",
            "social.json",
            "tts/imports",
            "usage.json",
            "dsh-home/android/budget.json",
            "failover-history.json",
            "screen-counters.json",
        ),
    ),
    CHATS(
        R.string.bak_chats,
        R.string.bak_chats_detail,
        listOf("dsh-log", "beyin-sohbet", "dsh-home/sessions", "dsh-home/attachments", "chat_meta.properties", "home", "projects.json"),
    ),
    PLANS(R.string.bak_plans, R.string.bak_plans_detail, listOf("budget/money.json", "budget/drafts.json", "country.json", "goals/plan.json", "opportunity/corner.json")),
    JOBS(
        R.string.bak_jobs,
        R.string.bak_jobs_detail,
        listOf("tasks.json", "templates.json", "connectors", "apps", "miniapp_grants.json", "siteapi/recipes.json", "remote-mcp.json"),
    ),
    LEARNED(
        R.string.bak_learned,
        R.string.bak_learned_detail,
        listOf(
            "own-tools", "dsh-home/android/lessons.json", "dsh-home/android/lessons-control.json", "dsh-home/android/gaps.json",
            "dsh-home/android/gaps-control.json", "dsh-home/android/performance.jsonl", "proactive/mind.json", "proactive/feed.json",
            "proactive/muted.json", "written-digest",
        ),
    ),
    SKILLS(
        R.string.bak_skills,
        R.string.bak_skills_detail,
        listOf(
            "dsh-home/skills",
            "dsh-home/skills-disabled",
            "dsh-home/android/subagent-templates.json",
            "dsh-home/android/crew.json",
            "dsh-home/android/area-settings.json",
            "skill-drafts",
            "skill-library.json",
            "legacy-skills-migrated",
        ),
    ),
}

/** The lines whose part of [catalog] is really collected, so the page never names something the backup leaves out. */
internal fun backupParts(catalog: BackupCatalog = BackupCatalog.DEFAULT): List<BackupPart> {
    val collected = BackupCatalog.KNOWN_DATABASES + catalog.fileRoots
    return BackupPart.entries.filter { part -> collected.containsAll(part.holds) }
}

/** Settings → Backup: what a backup is, with the keys in or out as its word, then what it holds and how to bring it back. */
@Composable
internal fun BackupContent(
    state: BackupContentState,
    onToggleSecrets: (Boolean) -> Unit,
    onCreate: () -> Unit,
    onRestore: () -> Unit,
) {
    Column {
        BackupSaid(state.includeSecrets, onToggleSecrets)
        MoneyText(stringResource(R.string.bak_password), Modifier.padding(bottom = Space.lg))
        CpButton(
            stringResource(if (state.busy) R.string.backup_working else R.string.backup_create_now),
            onClick = onCreate,
            modifier = Modifier.fillMaxWidth(),
            busy = state.busy,
        )
        state.message?.let {
            Text(it, Modifier.padding(top = Space.md), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary)
        }
        PlainSection(stringResource(R.string.backup_section_contents)) {
            val parts = backupParts()
            parts.forEach { MoneyLine(stringResource(it.title), stringResource(it.detail), last = it == parts.last()) }
        }
        PlainSection(stringResource(R.string.backup_section_excluded)) {
            if (!state.includeSecrets) MoneyLine(stringResource(R.string.bak_keys), stringResource(R.string.bak_keys_detail))
            MoneyLine(stringResource(R.string.bak_adb), stringResource(R.string.bak_adb_detail), last = true)
        }
        PlainSection(stringResource(R.string.backup_restore), stringResource(R.string.backup_restore_warn)) {
            DiagGo(stringResource(R.string.backup_pick_file), enabled = !state.busy, onClick = onRestore)
        }
    }
}

/** Whether keys and passwords go along (ADR-0068, off unless the user asks for it); what that means is said while it is on. */
@Composable
private fun BackupSaid(
    includeSecrets: Boolean,
    onToggleSecrets: (Boolean) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    PageSaid(
        listOf(
            said(
                stringResource(R.string.bak_said),
                stringResource(if (includeSecrets) R.string.bak_word_in else R.string.bak_word_out),
            ) { open = !open },
        ),
    )
    if (open) {
        WordChoices(listOf(stringResource(R.string.bak_word_out), stringResource(R.string.bak_word_in)), if (includeSecrets) 1 else 0) {
            open = false
            onToggleSecrets(it == 1)
        }
    }
    if (includeSecrets) {
        Text(
            stringResource(R.string.backup_include_secrets_warn),
            Modifier.padding(bottom = Space.md),
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.warn,
        )
    }
}
