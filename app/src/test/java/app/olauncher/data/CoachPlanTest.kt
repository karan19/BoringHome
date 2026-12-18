package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class CoachPlanTest {
    private val now = 1787348700000L
    private val dates = dayStarts(now, 4)
    private val previous = CoachPlan(dates[1], "Instagram", 10, "Check Instagram after lunch.")
    private fun day(n: Int, minutes: Int, unlocks: Int) = DailyUsage(dates[n], unlocks,
        mapOf("com.instagram.android" to minutes * 60000L))
    private val baseline = day(2, 25, 30)

    @Test fun metAndBothLowerRetainsGoal() {
        val report = dailyReview(listOf(day(1,8,21),baseline),now,previous)!!
        assertTrue(report.facts.contains("Target met"))
        assertTrue(report.facts.contains("down 17 min · unlocks down 9"))
        assertTrue(report.prompt.contains(previous.tip))
        assertEquals(10,report.plan.limit)
        assertEquals(dates[0],report.plan.day)
    }

    @Test fun metButUnlocksRoseChangesFocus() {
        val report = dailyReview(listOf(day(1,9,35),baseline),now,previous)!!
        assertEquals(UNLOCKS,report.plan.metric)
        assertEquals(28,report.plan.limit)
        assertTrue(report.facts.contains("unlocks up 5"))
    }

    @Test fun missOffersSmallerStepEvenIfScreenTimeImproved() {
        val report = dailyReview(listOf(day(1,16,21),baseline),now,previous)!!
        assertTrue(report.facts.contains("Target missed"))
        assertEquals(13,report.plan.limit)
        assertTrue(report.prompt.contains("different tactic"))
    }

    @Test fun skippedTipDoesNotGetCreditForMeetingTheTarget() {
        val report = dailyReview(listOf(day(1,8,21),baseline),now,previous.copy(tried=false))!!
        assertTrue(report.facts.contains("marked this as skipped"))
        assertTrue(report.facts.contains("Target met"))
        assertTrue(report.prompt.contains("Do not credit"))
    }

    @Test fun triedIsDistinctFromMeetingTarget() {
        val report = dailyReview(listOf(day(1,18,25),baseline),now,previous.copy(tried=true))!!
        assertTrue(report.facts.contains("marked this as tried"))
        assertTrue(report.facts.contains("Target missed"))
    }

    @Test fun exactSecondsAndCombinedInstagramUsage() {
        val d = day(1,10,20)
        assertEquals(true,previous.achieved(d))
        assertEquals(false,previous.achieved(d.copy(foregroundMillis=d.foregroundMillis + ("com.instagram.lite" to 1L))))
    }

    @Test fun partialOrSkippedDaysNeverLookSuccessful() {
        val partial = dailyReview(listOf(day(1,2,1).copy(partial=true),baseline),now,previous)!!
        assertTrue(partial.facts.contains("impact unknown"))
        assertFalse(partial.facts.contains("Target met"))
        val skipped = dailyReview(listOf(day(1,2,1),baseline),now,previous.copy(day=dates[2]))!!
        assertFalse(skipped.prompt.contains(previous.tip))
    }

    @Test fun noBaselineStillGradesTargetWithoutInferringImprovement() {
        val report = dailyReview(listOf(day(1,9,35)),now,previous)!!
        assertTrue(report.facts.contains("Target met"))
        assertTrue(report.facts.contains("No earlier complete days"))
    }
}
