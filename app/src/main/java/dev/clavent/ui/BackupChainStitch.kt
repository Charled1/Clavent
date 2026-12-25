package dev.clavent.ui

import dev.clavent.engine.DshRoute
import dev.clavent.engine.FailoverReason

/*
 * Backup chain (Stitch 32 data, Stitch 53 presentation): the chain nodes and the recorded
 * failovers as plain data. The chain's rows now live on the Model services page (53a slot rows)
 * and its picker is the shared sheet (53b); BackupFailoversStitch/DailyBudgetStitch keep their
 * stateless sections. This file only builds the entry list and carries the failover row data.
 */

/** One node of the backup chain: the model's name, where it answers, and its place in line. */
internal data class BackupChainEntryUi(
    val model: String,
    val subtitle: String,
    val available: Boolean,
    val primary: Boolean,
    val position: Int,
)

/** One recorded switch to a backup, already worded: when it happened and its hop. */
internal data class FailoverEventUi(
    val timeLabel: String,
    val dayLabel: String,
    val fromLabel: String,
    val toLabel: String,
    val reason: FailoverReason,
)

/** The chain nodes in display order: the primary first (position 0), then the backups in their set order. */
internal fun backupChainEntries(
    primary: DshRoute,
    backups: List<DshRoute>,
    subtitle: (DshRoute) -> String,
    available: (DshRoute) -> Boolean,
): List<BackupChainEntryUi> =
    listOf(
        BackupChainEntryUi(
            model = primary.model,
            subtitle = subtitle(primary),
            available = available(primary),
            primary = true,
            position = 0,
        ),
    ) +
        backups.mapIndexed { index, route ->
            BackupChainEntryUi(
                model = route.model,
                subtitle = subtitle(route),
                available = available(route),
                primary = false,
                position = index + 1,
            )
        }
