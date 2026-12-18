package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random
import app.olauncher.data.InactivityKind.*

class RealityLearningTest {
    private fun at(ms: Long, kind: InactivityKind) = InactivityEvent(100000 + ms, kind)
    private fun outcome(vararg events: InactivityEvent) =
        RealityLearning.outcome(100000, listOf(at(0, SCREEN_OFF), at(0, LOCKED)) + events)
    @Test fun onlyVerifiedBreaksCount() {
        assertEquals(Response.SHORT, outcome(at(179999, UNLOCKED)))
        assertEquals(Response.WORKED, outcome(at(180000, UNLOCKED)))
        assertEquals(Response.WORKED, outcome(at(2999999, UNLOCKED)))
        assertEquals(Response.FULL, outcome(at(3000000, UNLOCKED)))
        assertNull(outcome(at(500, SHUTDOWN), at(500000, UNLOCKED)))
        assertNull(outcome(at(180000, SCREEN_ON)))
        assertNull(RealityLearning.outcome(100000, listOf(at(0, SCREEN_OFF), at(30000, LOCKED), at(300000, UNLOCKED))))
    }
    @Test fun glancesAndLaterLocksDoNotInflateCredit() {
        assertEquals(Response.SHORT, outcome(at(90000, SCREEN_ON), at(120000, SCREEN_OFF), at(190000, UNLOCKED)))
        assertEquals(Response.SHORT, outcome(at(1000, UNLOCKED), at(3000, LOCKED), at(3000000, UNLOCKED)))
    }
    @Test fun weightsAndReviewThreshold() {
        val empty = CommentStats()
        val ordered = Response.values().map { empty.record(it).weight }
        assertEquals(ordered.sorted(), ordered)
        assertTrue(empty.record(Response.CONTINUE).weight < empty.weight)
        assertFalse(CommentStats(continued = 9).candidate)
        assertTrue(CommentStats(continued = 8, worked = 2).candidate)
        assertFalse(CommentStats(continued = 7, worked = 3).candidate)
        assertEquals(1, empty.record(Response.FULL).worked)
    }
    @Test fun completeFirstRoundThenPreferSuccessWithoutStarvingOthers() {
        val random = Random(42)
        val stats = MutableList(58) { CommentStats() }
        val history = mutableListOf<Int>()
        repeat(6000) { seq ->
            val id = RealityLearning.choose(stats, seq, random)
            assertFalse(id in history.takeLast(15))
            history.add(id)
            val s = stats[id]
            stats[id] = s.copy(shown = s.shown + 1, last = seq + 1)
                .record(if (id < 10) Response.FULL else Response.CONTINUE)
        }
        assertEquals(58, history.take(58).distinct().size)
        assertTrue(stats.all { it.shown > 20 })
        assertTrue(stats.take(10).map { it.shown }.average() > 2 * stats.drop(10).map { it.shown }.average())
    }
}
