package app.olauncher.data

import app.olauncher.data.InactivityKind.*
import org.junit.Assert.*
import org.junit.Test

class StreakRangeTest {
    private val start = dayStarts(1800000000000,0).first() + (8*60+15)*MONK_MINUTE
    private fun time(min: Int) = start + min * MONK_MINUTE
    private fun event(min: Int, kind: InactivityKind) = InactivityEvent(time(min),kind)
    private val session = FocusSession().resume(start,0,1,false,true)
    private val ranges = mutableListOf<StreakRange>()
    private fun FocusSession.replay(min: Int,vararg events: InactivityEvent) =
        reconcileRanges(events.toList(),time(min),min*MONK_MINUTE,1,true,true,true) { from,to ->
            ranges.add(StreakRange(from,to))
        }

    @Test fun essentialPauseIncludesElapsedGapButKeepsOriginalStart() {
        val saved = session.replay(20,event(20,SCREEN_ON))
        assertEquals(start,saved.blockStart)
        saved.replay(110,event(21,UNLOCKED),event(30,SCREEN_OFF),event(30,LOCKED),event(110,SCREEN_ON))
        assertEquals(listOf(StreakRange(start,time(60)),StreakRange(time(60),time(110))),ranges)
    }

    @Test fun wakeAtExactBoundaryStartsNextSpanOnlyAfterRelocking() {
        val first = session.replay(50,event(50,SCREEN_ON))
        assertNull(first.blockStart)
        first.replay(120,event(70,SCREEN_OFF),event(120,SCREEN_ON))
        assertEquals(time(70),ranges.last().start)
    }

    @Test fun scoredUseDiscardsEarlierStart() {
        session.replay(90,event(20,SCREEN_ON),event(20,UNLOCKED),event(21,NONESSENTIAL_USE),
            event(40,SCREEN_OFF),event(40,LOCKED),event(90,SCREEN_ON))
        assertEquals(listOf(StreakRange(time(40),time(90))),ranges)
    }

    @Test fun olderStartsNeedRecordedIntervals() {
        val events = listOf(event(0,SCREEN_OFF),event(0,LOCKED),event(20,SCREEN_ON),
            event(20,UNLOCKED),event(30,SCREEN_OFF),event(30,LOCKED),event(60,SCREEN_ON))
        assertEquals(start,estimateStart(events,time(60)))
        assertNull(estimateStart(events.drop(1),time(60)))
        val clock = java.text.SimpleDateFormat("HH:mm",java.util.Locale.US)
        assertEquals("≈ 08:15 – 09:15",StreakRange(start,time(60),true).label(clock))
        assertEquals("Ended 09:15",StreakRange(null,time(60)).label(clock))
    }

    @Test fun aiUsesLocalRangesAndOnlyCountedUnlockTimes() {
        val today = DailyUsage(start,1,emptyMap(),unlockEvents=listOf(UnlockEvent(time(5)),
            UnlockEvent(time(60),countedApp="private.package")))
        val stats = BehaviorStats(listOf(today),0,emptyList(),listOf(StreakRange(start,time(50))))
        for (prompt in listOf(stats.feedback,UsageDigest(stats).prompt(emptyList(),0))) {
            assertTrue(prompt.contains("08:15 – 09:05"))
            assertTrue(prompt.contains("09:15"))
            assertFalse(prompt.contains("08:20"))
            assertFalse(prompt.contains("private.package"))
        }
    }
}
