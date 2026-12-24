package dev.clavent.budget.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/** Blocking calls for the budget tools (they already run off the main thread); Flows for the screen. */
@Dao
interface BudgetDao {
    @Query("SELECT * FROM entry WHERE date >= :from AND date < :toExclusive ORDER BY date, id")
    fun entriesBetween(
        from: LocalDate,
        toExclusive: LocalDate,
    ): List<EntryRow>

    @Transaction
    @Query("SELECT * FROM entry WHERE date >= :from AND date < :toExclusive ORDER BY date DESC, id DESC")
    fun observeEntriesBetween(
        from: LocalDate,
        toExclusive: LocalDate,
    ): Flow<List<EntryWithCategory>>

    @Query("SELECT * FROM plan_row WHERE ym = :ym ORDER BY id")
    fun planFor(ym: String): List<PlanRowEntity>

    @Query("SELECT * FROM plan_row WHERE ym = :ym ORDER BY id")
    fun observePlanFor(ym: String): Flow<List<PlanRowEntity>>

    @Query("SELECT * FROM category ORDER BY id")
    fun categories(): List<CategoryRow>

    @Query("SELECT * FROM category ORDER BY id")
    fun observeCategories(): Flow<List<CategoryRow>>

    @Insert fun insertEntry(e: EntryRow): Long

    @Update fun updateEntry(e: EntryRow)

    @Query("DELETE FROM entry WHERE id IN (:ids)")
    fun deleteEntries(ids: List<Long>)

    @Insert fun insertCategory(c: CategoryRow): Long

    @Query("DELETE FROM plan_row WHERE ym = :ym")
    fun deletePlan(ym: String)

    @Insert fun insertPlan(rows: List<PlanRowEntity>)

    @Transaction
    fun replacePlan(
        ym: String,
        rows: List<PlanRowEntity>,
    ) {
        deletePlan(ym)
        insertPlan(rows.map { it.copy(id = 0, ym = ym) })
    }

    @Query("SELECT COUNT(*) FROM entry")
    fun countEntries(): Int

    @Query(
        "SELECT EXISTS(SELECT 1 FROM entry WHERE date >= :from AND date < :toExclusive) OR " +
            "EXISTS(SELECT 1 FROM plan_row WHERE ym = :ym)",
    )
    fun hasMonth(
        from: LocalDate,
        toExclusive: LocalDate,
        ym: String,
    ): Boolean

    @Query("SELECT * FROM category_limit")
    fun limits(): List<CategoryLimitRow>

    @Query("SELECT * FROM category_limit")
    fun observeLimits(): Flow<List<CategoryLimitRow>>

    @Upsert fun upsertLimit(l: CategoryLimitRow)

    @Query("DELETE FROM category_limit WHERE category_id = :categoryId")
    fun deleteLimit(categoryId: Long)

    @Query("SELECT * FROM recurring ORDER BY day_of_month, id")
    fun recurring(): List<RecurringRow>

    @Query("SELECT * FROM recurring ORDER BY day_of_month, id")
    fun observeRecurring(): Flow<List<RecurringRow>>

    @Query("SELECT * FROM recurring WHERE id = :id")
    fun recurringById(id: Long): RecurringRow?

    @Insert fun insertRecurring(r: RecurringRow): Long

    @Update fun updateRecurring(r: RecurringRow)

    @Query("DELETE FROM recurring WHERE id = :id")
    fun deleteRecurring(id: Long): Int

    /** The main balance's carry (MainMoney): each kind's total of the records dated before [day]. */
    @Query("SELECT kind, SUM(amount) AS total FROM entry WHERE date < :day GROUP BY kind")
    fun totalsBefore(day: java.time.LocalDate): List<KindTotal>

    /** The main balance's month: the records dated from [day] on. */
    @Query("SELECT * FROM entry WHERE date >= :day ORDER BY date, id")
    fun entriesFrom(day: java.time.LocalDate): List<EntryRow>

    /** Any record change moves these totals, so the main balance card re-reads on it. */
    @Query("SELECT kind, SUM(amount) AS total FROM entry GROUP BY kind")
    fun observeKindTotals(): kotlinx.coroutines.flow.Flow<List<KindTotal>>

    @Query("SELECT COUNT(*) FROM entry WHERE created_at > :after")
    fun countSince(after: Long): Int

    @Query("SELECT * FROM saving_goal ORDER BY priority, created_at, id")
    fun goals(): List<SavingGoalRow>

    @Query("SELECT * FROM saving_goal ORDER BY priority, created_at, id")
    fun observeGoals(): Flow<List<SavingGoalRow>>

    @Insert fun insertGoal(g: SavingGoalRow): Long

    @Update fun updateGoal(g: SavingGoalRow)

    @Query("DELETE FROM saving_goal WHERE id = :id")
    fun deleteGoal(id: Long): Int
}
