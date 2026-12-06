package app.olauncher.data

import org.junit.Assert.assertEquals
import org.junit.Test

class FrictionScheduleTest {
    private val schedule = FrictionSchedule(officeEnabled = true)

    @Test fun eveningSpansMidnight() {
        assertEquals(Friction.EVENING, schedule.at(1200, null))
        assertEquals(Friction.EVENING, schedule.at(299, null))
        assertEquals(Friction.NONE, schedule.at(300, null))
    }
    @Test fun wakeWindowHasPriorityForExactlyAnHour() {
        assertEquals(Friction.MORNING, schedule.at(610, 59))
        assertEquals(Friction.OFFICE, schedule.at(611, 60))
        assertEquals(Friction.NONE, schedule.at(1020, null))
    }
}
