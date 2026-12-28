package dev.finnly.engine

import kotlin.test.*

class MeterTest {
    @Test fun changesColourOnlyAboveEachMark() {
        val limit = 2000000L // 20,000.00
        for ((spent, level) in mapOf(0L to Level.OK, 1500000L to Level.OK, 1500001L to Level.YELLOW, 1900000L to Level.YELLOW, 1900001L to Level.RED, 2000000L to Level.RED, 2000001L to Level.OVER))
            assertEquals(level, Meter(spent, limit).level, "$spent")
    }
    @Test fun showsWhatIsLeft() {
        assertEquals(76L, Meter(1520000, 2000000).percent); assertEquals(480000L, Meter(1520000, 2000000).left)
        assertEquals(-5000L, Meter(2005000, 2000000).left); assertEquals(1f, Meter(4000000, 2000000).fraction)
        assertEquals(Level.OVER, Meter(Long.MAX_VALUE, Long.MAX_VALUE - 1).level)
    }
}
