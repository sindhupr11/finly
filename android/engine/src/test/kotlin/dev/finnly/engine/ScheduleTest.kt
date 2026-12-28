package dev.finnly.engine

import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.test.*

class ScheduleTest {
    private val nine = LocalTime.of(21, 0)
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)

    @Test fun firstTimeOnlySchedules() {
        assertEquals(Plan(false, at(28, 21)), planReminder(null, nine, at(28, 10))); assertEquals(Plan(false, at(29, 21)), planReminder(null, nine, at(28, 22)))
        assertEquals(Plan(false, at(29, 21)), planReminder(null, nine, at(28, 21)))
    }
    @Test fun showsOnceThenWaitsForTomorrow() {
        val first = planReminder(at(28, 21), nine, at(28, 21)); assertEquals(Plan(true, at(29, 21)), first)
        assertEquals(Plan(false, at(29, 21)), planReminder(first.next, nine, at(28, 21)))
    }
    @Test fun checkingEarlyChangesNothing() = assertEquals(Plan(false, at(28, 21)), planReminder(at(28, 21), nine, at(28, 20, 59)))
    @Test fun phoneWasOff() {
        assertEquals(Plan(true, at(29, 21)), planReminder(at(28, 21), nine, at(28, 23))) // same evening
        assertEquals(Plan(false, at(29, 21)), planReminder(at(28, 21), nine, at(29, 8))) // next morning
    }
    @Test fun clockMovedBack() = assertEquals(Plan(false, at(20, 21)), planReminder(at(28, 21), nine, at(20, 9)))
}
