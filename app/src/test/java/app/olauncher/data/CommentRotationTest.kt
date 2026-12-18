package app.olauncher.data

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class CommentRotationTest {
    @Test fun streakRoundsAcrossRestartsAndUpgrade() = checkRounds(22, 7)
    @Test fun realityRoundsAcrossRestarts() = checkRounds(58, -1)

    @Test fun newRealityCommentsJoinAnExistingRound() {
        for (seenCount in listOf(1, 17, 28)) {
            val seen = (0 until seenCount).map { it.toString() }.toSet()
            var state = CommentRotation(seenCount - 1, seen)
            val rest = List(58 - seenCount) {
                state = state.next(58)
                state.last
            }
            assertEquals((seenCount until 58).toSet(), rest.toSet())
            assertNotEquals(state.last, state.next(58).last)
        }
    }

    private fun checkRounds(count: Int, last: Int) {
        val random = Random(count)
        var state = CommentRotation(last = last)
        val orders = mutableSetOf<List<Int>>()
        repeat(100) {
            val round = List(count) {
                val previous = state.last
                state = CommentRotation(previous, state.seen.toSet()).next(count, random)
                assertNotEquals(previous, state.last)
                assertEquals(it + 1, state.seen.size)
                state.last
            }
            assertEquals((0 until count).toList(), round.sorted())
            orders.add(round)
        }
        assertTrue(orders.size > 1)
    }

    @Test fun lastUnseenCommentIsAlwaysPicked() {
        val prior = CommentRotation(21, (0..21).filter { it != 8 }.map { it.toString() }.toSet())
        assertEquals(8, prior.next(22).last)
        assertEquals(0, CommentRotation(0, setOf("0")).next(1).last)
    }
}
