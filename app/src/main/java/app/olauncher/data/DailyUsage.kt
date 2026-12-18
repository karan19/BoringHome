package app.olauncher.data

import android.app.usage.UsageEvents
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import app.olauncher.management.SharedViewLimit
import android.os.Build
import org.json.JSONObject
import java.util.concurrent.Executors

/** Only daily totals are persisted. Events and activity names never leave this read. */
internal object UsageHistory {
    private const val STORE = "usage_days"
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var attempted = 0L

    @Synchronized fun schedule(context: Context) {
        val now = System.currentTimeMillis()
        if (now >= attempted && now - attempted < 3600000L) return
        if (PhoneInactivity(context).access() != TrackingStatus.READY) return
        attempted = now
        executor.execute {
            try { load(context, now) } catch (_: RuntimeException) { attempted = 0L }
        }
    }

    private fun encode(day: DailyUsage) = JSONObject()
        .put("unlocks", day.unlocks).put("partial", day.partial)
        .put("rawUnlocks",day.rawUnlocks).put("excludedMillis",day.excludedMillis)
        .put("tipMatched",day.tipMatched)
        .put("times", JSONObject(day.foregroundMillis)).put("first", JSONObject(day.firstAfterUnlock)).toString()

    private fun decode(start: Long, raw: String, legacy: Boolean = false): DailyUsage? {
        val data = JSONObject(raw)
        if (data.has("excludedMillis") == legacy) return null
        val times = data.getJSONObject("times")
        val first = data.getJSONObject("first")
        return DailyUsage(start, data.getInt("unlocks"), times.keys().asSequence().associateWith { times.getLong(it) },
            first.keys().asSequence().associateWith { first.getInt(it) }, data.getBoolean("partial"),data.opt("tipMatched") as? Boolean,
            data.optInt("rawUnlocks",data.getInt("unlocks")), data.optLong("excludedMillis",0L))
    }

    // Older whole-phone summaries cannot identify which unlocks led to nonessential use.
    // Keep them available in history only, outside all scored periods and coaching.
    fun legacyDays(context: Context, today: Long): List<DailyUsage> {
        val prefs = context.getSharedPreferences(STORE,0)
        return dayStarts(today,30).drop(1).mapNotNull { date ->
            prefs.getString(date.toString(),null)?.let { raw -> runCatching { decode(date,raw,true) }.getOrNull() }
        }
    }

    // OEM aggregate intervals can begin in the evening. Keep them separate from calendar days.
    fun broaderTotals(context: Context, start: Long, now: Long): Pair<Long, Map<String, Long>>? {
        val records = context.getSystemService(UsageStatsManager::class.java)
            .queryUsageStats(UsageStatsManager.INTERVAL_MONTHLY, start, now).orEmpty()
            .filter { it.firstTimeStamp >= start && it.totalTimeInForeground > 0 }
        val since = records.minOfOrNull { it.firstTimeStamp } ?: return null
        return since to records.groupBy { it.packageName }.mapValues { (_, rows) -> rows.sumOf { it.totalTimeInForeground } }
    }

    private val lock = Any()

    fun restartToday(context: Context, now: Long): Boolean = synchronized(lock) {
        val today = dayStarts(now, 0).first()
        context.getSharedPreferences(STORE, 0).edit().putLong("reset_$today", now)
            .remove(today.toString()).commit()
    }

    fun load(context: Context, now: Long = System.currentTimeMillis()): List<DailyUsage>? = synchronized(lock) {
        if (PhoneInactivity(context).access() != TrackingStatus.READY) return null
        val prefs = context.getSharedPreferences(STORE, 0)
        val days = dayStarts(now, 31)
        val today = days.first()
        val prior = days.drop(1).take(30)
        val cache = prior.mapNotNull { start ->
            prefs.getString(start.toString(), null)?.let { runCatching { decode(start, it) }.getOrNull() }
        }.associateBy { it.start }.toMutableMap()
        // Seed yesterday's state for midnight-spanning sessions. Query older dates once on first use.
        val last = prefs.getLong("scored_last", 0)
        val depth = if (last == today && cache.isNotEmpty()) 1 else 31
        val starts = days.take(depth + 1).reversed()
        val resets = starts.mapNotNull { start ->
            prefs.getLong("reset_$start", 0).takeIf { it >= start }?.let { start to it }
        }.toMap()
        val reviews = ReviewStore(context)
        val checks = starts.dropLast(1).mapNotNull { start ->
            reviews.check(start)?.let { start to it }
        }.toMap()
        val home = context.getSharedPreferences("boring_trial",0)
        val slots = HomeFolder.essentialPackages { home.getString(it, null) }
        val dialer = context.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage
        val stream = UsageTimeline(starts, resets, checks, excludedFromScore(dialer,slots))
        val manager = context.getSystemService(UsageStatsManager::class.java)
        val events = if (Build.VERSION.SDK_INT >= 35) {
            manager.queryEvents(UsageEventsQuery.Builder(starts.first(), now)
                .setEventTypes(UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.SCREEN_INTERACTIVE, UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                    UsageEvents.Event.KEYGUARD_SHOWN, UsageEvents.Event.KEYGUARD_HIDDEN,
                    UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP).build())
        } else manager.queryEvents(starts.first(), now)
        if (events == null) return null
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val kind = when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> Signal.RESUME
                UsageEvents.Event.ACTIVITY_PAUSED -> Signal.PAUSE
                UsageEvents.Event.SCREEN_INTERACTIVE -> Signal.ON
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> Signal.OFF
                UsageEvents.Event.KEYGUARD_SHOWN -> Signal.LOCK
                UsageEvents.Event.KEYGUARD_HIDDEN -> Signal.UNLOCK
                UsageEvents.Event.DEVICE_STARTUP, UsageEvents.Event.DEVICE_SHUTDOWN -> Signal.RESET
                else -> continue
            }
            stream.event(e.timeStamp, kind, e.packageName ?: OTHER, e.className.orEmpty())
        }
        val fresh = stream.finish(now)
        if (depth > 1) {
            val cutoff = java.util.Calendar.getInstance().apply { timeInMillis = prior.last() }
            SharedViewLimit(context).pruneViews(SharedQuota.day(cutoff))
            if (!prefs.contains("tracking_since")) prefs.edit().putLong("tracking_since", now).apply()
            val editor = prefs.edit()
            for (day in fresh) {
                if (day.start !in prior || cache[day.start]?.partial == false ||
                    (day.partial && prefs.contains(day.start.toString()))) continue
                cache[day.start] = day
                editor.putString(day.start.toString(), encode(day))
            }
            prefs.all.keys.filter { it.removePrefix("reset_").toLongOrNull()?.let { n -> n < prior.last() } == true }.forEach { editor.remove(it) }
            if (fresh.isNotEmpty()) editor.putLong("scored_last", today)
            editor.apply()
        }
        val current = fresh.lastOrNull { it.start == today } ?: return null
        listOf(current) + prior.mapNotNull { cache[it] }
    }
}
