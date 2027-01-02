package dev.clavent.backup

import dev.clavent.futures.SqliteFuturesStore

/**
 * The backup scope (ADR-0062): which databases exist, the schema version the installed app
 * declares for each, and which `filesDir` roots are selected. Anything outside this catalog is refused on restore.
 */
data class BackupCatalog(
    val currentSchemaVersions: Map<String, Int>,
    val fileRoots: List<String>,
) {
    companion object {
        val KNOWN_DATABASES = listOf("budget.db", "health.db", "memory.db", "futures.db")

        const val SCHEMA_BUDGET_DB = 5
        const val SCHEMA_HEALTH_DB = 2
        const val SCHEMA_MEMORY_DB = 3
        const val SCHEMA_FUTURES_DB = SqliteFuturesStore.DB_VERSION

        /**
         * What each store declares. Never read from the files: a new install has its version only in the write-ahead log,
         * the file itself says 0, and every backup was refused there as "newer than the app".
         */
        val SCHEMA_VERSIONS =
            mapOf(
                "budget.db" to SCHEMA_BUDGET_DB,
                "health.db" to SCHEMA_HEALTH_DB,
                "memory.db" to SCHEMA_MEMORY_DB,
                "futures.db" to SCHEMA_FUTURES_DB,
            )

        val DEFAULT_FILE_ROOTS =
            listOf(
                "home",
                "dsh-log",
                "dsh-home/sessions",
                "dsh-home/attachments",
                "chat_meta.properties",
                "projects.json",
                "budget/money.json",
                "budget/drafts.json",
                "country.json",
                "social.json",
                "goals/plan.json",
                "opportunity/corner.json",
                "tasks.json",
                "templates.json",
                "connectors",
                "apps",
                "miniapp_grants.json",
                "siteapi/recipes.json",
                "remote-mcp.json",
                "own-tools",
                "dsh-home/android/lessons.json",
                "dsh-home/android/lessons-control.json",
                "dsh-home/android/gaps.json",
                "dsh-home/android/gaps-control.json",
                "dsh-home/android/performance.jsonl",
                "proactive/mind.json",
                "proactive/feed.json",
                "proactive/muted.json",
                "written-digest",
                "dsh-home/skills",
                "dsh-home/skills-disabled",
                "dsh-home/android/subagent-templates.json",
                "dsh-home/android/crew.json",
                "dsh-home/android/area-settings.json",
                // Which chats the core holds and what was said there: without it a moved chat would start from nothing.
                "beyin-sohbet",
                "skill-drafts",
                "skill-library.json",
                "approval_grants.json",
                "agent-muted.txt",
                "tts/imports",
                "usage.json",
                "dsh-home/android/budget.json",
                "failover-history.json",
                "screen-counters.json",
                // Marks of finished moves: without them the old notes would be read in a second time.
                "budget/migrated-from-notes",
                "memory/migrated-from-vault",
                "legacy-skills-migrated",
            )

        /** What the app keeps and a backup does not carry, with the reason. BackupCoverageTest holds the two lists complete. */
        val LEFT_OUT =
            mapOf(
                "bridge-samples" to "paired computer sample delivery state is installation specific",
                "pending-writes" to "installation-specific write reconciliation in noBackupFilesDir",
                "read-recovery" to "one-use recovery tickets tied to this installation",
                "beyin" to "jobs the core is doing right now; a chat goes on from beyin-sohbet",
                "oyun" to "made again from the mini app at every start",
                "self-adb" to "this phone's own debugging key (ADR-0063)",
                "dsh-home/android/app-layer.patch.yml" to "holds the phone token; written again at every engine start",
                "goals/goals.sealed" to "sealed with this phone's key; goals/plan.json goes instead",
                "opportunity/corner.sealed" to "sealed with this phone's key; opportunity/corner.json goes instead",
                "proactive/mind.sealed" to "sealed with this phone's key; proactive/mind.json goes instead",
                "engine" to "comes with the app",
                "engine.lock" to "lives as long as an install",
                "bin" to "links into the installed app",
                "certs" to "read from the phone at every start",
                "phone-mcp.port" to "lives as long as the server",
                "turn-in-flight" to "lives as long as a reply",
                "task-queue.json" to "runs that wait right now; the tasks themselves go",
                "exam" to "how each version did on this phone; no use on another",
                "automation" to "this phone's alarms; made again from the tasks",
                "archive-files" to "an index of files on this phone; built again",
                "perf-baseline.json" to "measured on this phone",
                "atlas_learned.json" to "in the folder Android keeps out of backups; only what this install has already shown",
                "traces" to "diagnosis of this install",
                "logs" to "diagnosis and the audit log of this install",
                "debug-prompt.txt" to "a developer's test file",
                "direct-probe.sh" to "a developer's test file",
                "actual" to "leftovers that are being deleted",
                "rootfs" to "the old engines, on their way out",
            )

        /**
         * filesDir roots that must never enter a backup even if a parent root is ever selected (ADR-0063):
         * the wrapped self-ADB key is device authorization material, like the secrets prefs file.
         */
        val EXCLUDED_FILE_ROOTS = listOf("self-adb")

        val DEFAULT = BackupCatalog(SCHEMA_VERSIONS, DEFAULT_FILE_ROOTS)
    }
}
