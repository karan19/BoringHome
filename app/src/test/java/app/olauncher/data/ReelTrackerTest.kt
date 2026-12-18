package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class ReelTrackerTest {
    @Test fun entryAndSwipesCountEvenPastTarget() {
        val tracker = ReelTracker()
        for (i in 0..27) {
            assertTrue(tracker.visible(i, i, i > 0))
            assertFalse(tracker.visible(i, i, false))
            assertFalse(tracker.visible(i, i, true))
        }
        assertTrue(tracker.visible(26, 26, true))
    }
    @Test fun redrawDoesNotCountAndLeavingResetsPosition() {
        val tracker = ReelTracker()
        assertTrue(tracker.visible(null, 1, false))
        assertFalse(tracker.visible(null, 1, true))
        assertTrue(tracker.visible(null, 2, true))
        tracker.leave()
        assertTrue(tracker.visible(null, 2, false))
    }
    @Test fun sameReelAfterRealityCheckIsNotANewView() {
        val tracker = ReelTracker()
        assertTrue(tracker.visible(null, 101, false))
        tracker.pause()
        tracker.pause()
        assertFalse(tracker.visible(null, 101, true))
        assertTrue(tracker.visible(null, 102, true))
        tracker.pause()
        assertTrue(tracker.visible(null, 103, false))
    }
    @Test fun localDateChangeResetsCount() {
        assertEquals(25, reelTotal(2026365, 2026365, 25))
        assertEquals(0, reelTotal(2026365, 2027001, 25))
    }
}
