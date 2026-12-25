package dev.clavent.futures

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

class SqliteFuturesStore(
    context: Context,
) : FuturesStore {
    private val changeCount = MutableStateFlow(0L)
    override val changes: StateFlow<Long> = changeCount

    private val json =
        Json {
            ignoreUnknownKeys = false
            classDiscriminator = "type"
            encodeDefaults = true
        }

    private val helper =
        object : SQLiteOpenHelper(context, context.getDatabasePath("futures.db").absolutePath, null, DB_VERSION) {
            override fun onCreate(db: SQLiteDatabase) {
                TABLES.forEach { createTable(db, it) }
            }

            override fun onUpgrade(
                db: SQLiteDatabase,
                oldVersion: Int,
                newVersion: Int,
            ) {
                for ((version, migration) in migrations) {
                    if (version > oldVersion && version <= newVersion) migration(db)
                }
            }
        }

    override fun saveProposal(proposal: Proposal) = save("proposal", proposal.id, proposal.source.name, proposal.createdAt, proposal)

    override fun proposal(id: String): Proposal? = load("proposal", id)

    override fun proposals(limit: Int): List<Proposal> = loadAll("proposal", limit).map { json.decodeFromString<Proposal>(it) }

    override fun visibleProposals(recentLimit: Int): List<Proposal> {
        val live =
            listOf(ProposalStatus.OPEN, ProposalStatus.PENDING).flatMap { status ->
                loadAll(
                    "proposal",
                    selection = "json LIKE ?",
                    selectionArgs = arrayOf("%${proposalStatusJsonPattern(status)}%"),
                )
                    .map { json.decodeFromString<Proposal>(it) }
                    .filter { it.status == status }
            }
        return (live + proposals(recentLimit)).distinctBy { it.id }.sortedByDescending { it.createdAt }
    }

    override fun savePosition(position: Position) = save("position", position.id, position.kind.name, position.openedAt, position)

    override fun positions(
        kind: Kind?,
        open: Boolean?,
    ): List<Position> =
        loadAll("position")
            .map { json.decodeFromString<Position>(it) }
            .filter { !it.unfilled }
            .filter { kind == null || it.kind == kind }
            .filter { open == null || (it.closedAt == null) == open }
            .sortedByDescending { it.openedAt }

    override fun followedProposals(): Set<String> = loadAll("position").map { json.decodeFromString<Position>(it) }.followed()

    override fun saveLesson(lesson: Lesson) = save("lesson", lesson.id, lesson.kind.name, lesson.createdAt, lesson)

    override fun lessons(): List<Lesson> = loadAll("lesson").map { json.decodeFromString<Lesson>(it) }.sortedByDescending { it.createdAt }

    override fun deletePositions(ids: Set<String>) = deleteIds("position", ids)

    override fun deleteLessons(ids: Set<String>) = deleteIds("lesson", ids)

    private fun deleteIds(
        table: String,
        ids: Set<String>,
    ) {
        if (ids.isEmpty()) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { db.delete(table, "id = ?", arrayOf(it)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changeCount.value++
    }

    override fun saveRule(rule: LearnedRule) = save("rule", rule.id, rule.mode.name, rule.createdAt, rule)

    override fun rules(): List<LearnedRule> = loadAll("rule").map { json.decodeFromString<LearnedRule>(it) }.sortedByDescending { it.createdAt }

    override fun deleteRule(id: String) {
        helper.writableDatabase.delete("rule", "id = ?", arrayOf(id))
    }

    override fun appendRuleChange(change: RuleChange) = save("rule_change", change.id, change.by, change.at, change)

    override fun ruleChanges(): List<RuleChange> = loadAll("rule_change").map { json.decodeFromString<RuleChange>(it) }.sortedByDescending { it.at }

    override fun strategies(): List<Strategy> = loadAll("strategy").map { json.decodeFromString<Strategy>(it) }

    override fun saveStrategy(strategy: Strategy) = save("strategy", strategy.id, strategy.status.name, strategy.createdAt, strategy)

    override fun strategyTrades(strategyId: String?): List<StrategyTrade> =
        if (strategyId == null) {
            loadAll("strategy_trade")
        } else {
            loadAll("strategy_trade", selection = "kind = ?", selectionArgs = arrayOf(strategyId))
        }.map { json.decodeFromString<StrategyTrade>(it) }

    override fun saveStrategyTrades(trades: List<StrategyTrade>) {
        if (trades.isEmpty()) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            trades.forEach { insert(db, "strategy_trade", it.id, it.strategyId, it.entryAt, json.encodeToString(it)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changeCount.value++
    }

    override fun appendJournal(line: JournalLine) = save("journal", line.id, line.event.name, line.at, line)

    override fun journal(limit: Int): List<JournalLine> =
        loadAll("journal", limit)
            .map { json.decodeFromString<JournalLine>(it) }
            .sortedWith(compareByDescending<JournalLine> { it.at }.thenBy { it.id })

    override fun noteNeeded(): List<Position> {
        val noted =
            loadAll("journal")
                .map { json.decodeFromString<JournalLine>(it) }
                .notedPositionIds()
        return positions().filter { it.closedAt != null && it.id !in noted }.sortedByDescending { it.closedAt }
    }

    override fun markNoted(positionId: String) {
        val position = positions().firstOrNull { it.id == positionId } ?: return
        appendJournal(
            JournalLine(
                id = "note-$positionId-${System.currentTimeMillis()}",
                at = System.currentTimeMillis(),
                event = JournalEvent.NOTE,
                kind = position.kind,
                text = "position noted",
                positionId = positionId,
                symbol = position.symbol,
                contextId = position.contextId,
            ),
        )
    }

    override fun paperAnalysesToday(
        contextId: String?,
        at: Long,
    ): Int = paperAnalysisCount(helper.readableDatabase, contextId, TradingDay.dayOf(at))

    override fun reservePaperAnalysis(
        contextId: String?,
        at: Long,
        limit: Int,
    ): String? {
        val db = helper.writableDatabase
        db.beginTransaction()
        return try {
            val id = "paper-reservation-${java.util.UUID.randomUUID()}"
            if (paperAnalysisCount(db, contextId, TradingDay.dayOf(at)) >= limit) {
                null
            } else {
                appendJournal(
                    JournalLine(
                        id = id,
                        at = at,
                        event = JournalEvent.SYSTEM,
                        kind = Kind.PAPER,
                        text = PAPER_RESERVATION_TEXT,
                        contextId = contextId,
                    ),
                )
                id
            }.also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    override fun consumePaperReservation(reservationId: String): Boolean {
        val db = helper.writableDatabase
        db.beginTransaction()
        return try {
            val reservation = paperReservation(db, reservationId)
            if (reservation == null) {
                false
            } else {
                db.delete("journal", "id = ?", arrayOf(reservationId))
                true
            }.also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    override fun paperReservationValid(
        reservationId: String,
        contextId: String?,
        at: Long,
    ): Boolean {
        val reservation = paperReservation(helper.readableDatabase, reservationId)
        return reservation != null && reservation.contextId == contextId &&
            TradingDay.dayOf(reservation.at) == TradingDay.dayOf(at)
    }

    override fun completeScanAnalysis(reservationId: String): Boolean {
        val db = helper.writableDatabase
        db.beginTransaction()
        return try {
            val reservation = paperReservation(db, reservationId)
            if (reservation == null) {
                false
            } else {
                db.delete("journal", "id = ?", arrayOf(reservationId))
                appendJournal(
                    reservation.copy(
                        id = "scan-analysis-$reservationId",
                        text = SCAN_ANALYSIS_TEXT,
                    ),
                )
                true
            }.also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    override fun savePaperAnalysis(
        position: Position,
        limit: Int,
        reservationId: String,
    ): Boolean {
        val db = helper.writableDatabase
        db.beginTransaction()
        return try {
            val reservation = paperReservation(db, reservationId)
            val valid =
                reservation != null && reservation.contextId == position.contextId &&
                    TradingDay.dayOf(reservation.at) == TradingDay.dayOf(position.openedAt) &&
                    paperAnalysisCount(db, position.contextId, TradingDay.dayOf(position.openedAt)) <= limit
            if (!valid) {
                false
            } else {
                db.delete("journal", "id = ?", arrayOf(reservationId))
                savePosition(position)
                true
            }.also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    private fun paperReservation(
        db: SQLiteDatabase,
        reservationId: String,
    ): JournalLine? =
        db.query("journal", arrayOf("json"), "id = ?", arrayOf(reservationId), null, null, null).use { cursor ->
            if (!cursor.moveToFirst()) return null
            json.decodeFromString<JournalLine>(cursor.getString(0)).takeIf { it.text == PAPER_RESERVATION_TEXT }
        }

    private fun paperAnalysisCount(
        db: SQLiteDatabase,
        contextId: String?,
        day: LocalDate,
    ): Int {
        val positions =
            db.query("position", arrayOf("json"), null, null, null, null, null).use { cursor ->
                var count = 0
                while (cursor.moveToNext()) {
                    val position = json.decodeFromString<Position>(cursor.getString(0))
                    if (position.contextId == contextId && !position.auto &&
                        (position.kind == Kind.PAPER || position.kind == Kind.EXPERIMENT) &&
                        TradingDay.dayOf(position.openedAt) == day
                    ) {
                        count += 1
                    }
                }
                count
            }
        val analyses =
            db.query("journal", arrayOf("json"), null, null, null, null, null).use { cursor ->
                var count = 0
                while (cursor.moveToNext()) {
                    val line = json.decodeFromString<JournalLine>(cursor.getString(0))
                    if (line.contextId == contextId && TradingDay.dayOf(line.at) == day &&
                        (line.text == PAPER_RESERVATION_TEXT || line.text == SCAN_ANALYSIS_TEXT)
                    ) {
                        count += 1
                    }
                }
                count
            }
        return positions + analyses
    }

    override fun saveCard(card: Card) = save("card", card.id, card::class.java.simpleName, System.currentTimeMillis(), card)

    override fun openCards(): List<Card> = loadAll("card").map { json.decodeFromString<Card>(it) }

    override fun takeCard(id: String): Card? {
        val db = helper.writableDatabase
        db.beginTransaction()
        return try {
            val jsonRow =
                db.query("card", arrayOf("json"), "id = ?", arrayOf(id), null, null, null).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            val card = jsonRow?.let { json.decodeFromString<Card>(it) }
            if (card != null) db.delete("card", "id = ?", arrayOf(id))
            db.setTransactionSuccessful()
            card
        } finally {
            db.endTransaction()
        }
    }

    override fun resolveCard(
        id: String,
        accepted: Boolean,
    ) {
        helper.writableDatabase.delete("card", "id = ?", arrayOf(id))
    }

    private inline fun <reified T> save(
        table: String,
        id: String,
        kind: String,
        createdAt: Long,
        value: T,
    ) {
        insert(helper.writableDatabase, table, id, kind, createdAt, json.encodeToString(value))
        changeCount.value++
    }

    private fun insert(
        db: SQLiteDatabase,
        table: String,
        id: String,
        kind: String,
        createdAt: Long,
        body: String,
    ) {
        val values =
            ContentValues().apply {
                put("id", id)
                put("kind", kind)
                put("created_at", createdAt)
                put("json", body)
            }
        db.insertWithOnConflict(table, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private inline fun <reified T> load(
        table: String,
        id: String,
    ): T? {
        helper.readableDatabase.query(table, arrayOf("json"), "id = ?", arrayOf(id), null, null, null).use { cursor ->
            return if (cursor.moveToFirst()) json.decodeFromString<T>(cursor.getString(0)) else null
        }
    }

    private fun loadAll(
        table: String,
        limit: Int? = null,
        selection: String? = null,
        selectionArgs: Array<String>? = null,
    ): List<String> {
        val where = if (selection == null) "" else " WHERE $selection"
        val sql =
            if (limit == null) {
                "SELECT json FROM $table$where ORDER BY created_at DESC"
            } else {
                "SELECT json FROM $table$where ORDER BY created_at DESC LIMIT ?"
            }
        val args =
            when {
                selectionArgs != null && limit != null -> selectionArgs + limit.coerceAtLeast(0).toString()
                selectionArgs != null -> selectionArgs
                limit == null -> null
                else -> arrayOf(limit.coerceAtLeast(0).toString())
            }
        helper.readableDatabase.rawQuery(sql, args).use { cursor ->
            val out = mutableListOf<String>()
            while (cursor.moveToNext()) out += cursor.getString(0)
            return out
        }
    }

    companion object {
        const val DB_VERSION = 3
        private val STRATEGY_TABLES = listOf("strategy", "strategy_trade")
        private val TABLES = listOf("proposal", "position", "lesson", "rule", "rule_change", "journal", "card") + STRATEGY_TABLES
        private val migrations: List<Pair<Int, (SQLiteDatabase) -> Unit>> =
            listOf(
                2 to ::migrateLessonsToV2,
                // V3: the agent's own strategies and their virtual trades (ADR-0080). Nothing older changes.
                3 to { db -> STRATEGY_TABLES.forEach { createTable(db, it) } },
            )

        private fun createTable(
            db: SQLiteDatabase,
            table: String,
        ) = db.execSQL("CREATE TABLE $table (id TEXT PRIMARY KEY, kind TEXT, created_at INTEGER, json TEXT)")

        /**
         * V2: structured gate verdicts on lessons. Parses the old `gate-X`/`X-wrong-as-block` tags into
         * real fields (action hints come from the trade's proposal gate when it is still stored), so old
         * trades count in the gate scorecard. Tags are kept untouched.
         */
        private fun migrateLessonsToV2(db: SQLiteDatabase) {
            val json =
                Json {
                    ignoreUnknownKeys = true
                    classDiscriminator = "type"
                    encodeDefaults = true
                }
            val hintsByLesson = lessonActionHints(db, json)
            lessonRows(db).forEach { (id, body) ->
                runCatching { json.decodeFromString<Lesson>(body) }
                    .getOrNull()
                    ?.takeIf { it.gateVerdicts.isEmpty() }
                    ?.backfilledVerdicts(hintsByLesson[id].orEmpty())
                    ?.takeIf { it.gateVerdicts.isNotEmpty() }
                    ?.let { backfilled ->
                        val values =
                            ContentValues().apply {
                                put("json", json.encodeToString(backfilled))
                            }
                        db.update("lesson", values, "id = ?", arrayOf(id))
                    }
            }
        }

        private fun lessonRows(db: SQLiteDatabase): List<Pair<String, String>> =
            db.query("lesson", arrayOf("id", "json"), null, null, null, null, null).use { cursor ->
                val out = mutableListOf<Pair<String, String>>()
                while (cursor.moveToNext()) runCatching { out += cursor.getString(0) to cursor.getString(1) }
                out
            }

        /** Lesson id to gate actions from its trade's proposal (blocks first), for verdicts without `-as-` tags. */
        private fun lessonActionHints(
            db: SQLiteDatabase,
            json: Json,
        ): Map<String, Map<String, GateAction>> {
            fun rows(table: String): List<Pair<String, String>> =
                db.query(table, arrayOf("id", "json"), null, null, null, null, null).use { cursor ->
                    val out = mutableListOf<Pair<String, String>>()
                    while (cursor.moveToNext()) runCatching { out += cursor.getString(0) to cursor.getString(1) }
                    out
                }
            val gateByProposal =
                rows("proposal").associate { (id, body) ->
                    id to runCatching { json.decodeFromString<Proposal>(body).gate }.getOrNull()
                }
            val proposalByPosition =
                rows("position").associate { (id, body) ->
                    id to runCatching { json.decodeFromString<Position>(body).proposalId }.getOrNull()
                }

            fun hints(gate: GateResult?): Map<String, GateAction> =
                buildMap {
                    gate?.blocks?.forEach { put(it.rule, GateAction.BLOCK) }
                    gate?.warnings?.forEach { finding ->
                        if (finding.rule !in this) put(finding.rule, GateAction.WARN)
                    }
                }
            return lessonRows(db).associate { (id, body) ->
                val tradeId = runCatching { json.decodeFromString<Lesson>(body).tradeId }.getOrNull()
                id to hints(proposalByPosition[tradeId]?.let { gateByProposal[it] })
            }
        }
    }
}
