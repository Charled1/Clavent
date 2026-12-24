package dev.clavent.ui.futures

import dev.clavent.futures.JournalLine
import dev.clavent.futures.LearnedRule
import dev.clavent.futures.Lesson
import dev.clavent.futures.Position

/** Journal shows a note instead of a blank list until the first position, journal line or lesson (B.11c). */
fun journalEmpty(
    positions: List<Position>,
    journal: List<JournalLine>,
    lessons: List<Lesson>,
): Boolean = positions.isEmpty() && journal.isEmpty() && lessons.isEmpty()

/** Lessons shows a note instead of zero counters until a trade has closed or a lesson or rule exists. */
fun lessonsEmpty(
    lessons: List<Lesson>,
    rules: List<LearnedRule>,
    positions: List<Position>,
): Boolean = lessons.isEmpty() && rules.isEmpty() && positions.none { it.closedAt != null }

/** The running P&L line needs at least two points; fewer draws an empty box. */
fun showsProgress(points: List<Double>): Boolean = points.size >= 2
