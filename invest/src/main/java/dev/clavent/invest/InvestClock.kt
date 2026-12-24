package dev.clavent.invest

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Duration
import java.time.LocalDateTime

/** How long until just after the next midnight (one second past, so "today" has surely changed). */
fun millisToNextDay(now: LocalDateTime): Long = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toMillis() + 1_000L

/** Emits once after every midnight, so open screens redraw stale flags and notes hidden "until tomorrow". */
fun midnightTicks(now: () -> LocalDateTime = LocalDateTime::now): Flow<Unit> =
    flow {
        while (true) {
            delay(millisToNextDay(now()))
            emit(Unit)
        }
    }
