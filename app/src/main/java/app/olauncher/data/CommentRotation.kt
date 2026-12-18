package app.olauncher.data

import kotlin.random.Random

/** Drawing uniformly from the unseen indices gives a shuffled round without replacement. */
internal data class CommentRotation(val last: Int = -1, val seen: Set<String> = emptySet()) {
    fun next(count: Int, random: Random = Random.Default): CommentRotation {
        require(count > 0)
        val all = 0 until count
        val remaining = all.filter { it.toString() !in seen }
        val choices = remaining.ifEmpty { all.toList() }
        val index = if (choices.size == 1) choices.first() else (choices - last).random(random)
        val round = if (remaining.isEmpty()) emptySet() else seen
        return CommentRotation(index, round + index.toString())
    }
}
