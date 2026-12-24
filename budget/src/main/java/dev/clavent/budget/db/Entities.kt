package dev.clavent.budget.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import java.time.LocalDate

/** A spending/income category (ADR-0034). Names are matched by folded text in code, so there is no unique index. */
@Entity(tableName = "category")
data class CategoryRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: Kind,
    val icon: String,
    val color: Long,
    val archived: Boolean = false,
)

/** One recorded payment or income; [amount] is whole lira, like `Money`. */
@Entity(
    tableName = "entry",
    foreignKeys = [ForeignKey(entity = CategoryRow::class, parentColumns = ["id"], childColumns = ["category_id"])],
    indices = [Index("date"), Index("category_id")],
)
data class EntryRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: LocalDate,
    val amount: Long,
    val kind: Kind,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    val note: String,
    val method: String,
    val source: EntrySource,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** A monthly plan line; [ym] is `YYYY-MM`. */
@Entity(tableName = "plan_row", indices = [Index("ym")])
data class PlanRowEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ym: String,
    val name: String,
    val kind: Kind,
    val amount: Long,
)

data class EntryWithCategory(
    @Embedded val entry: EntryRow,
    @Relation(parentColumn = "category_id", entityColumn = "id") val category: CategoryRow,
)

/** G: a monthly spending limit for one category; it goes with its category. */
@Entity(
    tableName = "category_limit",
    foreignKeys = [
        ForeignKey(entity = CategoryRow::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class CategoryLimitRow(
    @PrimaryKey @ColumnInfo(name = "category_id") val categoryId: Long,
    val amount: Long,
)

/** G: a record that repeats every month on [dayOfMonth]; [lastPostedYm] is the last month already added (`YYYY-MM`). */
@Entity(
    tableName = "recurring",
    foreignKeys = [
        ForeignKey(entity = CategoryRow::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("category_id")],
)
data class RecurringRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    val kind: Kind,
    val amount: Long,
    val note: String,
    @ColumnInfo(name = "day_of_month") val dayOfMonth: Int,
    @ColumnInfo(name = "start_ym") val startYm: String,
    @ColumnInfo(name = "end_ym") val endYm: String?,
    val active: Boolean,
    @ColumnInfo(name = "last_posted_ym") val lastPostedYm: String?,
)

/**
 * A saving goal (user decisions 2026-12-06). Not fed by hand: what is left of the main balance counts towards the goals
 * in [priority] order; [share] caps what this one takes (null = what is left); [assetId] links an investment (asset.id)
 * whose value counts towards it. No foreign key: a removed asset just stops counting.
 */
@Entity(tableName = "saving_goal")
data class SavingGoalRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val icon: String,
    val target: Long,
    val due: java.time.LocalDate?,
    val priority: Int,
    val share: Long?,
    @ColumnInfo(name = "asset_id") val assetId: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** One kind's total of the records created after a moment (the main balance). */
data class KindTotal(
    val kind: Kind,
    val total: Long,
)
