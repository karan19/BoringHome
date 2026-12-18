package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class TipCheckTest {
    private val minute = 60000L
    private val start = 100 * minute
    private val first = start + minute
    private val tomorrow = start + 1440 * minute

    @Test fun onlyForegroundInsideWindowCountsAcrossBothInstagramVersions() {
        fun check(extra: Long): Boolean? {
            val c = TipCheck(checkRules.getValue("Instagram")[0],first)
            c.credit(start,first + 2*minute,"com.instagram.android")
            c.credit(first,c.end,"com.whatsapp")
            c.credit(c.end - 3*minute - extra,c.end + minute,"com.instagram.lite")
            return c.result(tomorrow,false)
        }
        assertEquals(true,check(0))
        assertEquals(false,check(1))
    }

    @Test fun unlockEventsAreDeduplicatedAndEndIsExclusive() {
        val check = TipCheck(checkRules.getValue(UNLOCKS)[0],first)
        val replay = UsageTimeline(listOf(0L,start,tomorrow),checks=mapOf(start to check))
        replay.event(10,Signal.ON)
        replay.event(start,Signal.UNLOCK)
        for (t in listOf(first,first+minute,check.end)) {
            replay.event(t-1,Signal.LOCK)
            replay.event(t,Signal.UNLOCK)
            replay.event(t+1,Signal.UNLOCK)
        }
        val day = replay.finish(tomorrow+minute).first { it.start == start }
        assertEquals(4,day.unlocks)
        assertEquals(true,day.tipMatched)
    }

    @Test fun lockedIntervalDoesNotCountAsActiveScreen() {
        val check = TipCheck(checkRules.getValue(SCREEN)[0],first)
        val replay = UsageTimeline(listOf(0L,start,tomorrow),checks=mapOf(start to check))
        replay.event(1,Signal.ON)
        replay.event(start,Signal.UNLOCK)
        replay.event(first+10*minute,Signal.LOCK)
        assertEquals(true,replay.finish(tomorrow).first { it.start==start }.tipMatched)
    }

    @Test fun partialInterruptedAndUnfinishedAreUnknown() {
        val c = TipCheck(checkRules.getValue(UNLOCKS)[1],first)
        assertNull(c.result(c.end-1,false))
        assertNull(c.result(tomorrow,true))
        c.signal(first+1,Signal.UNLOCK)
        assertEquals(false,c.result(tomorrow,false))
        c.signal(first+2,Signal.RESET)
        assertNull(c.result(tomorrow,false))
    }

    @Test fun automaticMatchInformsLearningWithoutLogAndNonmatchesRetire() {
        val tips = tactics.getValue(SCREEN)
        fun record(i: Int, match: Boolean) = TipRecord(CoachPlan(start-i,SCREEN,60,tips[0],matched=match),Outcome.HELPED)
        val other = TipRecord(CoachPlan(start,SCREEN,60,tips[1]),Outcome.UNKNOWN)
        assertEquals(listOf(tips.first()),chooseTips(SCREEN,listOf(other,record(1,true))).options)
        assertFalse(chooseTips(SCREEN,listOf(other,record(1,false),record(2,false))).options.contains(tips.first()))
    }

    @Test fun lateReviewsDoNotIssueOvernightChecks() {
        assertTrue(chooseTips(UNLOCKS, emptyList(),29).options.isEmpty())
        assertEquals(listOf(tactics.getValue(UNLOCKS)[1]),chooseTips(UNLOCKS, emptyList(),30).options)
    }

    @Test fun oldFreeTextIsNotGraded() {
        assertNull(ruleFor(CoachPlan(start,SCREEN,60,"Use your watch.")))
    }
}
