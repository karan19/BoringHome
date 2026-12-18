package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class TipMemoryTest {
    private val dates = dayStarts(1787348700000L, 33)
    private val tips = tactics.getValue("Instagram")
    private fun plan(index: Int, tip: String = tips.first(), tried: Boolean? = true) =
        CoachPlan(dates[index],"Instagram",10,tip,tried)
    private fun usage(index: Int, mins: Int, opens: Int) =
        DailyUsage(dates[index],opens,mapOf("com.instagram.android" to mins*60000L))

    @Test fun previousThirtyDatesExcludeToday() {
        assertEquals(dates.subList(1,31),memoryDays(dates.first()))
    }
    @Test fun bothMetricsMatterAndIncompleteHistoryIsNeutral() {
        val prior = usage(2,15,20)
        fun result(d: DailyUsage) = grade(plan(1),listOf(d,prior))
        assertEquals(Outcome.HELPED,result(usage(1,9,20)))
        assertEquals(Outcome.MIXED,result(usage(1,8,23)))
        assertEquals(Outcome.MISSED,result(usage(1,16,21)))
        assertEquals(Outcome.UNKNOWN,result(usage(1,9,10).copy(partial=true)))
        assertEquals(Outcome.UNKNOWN,grade(plan(1),listOf(usage(1,2,2))))
    }
    @Test fun skipsAndUnconfirmedNeverTrainAndHelpfulTipRanksFirst() {
        val records = listOf(TipRecord(plan(1,tips[1]),Outcome.MIXED),
            TipRecord(plan(2),Outcome.HELPED),TipRecord(plan(3,tips[2],false),Outcome.HELPED),
            TipRecord(plan(4,tips[2],null),Outcome.HELPED))
        assertEquals(listOf(tips.first()),chooseTips("Instagram",records).options)
    }
    @Test fun missesRetireEvenWhenAllOptionsHaveBeenTried() {
        val failed = tips.flatMap { tip -> listOf(1,2).map { TipRecord(plan(it,tip),Outcome.MISSED) } }
        val choices = chooseTips("Instagram",failed)
        assertEquals(SCREEN,choices.metric)
        assertTrue(choices.options.none { it in tips })
        assertNull(choices.parse("0"))
        assertNull(choices.parse("99"))
        assertNull(choices.parse(tips[0]))
        assertEquals(choices.options.first(),choices.parse("1"))
    }
    @Test fun allRetiredMeansNoRecycling() {
        val records = (tactics.getValue(SCREEN) + tactics.getValue(UNLOCKS)).flatMapIndexed { i, tip ->
            (1..2).map { TipRecord(plan(i*2+it,tip),Outcome.MISSED) }
        }
        assertTrue(chooseTips(SCREEN,records).options.isEmpty())
    }
    @Test fun recentSuccessDoesNotEraseTwoEarlierMissesFromScore() {
        val records = listOf(TipRecord(plan(1,tips[1]),Outcome.UNKNOWN),TipRecord(plan(2),Outcome.HELPED),
            TipRecord(plan(3),Outcome.MISSED),TipRecord(plan(4),Outcome.MISSED))
        assertTrue(chooseTips("Instagram",records).options.contains(tips.first()).not())
    }
}
