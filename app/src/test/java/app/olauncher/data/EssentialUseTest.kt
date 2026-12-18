package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class EssentialUseTest {
    private val minute = 60000L
    private val excluded = excludedFromScore("dialer",setOf("maps","ride",SharedQuota.PACKAGE))
    private fun stream(check: TipCheck? = null) = UsageTimeline(listOf(0L), checks=if (check==null) emptyMap() else mapOf(0L to check),excluded=excluded).apply {
        event(0,Signal.ON)
        event(0,Signal.UNLOCK)
        event(0,Signal.RESUME,HOME)
    }

    @Test fun essentialOnlyIsFreeEvenForLongCalls() {
        val s = stream()
        s.event(minute,Signal.RESUME,"dialer")
        s.event(91*minute,Signal.RESUME,TrialApps.WHATSAPP)
        s.event(94*minute,Signal.RESUME,"maps")
        s.event(96*minute,Signal.RESUME,"com.sec.android.app.camera")
        val d = s.finish(100*minute).single()
        assertEquals(0L,d.screenMillis)
        assertEquals(0,d.unlocks)
        assertEquals(1,d.rawUnlocks)
        assertEquals(100*minute,d.rawMillis)
        assertEquals(90,d.minutes("dialer"))
    }

    @Test fun switchingToEntertainmentCountsOnlyItsTimeAndOneUnlock() {
        val s = stream()
        s.event(minute,Signal.RESUME,TrialApps.WHATSAPP)
        s.event(10*minute,Signal.RESUME,SharedQuota.PACKAGE)
        s.event(12*minute,Signal.RESUME,"ride")
        s.event(15*minute,Signal.RESUME,SharedQuota.YOUTUBE)
        s.event(18*minute,Signal.RESUME,HOME)
        val d = s.finish(20*minute).single()
        assertEquals(5,d.screenMinutes)
        assertEquals(1,d.unlocks)
        assertEquals(mapOf(SharedQuota.PACKAGE to 1),d.firstAfterUnlock)
        assertEquals(20*minute,d.rawMillis)
    }

    @Test fun secondSessionAndChecksUseSameDefinition() {
        val check = TipCheck(CheckRule("one",UNLOCKS,60,1),0)
        val s = stream(check)
        s.event(minute,Signal.RESUME,"maps")
        s.event(10*minute,Signal.LOCK)
        s.event(20*minute,Signal.UNLOCK)
        s.event(21*minute,Signal.RESUME,"browser")
        s.event(22*minute,Signal.UNLOCK)
        val d = s.finish(60*minute).single()
        assertEquals(true,d.tipMatched)
        assertEquals(1,d.unlocks)
        assertEquals(2,d.rawUnlocks)
        assertEquals(39,d.screenMinutes)
    }

    @Test fun essentialsCannotFailScreenCheck() {
        val s = stream(TipCheck(CheckRule("zero",SCREEN,30,0),0))
        s.event(minute,Signal.RESUME,"ride")
        assertEquals(true,s.finish(31*minute).single().tipMatched)
    }

    @Test fun slotExceptionsAndPermanentExemptions() {
        assertTrue(TrialApps.WHATSAPP in excluded)
        assertTrue("maps" in excluded)
        assertFalse("maps" in excludedFromScore(null))
        assertTrue(excludedFromScore(null,entertainment).intersect(entertainment).isEmpty())
        assertFalse(TrialApps.NEXUS_NOTE in excludedFromScore(null))
    }

    @Test fun neverCountHomeOrDoubleChargeAcrossMidnight() {
        val s = UsageTimeline(listOf(0L,100L),excluded=excluded)
        s.event(0,Signal.ON)
        s.event(0,Signal.UNLOCK)
        s.event(1,Signal.RESUME,"maps")
        s.event(105,Signal.RESUME,"browser")
        val days = s.finish(110)
        assertEquals(listOf(0,1),days.map { it.unlocks })
        assertEquals(5L,combineDays(days).screenMillis)
        assertEquals(110L,combineDays(days).rawMillis)
        assertEquals(1,combineDays(days).rawUnlocks)
    }
}
