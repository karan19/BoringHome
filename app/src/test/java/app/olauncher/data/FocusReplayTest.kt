package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class FocusReplayTest {
    private val minute = 60_000L
    private val start = 1_000L
    private val saved = FocusSession(earnedMillis = 35 * minute, gridSeed = 900)
        .resume(start, start, 1, false, true)
    private val slots = HomeFolder.essentialPackages {
        if (it == "slot_essential_0") HomeFolder(listOf("maps", "ride", SharedQuota.PACKAGE)).encode() else null
    }
    private val excluded = excludedFromScore("dialer", slots)
    private val completed = mutableListOf<Long>()

    private fun visit(vararg apps: String): Pair<FocusSession,DailyUsage> {
        val replay = FocusReplay(start, saved, excluded)
        val score = UsageTimeline(listOf(start), excluded = excluded)
        fun emit(time: Long, kind: Signal, pkg: String = "") {
            replay.event(time, kind, pkg)
            score.event(time, kind, pkg)
        }
        emit(start, Signal.ON)
        emit(start, Signal.UNLOCK)
        emit(start, Signal.RESUME, HOME)
        apps.forEachIndexed { i, pkg -> emit(start + (i+1)*1000, Signal.RESUME, pkg) }
        emit(start + 5*minute, Signal.OFF)
        emit(start + 5*minute, Signal.LOCK)
        val end = start + 20*minute
        emit(end, Signal.ON)
        val session = saved.reconcile(replay.finish(end), end, end, 1, true, true, true, completed::add)
        return session to score.finish(end).single()
    }

    @Test fun fiveMinuteEssentialVisitPreservesThirtyFiveThenFifteenFinishesExactlyOnce() {
        val (session, day) = visit("dialer", TrialApps.WHATSAPP, "com.sec.android.app.camera", "maps", "ride")
        assertEquals(50*minute, session.earnedMillis)
        assertEquals(saved.gridSeed, session.gridSeed)
        assertEquals(listOf(start + 20*minute), completed)
        assertEquals(0, day.unlocks)
        assertEquals(0L, day.screenMillis)
        assertNull(day.unlockEvents.single().countedApp)
    }

    @Test fun switchingIntoInstagramFromEssentialsBreaksStreakAndCountsOnce() {
        val (session, day) = visit(TrialApps.WHATSAPP, SharedQuota.PACKAGE, "browser", "maps")
        assertEquals(15*minute, session.earnedMillis)
        assertTrue(completed.isEmpty())
        assertEquals(1, day.unlocks)
        assertEquals(SharedQuota.PACKAGE, day.unlockEvents.single().countedApp)
    }

    @Test fun onlyHomeDoesNotChargeAnUnlock() {
        val (session, day) = visit()
        assertEquals(0, day.unlocks)
        assertEquals(50*minute, session.earnedMillis)
    }

    @Test fun existingUnlockedSessionCanStillBeBrokenAfterRestart() {
        val open = saved.copy(locked = false, interactive = true)
        val replay = FocusReplay(start, open, excluded)
        replay.event(start+100, Signal.RESUME, "maps")
        replay.event(start+200, Signal.RESUME, "browser")
        val after = open.reconcile(replay.finish(start+300), start+300, start+300, 1,true,true,false)
        assertEquals(0L, after.earnedMillis)
    }
}
