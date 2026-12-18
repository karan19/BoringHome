package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class DailyReviewTest {
    private val now = 1787348700000L
    private val start = dayStarts(now, 10)
    private fun day(n: Int, minutes: Int, partial: Boolean = false) = DailyUsage(start[n], minutes,
        mapOf("com.instagram.android" to minutes*60000L), partial = partial)

    @Test fun comparesYesterdayWithCompleteEarlierDaysOnly() {
        val review = dailyReview(listOf(day(0,99),day(1,40),day(2,20),day(3,100,true),
            day(8,10),day(9,90)),now)!!
        assertTrue(review.facts.contains("40 min (+25)"))
        assertTrue(review.facts.contains("15 unlocks (2 days)"))
        assertTrue(review.prompt.contains("used on 2 days"))
    }
    @Test fun skipsMissingYesterday() {
        assertNull(dailyReview(listOf(day(0,30),day(2,20)),now))
    }
    @Test fun partialDayHasNoTrend() {
        val facts = dailyReview(listOf(day(1,45,true),day(2,10)),now)!!.facts
        assertTrue(facts.contains("Partial records"))
        assertFalse(facts.contains("+35"))
    }
    @Test fun inputsStayNumericAndPrivate() {
        val data = day(1,25).copy(foregroundMillis=mapOf("private.user" to 1500000L),
            firstAfterUnlock=mapOf("secret" to 9))
        val review = dailyReview(listOf(data),now)!!
        assertFalse(review.prompt.contains("private.user"))
        assertFalse(review.prompt.contains("secret"))
        assertEquals(UNLOCKS,review.plan.metric)
        assertTrue(review.prompt.contains("calls"))
    }
    @Test fun successIsCachedUntilNextDayAndFailureHasCooldown() {
        assertFalse(reviewDue(start[0],start[0],0,now))
        assertTrue(reviewDue(start[0],start[1],0,now))
        assertFalse(reviewDue(start[0],start[0],now+100,now))
        assertTrue(reviewDue(start[0],start[0],now,now))
    }
}
