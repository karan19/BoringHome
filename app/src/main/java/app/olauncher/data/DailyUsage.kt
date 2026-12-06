package app.olauncher.data

import android.app.usage.UsageEvents
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import java.util.Calendar

data class DailyUsage(val unlocks: Int, val screenMinutes: Int, val minutes: Map<String, Int>) {
    companion object {
        /** Query locally on demand. Only packages chosen for goals enter the result. */
        fun read(context: Context, packages: Set<String>): DailyUsage? {
            val now = System.currentTimeMillis()
            val midnight = Calendar.getInstance().apply {
                timeInMillis = now
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val start = midnight.timeInMillis
            midnight.add(Calendar.DAY_OF_MONTH, -1)
            val screen = PhoneInactivity(context).events(midnight.timeInMillis, now) ?: return null
            val unlocks = screen.count { it.wallMillis >= start && it.kind == InactivityKind.UNLOCKED }
            val screenMinutes = (activeScreenMillis(screen, start, now) / 60_000).toInt()
            if (packages.isEmpty()) return DailyUsage(unlocks, screenMinutes, emptyMap())
            val manager = context.getSystemService(UsageStatsManager::class.java)
            val history = if (Build.VERSION.SDK_INT >= 35) {
                manager.queryEvents(UsageEventsQuery.Builder(midnight.timeInMillis, now)
                    .setPackageNames(*(packages + "android").toTypedArray())
                    .setEventTypes(UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED,
                        UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP)
                    .build())
            } else manager.queryEvents(midnight.timeInMillis, now)
            if (history == null) return null
            val active = mutableMapOf<String, MutableSet<String>>()
            val totals = mutableMapOf<String, Long>()
            var cursor = start
            fun advance(time: Long) {
                val end = time.coerceIn(start, now)
                val delta = (end - cursor).coerceAtLeast(0L)
                for ((pkg, activities) in active) {
                    if (activities.isNotEmpty()) totals[pkg] = totals.getOrDefault(pkg, 0L) + delta
                }
                cursor = maxOf(cursor, end)
            }
            val event = UsageEvents.Event()
            while (history.hasNextEvent()) {
                history.getNextEvent(event)
                val reset = event.eventType == UsageEvents.Event.DEVICE_SHUTDOWN ||
                    event.eventType == UsageEvents.Event.DEVICE_STARTUP
                if (!reset && event.packageName !in packages) continue
                advance(event.timeStamp)
                if (reset) active.clear()
                else {
                    val activities = active.getOrPut(event.packageName) { mutableSetOf() }
                    when (event.eventType) {
                        UsageEvents.Event.ACTIVITY_RESUMED -> activities.add(event.className.orEmpty())
                        UsageEvents.Event.ACTIVITY_PAUSED -> activities.remove(event.className.orEmpty())
                    }
                }
            }
            advance(now)
            return DailyUsage(unlocks, screenMinutes, packages.associateWith { (totals.getOrDefault(it, 0L) / 60_000).toInt() })
        }
    }
}

/** Counts unlocked, interactive intervals once, regardless of the foreground app. */
internal fun activeScreenMillis(events: List<InactivityEvent>, start: Long, end: Long): Long {
    var interactive = false
    var unlocked = false
    var cursor = start
    var total = 0L
    for (event in events) {
        if (event.wallMillis > end) break
        val next = maxOf(cursor, event.wallMillis)
        if (interactive && unlocked) total += next - cursor
        cursor = next
        when (event.kind) {
            InactivityKind.SCREEN_ON -> interactive = true
            InactivityKind.SCREEN_OFF -> interactive = false
            InactivityKind.LOCKED -> unlocked = false
            InactivityKind.UNLOCKED -> unlocked = true
            InactivityKind.STARTUP, InactivityKind.SHUTDOWN -> {
                interactive = false
                unlocked = false
            }
        }
    }
    return total + if (interactive && unlocked) end - cursor else 0L
}
