package dev.clavent.assistant

/** Part of the day, for the chat's greeting. */
enum class DayPart { MORNING, AFTERNOON, EVENING, NIGHT }

/** 05–11 morning, 12–17 afternoon, 18–21 evening, 22–04 night. */
fun dayPart(hour: Int): DayPart =
    when (hour) {
        in 5..11 -> DayPart.MORNING
        in 12..17 -> DayPart.AFTERNOON
        in 18..21 -> DayPart.EVENING
        else -> DayPart.NIGHT
    }
