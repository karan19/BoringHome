package app.olauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeReorderTest {
    @Test fun movingDownShiftsInterveningApps() {
        assertEquals(listOf("B", "C", "A", null), listOf("A", "B", "C", null).moved(0, 2))
    }

    @Test fun emptySlotsAndDuplicateAppsSurviveRoundTrip() {
        val slots = listOf("A", null, "A", "B", null, null, null, null)
        val last = slots.moved(0, 7)
        assertEquals(listOf(null, "A", "B", null, null, null, null, "A"), last)
        assertEquals(slots, last.moved(7, 0))
        assertEquals(slots, slots.moved(3, 3))
    }
}
