package app.olauncher.data

import kotlin.math.roundToInt

internal val reviewApps = linkedMapOf(
    "Instagram" to listOf("com.instagram.android", "com.instagram.lite"),
    "YouTube" to listOf("com.google.android.youtube"),
    "YouTube Music" to listOf("com.google.android.apps.youtube.music")
)

internal const val UNLOCKS = "Unlocks"
internal const val SCREEN = "Screen time"

internal fun DailyUsage.measure(metric: String): Long = when (metric) {
    UNLOCKS -> unlocks.toLong()
    SCREEN -> screenMillis
    else -> reviewApps.getValue(metric).sumOf { foregroundMillis[it] ?: 0L }
}

internal data class CoachPlan(val day: Long, val metric: String, val limit: Int, val tip: String, val tried: Boolean? = null,
    val matched: Boolean? = null, val assisted: PauseApp? = null) {
    val followed get() = tried ?: matched
    val target get() = if (metric == UNLOCKS) "At most $limit unlocks" else "$metric · at most $limit min"
    fun achieved(actual: DailyUsage): Boolean? {
        if (actual.partial || actual.start != day) return null
        return actual.measure(metric) <= limit * (if (metric == UNLOCKS) 1L else 60000L)
    }
}

internal data class FollowUp(val text: String, val next: String, val guidance: String)

internal fun followUp(plan: CoachPlan?, day: DailyUsage, prior: List<DailyUsage>, preferred: String): FollowUp {
    val earlier = prior.filter { !it.partial && it.start < day.start }
    val yesterday = plan?.takeIf { it.day == day.start }
    val met = yesterday?.achieved(day)
    val compare = !day.partial && earlier.isNotEmpty()
    val timeDiff = if (compare) day.screenMillis - earlier.map { it.screenMillis }.average().toLong() else 0L
    val unlockDiff = if (compare) day.unlocks - earlier.map { it.unlocks }.average() else 0.0
    val text = if (yesterday == null) "" else buildString {
        append("Yesterday’s suggestion\n${yesterday.tip}\n${yesterday.target}")
        append(when (yesterday.tried) {
            true -> "\nYou marked this as tried."
            false -> "\nYou marked this as skipped."
            null -> when (yesterday.matched) {
                true -> "\nUsage matched the tip."
                false -> "\nUsage did not match the tip."
                null -> "\nNot enough evidence to check the tip."
            }
        })
        yesterday.assisted?.let { append("\n${it.label} had an automatic pause. Voluntary use is unknown.") }
        if (met == null) {
            append("\nPartial day · target and impact unknown")
            return@buildString
        }
        val value = day.measure(yesterday.metric)
        val actual = if (yesterday.metric == UNLOCKS) "$value unlocks" else usageDuration(value)
        append("\n${if (met) "Target met" else "Target missed"} · $actual recorded")
        if (!compare) {
            append("\nNo earlier complete days to compare.")
            return@buildString
        }
        fun change(n: Double, unit: String): String {
            val amount = kotlin.math.abs(n).roundToInt()
            return if (amount == 0) "steady" else "${if (n < 0) "down" else "up"} $amount$unit"
        }
        append("\nAgainst your earlier average\nScreen time ${change(timeDiff / 60000.0, " min")} · unlocks ${change(unlockDiff, "")}")
    }
    val default = when {
        day.partial -> if (day.unlocks > ScreenTimeGoal.UNLOCKS) UNLOCKS else SCREEN
        day.measure(preferred) > 0L -> preferred
        day.unlocks > ScreenTimeGoal.UNLOCKS -> UNLOCKS
        else -> SCREEN
    }
    val (next, guidance) = when {
        yesterday == null || met == null -> default to "Suggest one realistic action."
        yesterday.tried == false -> default to "They skipped the previous tip. Choose a different tactic. Do not credit the skipped tip."
        yesterday.matched == false -> default to "The usage pattern did not match. Suggest a different action without assuming intent."
        !met -> yesterday.metric to "Offer an easier, different tactic for this same target."
        !compare -> default to "Acknowledge the target without inferring improvement."
        timeDiff < 0 && unlockDiff < 0 -> yesterday.metric to "Keep the target. Mention improvement without claiming what caused it."
        unlockDiff >= 0 && day.unlocks > ScreenTimeGoal.UNLOCKS -> UNLOCKS to "Switch to batching routine checks."
        timeDiff >= 0 && day.screenMinutes > ScreenTimeGoal.MINUTES -> SCREEN to "Switch to shortening entertainment sessions."
        else -> default to "Try a different small action without tightening both goals."
    }
    return FollowUp(text, next, guidance)
}

internal fun nextLimit(metric: String, day: DailyUsage, previous: CoachPlan?): Int {
    val actual = if (metric == UNLOCKS) day.unlocks else
        ((day.measure(metric) + 59999) / 60000).toInt()
    val goal = when (metric) {
        UNLOCKS -> ScreenTimeGoal.UNLOCKS
        SCREEN -> ScreenTimeGoal.MINUTES
        else -> 0
    }
    if (day.partial) return goal
    if (previous != null && previous.metric == metric && previous.day == day.start) {
        if (previous.achieved(day) == true) return previous.limit
        return previous.limit + (actual - previous.limit).coerceAtLeast(0) / 2
    }
    return (actual * 0.8).toInt()
}
