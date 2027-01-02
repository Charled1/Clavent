package dev.clavent.ui.memory

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyText
import dev.clavent.memory.Lesson
import dev.clavent.memory.LessonKind
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordSentence

/** The most recent notes shown before the rest is asked for. */
private const val SHOWN_FIRST = 5

/** What the agent took from its own failures (ADR-0083): what went wrong, what worked instead, how often. */
@Composable
internal fun LessonLines(
    ui: MemoryUi,
    acts: MemoryActs,
) {
    val n = ui.lessons.size
    val title = if (n == 0) stringResource(R.string.about_lessons_none) else pluralStringResource(R.plurals.about_lessons, n, n)
    OpensHere(title, stringResource(R.string.about_lessons_desc), "memory-lessons") {
        val word = SentenceWord(stringResource(if (ui.lessonsOn) R.string.lessons_noting else R.string.lessons_noting_not)) { acts.lessonsOn(!ui.lessonsOn) }
        WordSentence(stringResource(R.string.lessons_say), listOf(word), MaterialTheme.typography.bodyLarge.copy(lineHeight = SAY_LINE))
        var all by rememberSaveable { mutableStateOf(false) }
        (if (all) ui.lessons else ui.lessons.take(SHOWN_FIRST)).forEach { LessonLine(it, ui) { acts.forgetLesson(it) } }
        if (n > 0) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (n > SHOWN_FIRST && !all) MoneyGo(pluralStringResource(R.plurals.lessons_show_all, n - SHOWN_FIRST, n - SHOWN_FIRST), Modifier) { all = true }
                Spacer(Modifier.weight(1f))
                MoneyGo(stringResource(R.string.lessons_forget_all), Modifier, color = Cp.colors.error, onClick = acts.forgetLessons)
            }
        }
    }
}

@Composable
private fun LessonLine(
    lesson: Lesson,
    ui: MemoryUi,
    onForget: () -> Unit,
) {
    val c = Cp.colors
    val small = MaterialTheme.typography.bodySmall
    Row(Modifier.fillMaxWidth().padding(top = Space.md)) {
        Column(Modifier.weight(1f)) {
            Text(lessonTitle(lesson, ui.appName), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            lessonAnswer(lesson)?.let { MoneyText(it) }
            if (lesson.error.isNotBlank() && lesson.kind != LessonKind.BLOCKED && lesson.kind != LessonKind.COMMAND) {
                Text(lesson.error, style = small, color = c.labelTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(pluralStringResource(R.plurals.lesson_seen, lesson.count, lesson.count, ui.clock.day(lesson.lastAt)), style = small, color = c.labelTertiary)
        }
        MoneyGo(stringResource(R.string.learning_forget), color = c.labelTertiary, onClick = onForget)
    }
}

@Composable
private fun lessonTitle(
    lesson: Lesson,
    placeName: (String) -> String,
): String =
    when (lesson.kind) {
        LessonKind.PLACE, LessonKind.TOLD ->
            if (lesson.where.isBlank()) {
                stringResource(R.string.lesson_place_unknown, lesson.tool)
            } else {
                stringResource(R.string.lesson_place, lesson.tool, placeName(lesson.where))
            }
        LessonKind.ARGS -> stringResource(R.string.lesson_args, lesson.tool)
        LessonKind.COMMAND -> stringResource(R.string.lesson_command, lesson.where)
        LessonKind.TOOL -> stringResource(R.string.lesson_tool, lesson.tool)
        LessonKind.METHOD -> stringResource(R.string.lesson_method, lesson.tool, lesson.wins, lesson.count)
        LessonKind.BLOCKED -> stringResource(R.string.lesson_blocked)
    }

/** The useful half of the note: what worked, the agent's own words, or that nothing has worked yet. */
@Composable
private fun lessonAnswer(lesson: Lesson): String? =
    when {
        lesson.kind == LessonKind.BLOCKED -> lesson.error
        lesson.say.isNotBlank() -> stringResource(R.string.lesson_note, lesson.say)
        lesson.worked.isNotBlank() -> stringResource(R.string.lesson_worked, lesson.worked)
        lesson.workedWith.isNotEmpty() -> stringResource(R.string.lesson_worked_with, lesson.workedWith.joinToString())
        lesson.kind == LessonKind.PLACE -> stringResource(R.string.lesson_nothing_worked)
        else -> null
    }
