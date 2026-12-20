package app.olauncher.data

import java.util.Calendar

internal const val OTHER = "@unassigned"
internal const val HOME = "app.boring.olauncher"
internal val entertainment = setOf("com.google.android.youtube", "com.google.android.apps.youtube.music", "com.instagram.android", "com.instagram.lite")

internal data class AppVisit(val pkg: String, val start: Long, val duration: Long, val essential: Boolean)

internal data class UnlockEvent(val at: Long, val firstApp: String? = null, val countedApp: String? = null,
    val appMillis: Map<String, Long> = emptyMap(), val visits: List<AppVisit> = emptyList())

internal data class DailyUsage(
    val start: Long, val unlocks: Int, val foregroundMillis: Map<String, Long>,
    val firstAfterUnlock: Map<String, Int> = emptyMap(), val partial: Boolean = false, val tipMatched: Boolean? = null,
    val rawUnlocks: Int = unlocks, val excludedMillis: Long = 0L,
    val unlockEvents: List<UnlockEvent> = emptyList()
) {
    val rawMillis get() = foregroundMillis.values.sum()
    val screenMillis get() = rawMillis - excludedMillis
    val screenMinutes get() = (screenMillis / 60000).toInt()
    fun minutes(pkg: String) = ((foregroundMillis[pkg] ?: 0L) / 60000).toInt()
    val entertainmentMillis get() = foregroundMillis.filterKeys { it in entertainment }.values.sum()
    fun ranked() = foregroundMillis.entries.filter { it.value > 0 }
        .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key }).map { it.key }
}

internal fun combineDays(days: List<DailyUsage>): DailyUsage {
    val times = mutableMapOf<String, Long>()
    val first = mutableMapOf<String, Int>()
    for (day in days) {
        day.foregroundMillis.forEach { (p,t) -> times[p] = (times[p] ?: 0L) + t }
        day.firstAfterUnlock.forEach { (p,n) -> first[p] = (first[p] ?: 0) + n }
    }
    return DailyUsage(days.minOfOrNull { it.start } ?: 0, days.sumOf { it.unlocks }, times, first, days.any { it.partial },
        rawUnlocks = days.sumOf { it.rawUnlocks }, excludedMillis = days.sumOf { it.excludedMillis })
}

internal fun dayStarts(now: Long, previous: Int): List<Long> {
    val day = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return List(previous + 1) { day.timeInMillis.also { day.add(Calendar.DAY_OF_MONTH, -1) } }
}

internal enum class Signal { ON, OFF, LOCK, UNLOCK, RESUME, PAUSE, RESET }

