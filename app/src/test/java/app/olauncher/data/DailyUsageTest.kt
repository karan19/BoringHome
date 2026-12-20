package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class DailyUsageTest {
    @Test fun resetKeepsPreviousDaysAndCountsOnlyNewActivityAcrossMidnight() {
        val stream = UsageTimeline(listOf(0L, 100L, 200L), mapOf(100L to 150L))
        stream.event(0, Signal.ON)
        stream.event(1, Signal.UNLOCK)
        stream.event(2, Signal.RESUME,"work")
        stream.event(110, Signal.LOCK)
        stream.event(120, Signal.UNLOCK)
        stream.event(170, Signal.LOCK)
        stream.event(180, Signal.UNLOCK)
        stream.event(180, Signal.RESUME, "work")
        val days = stream.finish(210)
        assertEquals(99L, days[0].screenMillis)
        assertEquals(1, days[0].unlocks)
        assertEquals(40L, days[1].screenMillis)
        assertEquals(1, days[1].unlocks)
        assertEquals(mapOf("work" to 1), days[1].firstAfterUnlock)
        assertTrue(days[1].partial)
        assertEquals(10L, days[2].screenMillis)
        assertFalse(days[2].partial)
    }

    @Test fun resetWhileLockedSurvivesReplayWithoutRevivingEarlierUsage() {
        val stream = UsageTimeline(listOf(0L), mapOf(0L to 50L))
        stream.event(1,Signal.ON)
        stream.event(2,Signal.UNLOCK)
        stream.event(3,Signal.RESUME,"work")
        stream.event(30,Signal.OFF)
        val day = stream.finish(90).single()
        assertEquals(0, day.unlocks)
        assertEquals(0L, day.screenMillis)
        assertTrue(day.firstAfterUnlock.isEmpty())
        assertTrue(day.foregroundMillis.isEmpty())
    }

    @Test fun allDurationsIncludingSubSecondVisits() {
        val day = DailyUsage(0, 0, mapOf("short" to 400L, "exact" to 600000L, "long" to 5400000L, "zero" to 0L))
        assertEquals(listOf("long","exact","short"), day.ranked())
        assertEquals("<1s", usageDuration(400))
        assertEquals("32s", usageDuration(32000))
        assertEquals(0, day.minutes("unused"))
    }
    @Test fun noOverlapAndFirstRealAppOnlyOncePerUnlock() {
        val stream = UsageTimeline(listOf(0L,100L))
        stream.event(0,Signal.ON)
        stream.event(1,Signal.UNLOCK)
        stream.event(2,Signal.RESUME,HOME)
        stream.event(4,Signal.RESUME,"a")
        stream.event(6,Signal.RESUME,"b")
        stream.event(8,Signal.PAUSE,"b")
        stream.event(110,Signal.OFF)
        val days = stream.finish(120)
        assertEquals(99L, days.first().screenMillis)
        assertEquals(10L, days.last().screenMillis)
        assertEquals(mapOf("a" to 1), combineDays(days).firstAfterUnlock)
        assertEquals(109L, combineDays(days).screenMillis)
        assertEquals(1L, days.first().foregroundMillis[OTHER])
        assertEquals(2L, days.first().foregroundMillis["b"])
    }
    @Test fun missingDatesAreNotSubstitutedAndTodayIsSeparate() {
        val starts = dayStarts(System.currentTimeMillis(), 31)
        val days = listOf(0,2,7,8,30,31).map { DailyUsage(starts[it], 1, emptyMap()) }
        assertEquals(1, selectDays(days, 0).size)
        assertTrue(selectDays(days, 1).isEmpty())
        assertEquals(2, selectDays(days, 7).size)
        assertEquals(4, selectDays(days, 30).size)
    }
    @Test fun noInventedHistoryBeforeFirstEvent() {
        val stream = UsageTimeline(listOf(0L,10L,20L))
        stream.event(12,Signal.ON)
        val days = stream.finish(25)
        assertEquals(2, days.size)
        assertTrue(days.first().partial)
        assertFalse(days.last().partial)
    }
}
