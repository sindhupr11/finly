package dev.finnly.engine

import java.time.LocalDateTime
import java.time.LocalTime

/** What to do when the reminder is checked: whether to show it now, and when the next one is. */
data class Plan(val show: Boolean, val next: LocalDateTime)

/**
 * Safe to run any number of times: a reminder shows once, then moves to the next day.
 * If the phone was off at the time, it still shows that evening, but not on a later day.
 */
fun planReminder(planned: LocalDateTime?, time: LocalTime, now: LocalDateTime): Plan {
    val today = now.toLocalDate().atTime(time)
    val next = if (today > now) today else today.plusDays(1)
    if (planned == null || planned > next) return Plan(false, next) // first time, or the clock was moved back
    if (planned > now) return Plan(false, planned)
    return Plan(planned.toLocalDate() == now.toLocalDate(), next)
}
