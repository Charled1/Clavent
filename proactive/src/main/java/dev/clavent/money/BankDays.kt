package dev.clavent.money

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay

/** Days a fund can be bought or sold. The national days are fixed by date; the moving ones are [extra], kept by the agent. */
class BankDays(
    private val extra: Collection<LocalDate> = emptyList(),
) {
    fun open(day: LocalDate): Boolean =
        day.dayOfWeek != DayOfWeek.SATURDAY && day.dayOfWeek != DayOfWeek.SUNDAY && MonthDay.from(day) !in FIXED && day !in extra

    /** [day] itself, or the last open day before it. */
    fun before(day: LocalDate): LocalDate = generateSequence(day) { it.minusDays(1) }.first(::open)

    fun after(day: LocalDate): LocalDate = generateSequence(day) { it.plusDays(1) }.first(::open)

    private companion object {
        val FIXED =
            setOf(
                MonthDay.of(1, 1),
                MonthDay.of(4, 23),
                MonthDay.of(5, 1),
                MonthDay.of(5, 19),
                MonthDay.of(7, 15),
                MonthDay.of(8, 30),
                MonthDay.of(10, 29),
            )
    }
}
