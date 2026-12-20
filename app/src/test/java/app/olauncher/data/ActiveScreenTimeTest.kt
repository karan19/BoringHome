package app.olauncher.data

import app.olauncher.data.InactivityKind.*
import org.junit.Assert.assertEquals
import org.junit.Test

class ActiveScreenTimeTest {
    private fun activeScreenMillis(events: List<InactivityEvent>, start: Long, end: Long): Long {
        val stream = UsageTimeline(listOf(0L, start).distinct())
        events.forEach {
            stream.event(it.wallMillis, when (it.kind) {
                SCREEN_ON -> Signal.ON
                SCREEN_OFF -> Signal.OFF
                LOCKED -> Signal.LOCK
                UNLOCKED -> Signal.UNLOCK
                STARTUP, SHUTDOWN -> Signal.RESET
                NONESSENTIAL_USE -> return@forEach
            })
        }
        return stream.finish(end).lastOrNull()?.screenMillis ?: 0L
    }

    @Test fun midnightAndRepeatedSignalsDoNotDoubleCount() {
        val events = listOf(InactivityEvent(10, SCREEN_ON), InactivityEvent(15, UNLOCKED),
            InactivityEvent(22, UNLOCKED), InactivityEvent(26, SCREEN_OFF),
            InactivityEvent(28, LOCKED), InactivityEvent(30, SCREEN_ON))
        assertEquals(6L, activeScreenMillis(events, 20, 40))
    }

    @Test fun rebootAndLockEndUsageAndAnOpenIntervalCountsToNow() {
        val events = listOf(InactivityEvent(1, SCREEN_ON), InactivityEvent(2, UNLOCKED),
            InactivityEvent(9, SHUTDOWN), InactivityEvent(16, STARTUP),
            InactivityEvent(18, SCREEN_ON), InactivityEvent(23, UNLOCKED),
            InactivityEvent(26, LOCKED), InactivityEvent(29, UNLOCKED))
        assertEquals(11L, activeScreenMillis(events, 0, 30))
        assertEquals(0L, activeScreenMillis(emptyList(), 0, 30))
    }
}
