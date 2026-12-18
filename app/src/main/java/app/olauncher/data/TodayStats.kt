package app.olauncher.data

import java.util.Calendar

internal fun todayCompletions(times: Collection<Long>, now: Long): Set<Long> {
    val day = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 7)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val start = day.timeInMillis
    day.set(Calendar.HOUR_OF_DAY, 23)
    val end = day.timeInMillis
    return times.filterTo(mutableSetOf()) { it in start until end && it <= now }
}

internal object ScreenTimeGoal {
    const val MINUTES = 30
    const val UNLOCKS = 15
    fun heat(value: Int, target: Int = MINUTES): Float = (value.toFloat() / target).coerceIn(0f, 1f)
    fun burning(minutes: Int) = minutes > MINUTES
}