/** Split time at local midnight. The most recently resumed activity gets each unlocked interval once. */
internal class UsageTimeline(private val starts: List<Long>, private val resets: Map<Long, Long> = emptyMap(),
    private val checks: Map<Long, TipCheck> = emptyMap(),
    private val excluded: Set<String>? = null,
    private val includeVisits: Boolean = false,
    private val onCountedUse: ((Long) -> Unit)? = null) {
    private var index = 0
    private var cursor = starts.first()
    private var on = false
    private var unlocked = false
    private var waiting = false
    // Today's transient detail is independent of scoring and never written to the history cache.
    private val events = mutableListOf<UnlockEvent>()
    private var sessionTimes: MutableMap<String, Long>? = null
    private var visits: MutableList<AppVisit>? = null
    private var lastResume: Pair<String,String>? = null
    private var awaitingApp = false
    private var resumedAfterUnlock: Pair<String, String>? = null
    private val systemSurfaces = setOf(HOME, OTHER, "android", "com.android.systemui",
        "com.sec.android.app.launcher", "com.android.permissioncontroller", "com.google.android.permissioncontroller")
    private var unlocks = 0
    private var rawUnlocks = 0
    private var excludedMillis = 0L
    private var firstEvent: Long? = null
    private var times = mutableMapOf<String, Long>()
    private var first = mutableMapOf<String, Int>()
    private val active = linkedSetOf<Pair<String, String>>()
    private val results = mutableListOf<DailyUsage>()

    private fun credit(end: Long) {
        // Keep replaying state before the reset so a running app can accrue fresh time.
        val from = maxOf(cursor, resets[starts[index]] ?: cursor)
        if (end > from && on && unlocked) {
            val pkg = active.lastOrNull()?.first ?: OTHER
            if (awaitingApp && resumedAfterUnlock == active.lastOrNull() && pkg !in systemSurfaces) {
                events[events.lastIndex] = events.last().copy(firstApp = pkg)
                awaitingApp = false
            }
            val exempt = excluded != null && pkg in excluded
            // A paused surface can expose an older activity in the event stack. Require a
            // post-unlock resume before reporting a visit. Never infer a launch from that stack.
            if (pkg !in systemSurfaces && lastResume == active.lastOrNull()) visits?.let { path ->
                val last = path.lastOrNull()
                if (last != null && last.pkg == pkg && last.start + last.duration == from) {
                    path[path.lastIndex] = last.copy(duration = end - last.start)
                } else path.add(AppVisit(pkg, from, end - from, exempt))
            }
            if (exempt) {
                excludedMillis += end - from
            } else {
                checks[starts[index]]?.credit(from,end,pkg)
            }
            if (!exempt && pkg !in systemSurfaces) {
                sessionTimes?.let { it[pkg] = (it[pkg] ?: 0L) + (end - from) }
            }
            times[pkg] = (times[pkg] ?: 0L) + (end - from)
            if (waiting && !exempt && pkg != HOME && pkg != OTHER && pkg != "com.android.systemui" && pkg != "android") {
                // Charge the session once, only when the first counted app receives time.
                if (excluded != null) {
                    unlocks++
                    onCountedUse?.invoke(from)
                    if (index == starts.lastIndex && events.isNotEmpty()) {
                        events[events.lastIndex] = events.last().copy(countedApp = pkg)
                    }
                    checks[starts[index]]?.signal(from,Signal.UNLOCK)
                }
                first[pkg] = (first[pkg] ?: 0) + 1
                waiting = false
            }
        }
        cursor = end
    }

    private fun snapshot() {
        if (firstEvent != null) {
            val start = starts[index]
            val partial = firstEvent!! > start || start in resets
            results.add(DailyUsage(start, unlocks, times, first, partial, checks[start]?.result(cursor,partial),
                rawUnlocks, excludedMillis, events.toList()))
        }
        times = mutableMapOf()
        first = mutableMapOf()
        unlocks = 0
        rawUnlocks = 0
        excludedMillis = 0L
        if (excluded == null || starts.getOrNull(index + 1) in resets) waiting = false
    }

    private fun advance(at: Long) {
        while (index + 1 < starts.size && at >= starts[index + 1]) {
            credit(starts[index + 1])
            snapshot()
            index++
        }
        credit(at)
    }

    fun event(at: Long, type: Signal, pkg: String = "", activity: String = "") {
        if (at < cursor) return
        advance(at)
        if (type == Signal.OFF || type == Signal.LOCK || type == Signal.RESET) {
            awaitingApp = false
            sessionTimes = null
            visits = null
            lastResume = null
        }
        if (firstEvent == null) firstEvent = at
        if (type != Signal.UNLOCK || (excluded == null && !unlocked)) checks[starts[index]]?.signal(at,type)
        when (type) {
            Signal.ON -> on = true
            Signal.OFF -> { on = false; waiting = false; active.clear() }
            // A keyguard can appear without SCREEN_OFF. Never carry the old app into a new unlock.
            Signal.LOCK -> { unlocked = false; waiting = false; active.clear() }
            Signal.UNLOCK -> {
                if (!unlocked && at >= (resets[starts[index]] ?: starts[index])) {
                    rawUnlocks++
                    if (index == starts.lastIndex) {
                        val durations = linkedMapOf<String, Long>()
                        sessionTimes = durations
                        visits = if (includeVisits) mutableListOf() else null
                        lastResume = null
                        events.add(UnlockEvent(at, appMillis = durations, visits = visits ?: emptyList()))
                        resumedAfterUnlock = null
                        awaitingApp = true
                    }
                    if (excluded == null) unlocks++
                    waiting = true
                }
                unlocked = true
            }
            Signal.RESUME -> {
                if (visits != null) lastResume = pkg to activity
                if (awaitingApp) resumedAfterUnlock = pkg to activity
                active.remove(pkg to activity)
                active.add(pkg to activity)
            }
            Signal.PAUSE -> active.remove(pkg to activity)
            Signal.RESET -> { on = false; unlocked = false; waiting = false; active.clear() }
        }
    }

    fun finish(now: Long): List<DailyUsage> {
        advance(now)
        snapshot()
        return results
    }
}

internal fun timelineMinutes(ms: Long): String =
    if (ms in 1..59_999) "<1 min" else "${ms / 60_000} min"

internal fun usageDuration(ms: Long): String {
    val sec = ms / 1000
    return when {
        ms in 1..999 -> "<1s"
        sec < 60 -> "${sec}s"
        sec < 3600 -> "${sec / 60}m ${sec % 60}s"
        else -> "${sec / 3600}h ${sec / 60 % 60}m ${sec % 60}s"
    }
}

internal fun selectDays(days: List<DailyUsage>, period: Int): List<DailyUsage> {
    val current = days.firstOrNull() ?: return emptyList()
    if (period == 0) return listOf(current)
    val cutoff = dayStarts(current.start, period).last()
    return days.filter { it.start in cutoff until current.start }
}
