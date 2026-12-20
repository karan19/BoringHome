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

internal data class StreakRange(val start: Long?, val end: Long, val estimated: Boolean = false) {
    fun label(clock: java.text.DateFormat): String {
        fun time(at: Long) = clock.format(java.util.Date(at))
        val from = start ?: return "Ended ${time(end)}"
        val prior = if (from < dayStarts(end,0).first()) "Yesterday " else ""
        return (if (estimated) "≈ " else "") + prior + time(from) + " – " + time(end)
    }
}

// Work backwards through verified locked, screen-off time, skipping glances and essential visits.
internal fun estimateStart(events: List<InactivityEvent>, end: Long): Long? {
    var off = false
    var locked = false
    var cursor = 0L
    val intervals = mutableListOf<LongRange>()
    for ((at,kind) in events) {
        if (at >= end) break
        if (at < cursor) return null
        if (off && locked && at > cursor) intervals.add(cursor until at)
        when (kind) {
            InactivityKind.SCREEN_OFF -> off = true
            InactivityKind.SCREEN_ON -> off = false
            InactivityKind.LOCKED -> locked = true
            InactivityKind.UNLOCKED -> locked = false
            else -> { intervals.clear(); off = false; locked = false }
        }
        cursor = at
    }
    if (!off || !locked) return null
    intervals.add(cursor until end)
    var left = FocusSession.BLOCK_MILLIS
    for (interval in intervals.asReversed()) {
        val length = interval.last + 1 - interval.first
        if (length >= left) return interval.last + 1 - left
        left -= length
    }
    return null
}

internal fun timelineContext(ranges: List<StreakRange>, unlocks: List<UnlockEvent>): String {
    if (ranges.isEmpty()) return ""
    val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
    val breaks = ranges.joinToString(", ") { it.label(clock) }
    val recent = unlocks.filter { it.countedApp != null }.takeLast(12)
        .joinToString(", ") { clock.format(java.util.Date(it.at)) }
    return "Today's local streak spans (pauses possible, ≈ estimated): $breaks. " +
        "Recent counted unlocks: ${recent.ifEmpty { "none recorded" }}."
}
