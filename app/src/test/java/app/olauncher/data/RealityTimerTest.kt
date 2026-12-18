package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class RealityTimerTest {
    @Test fun switchingAppsSharesTimeAndEssentialsPause() {
        val timer = RealityTimer(Random(3))
        val interval = timer.remaining
        timer.advance("a", 30_000)
        timer.advance(null, 400_000)
        timer.advance("b", interval - 30_001)
        assertNull(timer.prompt("b"))
        timer.advance("b", 1)
        assertEquals((interval - 30_000) / 60_000, timer.prompt("b")!!)
        assertNull(timer.prompt("b"))
    }

    @Test fun lockClearsElapsedTimeAndSessionUsage() {
        val timer = RealityTimer(Random(4))
        timer.advance("a", 180_000)
        timer.reset()
        assertNull(timer.prompt("a"))
        timer.advance("a", 60_000)
        timer.advance("b", 120_000)
        assertEquals(1L, timer.prompt("a")!!)
    }

    @Test fun randomizedIntervals() {
        val timer = RealityTimer(Random(9))
        repeat(500) {
            assertTrue(timer.remaining in 60_000L..180_000L)
            timer.advance("a", timer.remaining)
            assertNotNull(timer.prompt("a"))
        }
    }

    @Test fun exclusionsFollowTheTenHomeSlots() {
        val slots = (1..10).map { "app$it" }.toSet()
        fun eligible(pkg: String) = isRealityTarget(pkg, "launcher", "calls", slots)
        for (pkg in slots + TrialApps.essentials + setOf("launcher","calls","com.android.systemui","com.android.settings"))
            assertFalse(eligible(pkg))
        assertTrue(eligible("other"))
    }
}
