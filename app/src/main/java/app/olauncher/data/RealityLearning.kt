package app.olauncher.data

import kotlin.random.Random

internal enum class Response { CONTINUE, SHORT, WORKED, FULL }

internal data class CommentStats(
    val shown: Int = 0, val continued: Int = 0, val short: Int = 0,
    val worked: Int = 0, val full: Int = 0, val last: Int = 0
) {
    val attempts get() = continued + short + worked
    val candidate get() = attempts >= 10 && continued * 5 >= attempts * 4
    // Two neutral prior observations soften early extremes. Full breaks are a subset of worked.
    val weight get() = 0.2 + (1.0 + short * .25 + worked + full * 2) / (attempts + 2)
    fun record(result: Response) = when (result) {
        Response.CONTINUE -> copy(continued = continued + 1)
        Response.SHORT -> copy(short = short + 1)
        Response.WORKED -> copy(worked = worked + 1)
        Response.FULL -> copy(worked = worked + 1, full = full + 1)
    }
}

internal object RealityLearning {
    fun choose(stats: List<CommentStats>, sequence: Int, random: Random = Random.Default): Int {
        require(stats.isNotEmpty())
        val unseen = stats.indices.filter { stats[it].shown == 0 }
        if (unseen.isNotEmpty()) return unseen.random(random)
        val cooldown = minOf(15, stats.size - 1)
        val eligible = stats.indices.filter { sequence - stats[it].last >= cooldown }
        val oldest = eligible.minByOrNull { stats[it].last } ?: return stats.indices.minBy { stats[it].last }
        // Keep rarely selected comments in circulation even with unlucky random draws.
        if (sequence - stats[oldest].last >= stats.size * 3) return oldest
        var draw = random.nextDouble() * eligible.sumOf { stats[it].weight }
        for (i in eligible) {
            draw -= stats[i].weight
            if (draw < 0) return i
        }
        return eligible.last()
    }

    // Only the first lock following this prompt qualifies. Glances pause earned time.
    fun outcome(moment: Long, events: List<InactivityEvent>): Response? {
        var off = false
        var locked = false
        var previous = moment - 5000
        var earned = 0L
        for ((time, kind) in events) {
            if (time < previous) return null
            if (time > moment + 10000 && earned == 0L && !(off && locked)) return null
            if (off && locked) earned += time - previous
            previous = time
            when (kind) {
                InactivityKind.NONESSENTIAL_USE -> Unit
                InactivityKind.SHUTDOWN, InactivityKind.STARTUP -> return null
                InactivityKind.SCREEN_OFF -> off = true
                InactivityKind.SCREEN_ON -> off = false
                InactivityKind.LOCKED -> locked = true
                InactivityKind.UNLOCKED -> {
                    if (!locked && time < moment) continue
                    return when {
                        earned >= FocusSession.BLOCK_MILLIS -> Response.FULL
                        earned >= 180000 -> Response.WORKED
                        earned > 0 -> Response.SHORT
                        else -> null
                    }
                }
            }
        }
        return null
    }
}
