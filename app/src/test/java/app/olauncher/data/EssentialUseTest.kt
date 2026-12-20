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

    @Test fun timelineIncludesEssentialFirstAppsWithoutChangingScore() {
        val s = stream()
        s.event(1, Signal.RESUME, "com.android.systemui")
        s.event(2, Signal.RESUME, TrialApps.WHATSAPP)
        s.event(3, Signal.RESUME, "browser")
        s.event(4, Signal.LOCK)
        s.event(5, Signal.RESUME, HOME)
        s.event(6, Signal.UNLOCK)
        s.event(7, Signal.UNLOCK)
        s.event(8, Signal.LOCK)
        s.event(9, Signal.UNLOCK)
        s.event(10, Signal.RESUME, "maps")
        val day = s.finish(11).single()
        assertEquals(listOf(UnlockEvent(0, TrialApps.WHATSAPP, "browser", mapOf("browser" to 1L)), UnlockEvent(6), UnlockEvent(9,"maps")), day.unlockEvents)
        assertEquals(3, day.rawUnlocks)
        assertEquals(1, day.unlocks)
        assertEquals(mapOf("browser" to 1), day.firstAfterUnlock)
    }

    @Test fun oldInstagramActivityCannotSurfaceWhenHomePausesDuringUpdate() {
        val s = UsageTimeline(listOf(0L, 100L), excluded=excluded)
        s.event(1, Signal.RESUME, SharedQuota.PACKAGE, "Login")
        s.event(2, Signal.RESUME, SharedQuota.PACKAGE, "Main")
        s.event(3, Signal.PAUSE, SharedQuota.PACKAGE, "Main")
        s.event(4, Signal.OFF)
        s.event(101, Signal.ON)
        s.event(102, Signal.RESUME, HOME)
        s.event(103, Signal.UNLOCK)
        s.event(104, Signal.PAUSE, HOME)
        s.event(105, Signal.RESUME, "android", "FrozenAppActivity")
        s.event(106, Signal.RESUME, "com.android.settings")
        val day = s.finish(110).last()
        assertEquals("com.android.settings", day.unlockEvents.single().firstApp)
        assertFalse(SharedQuota.PACKAGE in day.foregroundMillis)
        assertFalse(SharedQuota.PACKAGE in day.firstAfterUnlock)
    }

    @Test fun resumedBeforeUnlockDoesNotImplyOpenedAfterUnlock() {
        val s = UsageTimeline(listOf(0L), excluded=excluded)
        s.event(1, Signal.ON)
        s.event(2, Signal.RESUME, SharedQuota.PACKAGE)
        s.event(3, Signal.UNLOCK)
        s.event(4, Signal.RESUME, HOME)
        s.event(5, Signal.PAUSE, HOME)
        s.event(6, Signal.LOCK)
        assertNull(s.finish(7).single().unlockEvents.single().firstApp)
    }

    @Test fun timelineStartsFreshAtMidnightAndAfterReset() {
        val s = UsageTimeline(listOf(0L, 100L), mapOf(100L to 120L), excluded=excluded)
        s.event(0, Signal.ON)
        for (at in listOf(1L, 105L, 130L)) {
            s.event(at, Signal.UNLOCK)
            s.event(at + 1, Signal.RESUME, "maps")
            s.event(at + 2, Signal.LOCK)
        }
        assertEquals(listOf(UnlockEvent(130,"maps")), s.finish(150).last().unlockEvents)
    }

    @Test fun sessionTimesGroupReturnVisitsAndSeparateUnlocks() {
        val s = stream()
        s.event(minute, Signal.RESUME, "browser")
        s.event(3*minute, Signal.RESUME, "maps")
        s.event(4*minute, Signal.RESUME, "video")
        s.event(5*minute, Signal.RESUME, "browser")
        s.event(6*minute, Signal.OFF)
        s.event(6*minute, Signal.LOCK)
        s.event(9*minute, Signal.ON)
        s.event(9*minute, Signal.UNLOCK)
        s.event(9*minute, Signal.RESUME, "browser")
        val today = s.finish(9*minute + 12_000)
        val day = today.single()
        assertEquals(2, day.unlocks)
        assertEquals(mapOf("browser" to 3*minute, "video" to minute), day.unlockEvents.first().appMillis)
        assertEquals(mapOf("browser" to 12_000L), day.unlockEvents.last().appMillis)
        assertEquals(3*minute + 12_000, day.foregroundMillis["browser"])
        assertEquals(minute, day.foregroundMillis["maps"])
        assertEquals("<1 min", timelineMinutes(12_000))
        assertEquals("1 min", timelineMinutes(minute))
        assertEquals("75 min", timelineMinutes(75*minute))
    }

    @Test fun yesterdayDoesNotLeakIntoToday() {
        val s = UsageTimeline(listOf(0L, 100L), excluded=excluded)
        s.event(0, Signal.ON)
        s.event(0, Signal.UNLOCK)
        s.event(1, Signal.RESUME, "browser")
        s.event(90, Signal.LOCK)
        s.event(110, Signal.UNLOCK)
        s.event(111, Signal.RESUME, "browser")
        val day = s.finish(120).last()
        assertEquals(9L, day.foregroundMillis["browser"])
        assertEquals(9L, day.unlockEvents.single().appMillis["browser"])
    }
}
