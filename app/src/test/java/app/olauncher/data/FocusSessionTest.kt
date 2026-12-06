package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test
import app.olauncher.data.InactivityKind.*

class FocusSessionTest {
    private val base = 100_000L
    private fun start() = FocusSession().resume(base, 1000, 2, true, false)
    private fun event(offset: Long, kind: InactivityKind) = InactivityEvent(base + offset, kind)
    private fun FocusSession.replay(end: Long, vararg events: InactivityEvent,
        available: Boolean = true, on: Boolean = true, locked: Boolean = false) =
        reconcile(events.toList(), base + end, 1000 + end, 2, available, on, locked)

    @Test fun activeUseNeverAddsSquares() {
        val result = start().replay(2_000_000)
        assertEquals(0L, result.earnedMillis)
        assertEquals(0, result.filledSquares)
        assertTrue(result.running)
    }
    @Test fun requiresBothLockedAndInactive() {
        assertEquals(0L, start().replay(60_000, event(100, SCREEN_OFF), event(50_000, SCREEN_ON)).earnedMillis)
        assertEquals(0L, start().replay(60_000, event(100, LOCKED), event(50_000, UNLOCKED)).earnedMillis)
    }
    @Test fun lockScreenGlancesPreserveMinutesAndUnlockStartsFresh() {
        val first = start().replay(70_000, event(1000, SCREEN_OFF), event(2000, LOCKED),
            event(62_000, SCREEN_ON), locked=true)
        assertEquals(1, first.filledSquares)
        val glanced = first.replay(151_000, event(90_000, SCREEN_OFF), event(150_000, SCREEN_ON), locked=true)
        assertEquals(2, glanced.filledSquares)
        val unlocked = glanced.replay(155_000, event(154_000, UNLOCKED))
        assertEquals(0L, unlocked.earnedMillis)
        val relocked = unlocked.replay(221_000, event(159_000, LOCKED), event(160_000, SCREEN_OFF),
            event(220_000, SCREEN_ON), locked=true)
        assertEquals(1, relocked.filledSquares)
    }
    @Test fun unlockWhileLauncherIsClosedResetsEvenIfAlreadyRelockedWhenRead() {
        val old = start().copy(earnedMillis=1_800_000, locked=true)
        val next = old.replay(90_000, event(1000, UNLOCKED), event(2000, SCREEN_OFF),
            event(3000, LOCKED), event(63_000, SCREEN_ON), locked=true)
        assertEquals(60_000L, next.earnedMillis)
        assertEquals(0L, next.replay(95_000).earnedMillis)
    }
    @Test fun openTailIsNotExtrapolatedAndReplayDoesNotDoubleCount() {
        val off = start().replay(30_000, event(1000, SCREEN_OFF), event(2000, LOCKED), on=false, locked=true)
        assertEquals(0L, off.earnedMillis)
        val awake = off.replay(70_000, event(2000, LOCKED), event(62_000, SCREEN_ON), locked=true)
        assertEquals(60_000L, awake.earnedMillis)
        assertEquals(60_000L, awake.replay(80_000, event(62_000, SCREEN_ON), locked=true).earnedMillis)
    }
    @Test fun uncertainContinuityCannotImportAnEarlierLockSession() {
        val saved = start().copy(earnedMillis=123, locked=true)
        for (result in listOf(
            saved.replay(5000, available=false, locked=true),
            saved.reconcile(emptyList(), base+5000, 6000, 3, true, true, true),
            saved.reconcile(emptyList(), base+5000, 1000, 2, true, true, true),
            saved.reconcile(emptyList(), base-1, 2000, 2, true, true, true),
            saved.replay(FocusSession.MAX_HISTORY_GAP+1, locked=true))) {
            assertEquals(0L, result.earnedMillis)
            assertTrue(result.verificationLost)
        }
    }
    @Test fun laterLocksCountAfterAnExtendedAbsenceFromHome() {
        val nextDay = FocusSession.MAX_HISTORY_GAP + 60_000
        val saved = start().copy(interactive = false, locked = true, earnedMillis=90_000)
        val restored = saved.replay(nextDay + 200_000, event(nextDay, SCREEN_ON),
            event(nextDay + 20_000, SCREEN_OFF), event(nextDay + 21_000, LOCKED),
            event(nextDay + 141_000, SCREEN_ON), locked=true)
        assertEquals(120_000L, restored.earnedMillis)
    }
    @Test fun corruptEventOrderOrFutureEventsCannotAward() {
        for (events in listOf(arrayOf(event(2000, LOCKED), event(1000, SCREEN_OFF)), arrayOf(event(9000, LOCKED)))) {
            val result = start().replay(5000, *events)
            assertEquals(0L, result.earnedMillis)
            assertTrue(result.verificationLost)
        }
    }
    @Test fun unknownStateAndMissingEventsCannotEarnAnOpenTail() {
        assertEquals(0L, start().copy(interactive=null, locked=null).replay(5000, event(4000, SCREEN_ON)).earnedMillis)
        val mismatch = start().replay(5000, event(1000, SCREEN_OFF), event(1000, LOCKED))
        assertEquals(0L, mismatch.earnedMillis)
        assertEquals(base+5000, mismatch.cursorWall)
        assertEquals(0L, mismatch.replay(6000).earnedMillis)
    }
    @Test fun resumingAfterAPauseStartsFresh() {
        val paused = start().copy(earnedMillis=60_000).pause()
        assertFalse(paused.running)
        assertEquals(0L, paused.resume(base+10_000, 11_000, 2, false, true).earnedMillis)
    }
    @Test fun twoHoursOfConfirmedMinutesFillTheGrid() {
        val initial = start()
        assertEquals(0, initial.copy(earnedMillis = 59_999).filledSquares)
        assertEquals(1, initial.copy(earnedMillis = 60_000).filledSquares)
        val first = initial.replay(3_602_000, event(1000, LOCKED), event(1000, SCREEN_OFF),
            event(3_601_000, SCREEN_ON), locked=true)
        assertEquals(60, first.filledSquares)
        val resumed = first.replay(7_300_000, event(3_700_000, SCREEN_OFF), event(3_700_000, LOCKED),
            event(7_300_000, SCREEN_ON), locked=true)
        assertTrue(resumed.running)
        assertEquals(7_200_000L, resumed.earnedMillis)
        assertEquals(120, resumed.filledSquares)
        val extra = resumed.replay(7_500_000, event(7_350_000, SCREEN_OFF), event(7_350_000, LOCKED),
            event(7_450_000, SCREEN_ON), locked=true)
        assertEquals(7_300_000L, extra.earnedMillis)
        assertEquals(120, extra.filledSquares)
    }

}
