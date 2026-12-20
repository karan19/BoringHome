package app.olauncher.data

import app.olauncher.data.InactivityKind.*
import java.util.Calendar
import org.junit.Assert.*
import org.junit.Test

class TodayStatsTest {
    private val goal = 50 * 60_000L
    private val midnight = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.JUNE, 6)
    }.timeInMillis
    private val start = midnight - goal
    private val session = FocusSession().resume(start, 0, 1, false, true)
    private val credits = mutableListOf<Long>()
    private fun event(offset: Long, kind: InactivityKind) = InactivityEvent(start + offset, kind)

    private fun FocusSession.advance(end: Long, vararg events: InactivityEvent, lockedNow: Boolean = true) =
        reconcile(events.toList(), start + end, end, 1, true, true, lockedNow) { credits.add(it) }

    @Test fun eachFullBlockCountsOnceAcrossRepeatedWakes() {
        val awake = session.advance(2 * goal, event(2 * goal, SCREEN_ON))
        awake.advance(3 * goal, event(2 * goal, SCREEN_ON), event(2 * goal + 1000, SCREEN_OFF),
            event(3 * goal, SCREEN_ON), event(3 * goal, UNLOCKED), lockedNow = false)
        assertEquals(listOf(midnight, midnight + goal), credits)
    }

    @Test fun nonessentialUseSeparatesBreaksAndShortBreakDoesNotCount() {
        session.advance(3 * goal, event(goal, SCREEN_ON), event(goal, UNLOCKED),
            event(goal + 1, NONESSENTIAL_USE),
            event(goal + 10, SCREEN_OFF), event(goal + 10, LOCKED),
            event(2 * goal, SCREEN_ON), event(2 * goal, UNLOCKED),
            event(2 * goal, NONESSENTIAL_USE),
            event(2 * goal, SCREEN_OFF), event(2 * goal, LOCKED), event(3 * goal, SCREEN_ON))
        assertEquals(listOf(midnight, midnight + 2 * goal), credits)
    }

    @Test fun essentialVisitsCarryRemaindersAndNeverDuplicateACompletedBlock() {
        session.advance(3 * goal, event(goal, SCREEN_ON), event(goal, UNLOCKED),
            event(goal + 10, SCREEN_OFF), event(goal + 10, LOCKED),
            event(2 * goal, SCREEN_ON), event(2 * goal, UNLOCKED),
            event(2 * goal, SCREEN_OFF), event(2 * goal, LOCKED), event(3 * goal, SCREEN_ON))
        assertEquals(listOf(midnight, midnight + goal + 10), credits)
    }

    @Test fun keptMinutesAndScreenOffTimeCombineWithoutIncludingGlance() {
        val glance = session.copy(earnedMillis = goal - 2000).advance(1000, event(1000, SCREEN_ON))
        assertTrue(credits.isEmpty())
        glance.advance(6000, event(5000, SCREEN_OFF), event(6000, SCREEN_ON))
        assertEquals(listOf(start + 6000), credits)
    }

    @Test fun localMorningIncludesSevenAndExcludesElevenAtNight() {
        val morning = midnight + 7 * 3_600_000L
        val night = midnight + 23 * 3_600_000L
        val times = listOf(midnight - 1, midnight, morning - 1, morning, morning, night - 1, night)
        assertEquals(setOf(morning, night - 1), todayCompletions(times, night + 1))
        assertEquals(setOf(morning), todayCompletions(times, morning))
        assertTrue(todayCompletions(times, morning - 1).isEmpty())
        assertTrue(todayCompletions(times, midnight + 26 * 3_600_000L).isEmpty())
    }

    @Test fun overnightProgressContinuesAcrossMorning() {
        val awake = session.advance(12 * goal, event(12 * goal, SCREEN_ON))
        assertEquals(12, credits.size)
        assertEquals(12 * goal, awake.earnedMillis)
        assertEquals(setOf(midnight + 9 * goal, midnight + 10 * goal, midnight + 11 * goal),
            todayCompletions(credits, start + 12 * goal))
    }

    @Test fun eachPassRecolorsOneSquarePerMinuteAndKeepsCompletedBlocks() {
        for (pass in 1..5) {
            val full = FocusGrid(pass * goal)
            assertEquals(50, full.currentMinute)
            for (index in 0..49) assertEquals(minOf(pass, 4), full.shadeAt(index))
            val next = FocusGrid(pass * goal + 60_000)
            assertEquals(1, next.currentMinute)
            val newest = (0..49).single { next.labelAt(it) == 1 }
            assertEquals(minOf(pass + 1, 4), next.shadeAt(newest))
            assertEquals(minOf(pass, 4), next.shadeAt(49))
            assertFalse(FocusSession.shouldWarn(pass * goal))
            assertFalse(FocusSession.shouldWarn(pass * goal + 179_999))
            assertTrue(FocusSession.shouldWarn(pass * goal + 180_000))
        }
    }

    @Test fun shuffledPassesAreStableAndRepaintEveryPositionOnce() {
        val orders = mutableSetOf<List<Int>>()
        for (pass in 0..3) {
            val order = (1..50).map { minute ->
                val time = pass * goal + minute * 60_000L
                val grid = FocusGrid(time, 9876)
                val restored = FocusGrid(time + 59_999, 9876)
                val latest = (0..49).single { grid.labelAt(it) == minute }
                assertEquals(minute, restored.labelAt(latest))
                assertEquals(50, grid.labelAt(49))
                assertEquals(minute, (0..49).count { grid.shadeAt(it) == pass + 1 })
                assertEquals(pass + 1, grid.shadeAt(latest))
                latest
            }
            assertEquals((0..49).toSet(), order.toSet())
            assertEquals(49, order.last())
            assertTrue(orders.add(order))
        }
    }

    @Test fun unlockWarningDeepensTo15AndStaysRed() {
        assertEquals(15, ScreenTimeGoal.UNLOCKS)
        fun heat(n: Int) = ScreenTimeGoal.heat(n, ScreenTimeGoal.UNLOCKS)
        assertEquals(0f, heat(0))
        assertTrue(heat(10) < heat(14))
        assertTrue(heat(14) < heat(15))
        assertEquals(1f, heat(15))
        assertEquals(1f, heat(16))
    }

    @Test fun warningDeepensTo30AndBurnsAfterward() {
        assertEquals(0f, ScreenTimeGoal.heat(0))
        assertTrue(ScreenTimeGoal.heat(15) < ScreenTimeGoal.heat(29))
        assertEquals(1f, ScreenTimeGoal.heat(30))
        assertFalse(ScreenTimeGoal.burning(30))
        assertTrue(ScreenTimeGoal.burning(31))
        assertEquals(1f, ScreenTimeGoal.heat(1200))
    }
}
