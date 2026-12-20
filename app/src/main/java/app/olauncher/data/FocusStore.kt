package app.olauncher.data

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

class FocusStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("boring_forest", 0)
    private val phone = PhoneInactivity(context)
    private var readyAfterElapsed = 0L
    fun deferUntilEventsSettle() { readyAfterElapsed = SystemClock.elapsedRealtime() + 1_200 }
    var status = TrackingStatus.NEEDS_PERMISSION
        private set
    val monitoringEnabled get() = prefs.getBoolean("monitoring_enabled", true)
    internal val gridSeed get() = prefs.getLong("grid_seed", 0L)
    private val boot get() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
    private fun flag(name: String): Boolean? = when (prefs.getInt(name, -1)) { 0 -> false; 1 -> true; else -> null }

    private fun read(): FocusSession {
        val schema = prefs.getInt("schema", 0)
        // Earlier builds saved a cumulative total spanning multiple unlocks.
        if (schema != 5) return FocusSession()
        val previousMinutes = prefs.getInt("break_minutes", 60)
        return FocusSession(
            gridSeed = gridSeed,
            blockStart = prefs.getLong("block_start",0L).takeIf { it > 0 },
            earnedMillis = FocusSession.migrateProgress(prefs.getLong("earned", 0), previousMinutes),
            cursorWall = prefs.getLong("cursor", 0),
            interactive = flag("interactive"), locked = flag("locked"),
            checkedWall = prefs.getLong("checked_wall", 0), checkedElapsed = prefs.getLong("checked_elapsed", 0),
            bootCount = prefs.getInt("boot", -1), trackingAvailable = prefs.getBoolean("available", false),
            verificationLost = prefs.getBoolean("uncertain", false))
    }

    internal fun savedSession() = read()

    fun current(): FocusSession {
        val old = read()
        val wall = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val currentBoot = boot
        status = phone.access()
        if (!monitoringEnabled) return old
        if (!old.running) {
            if (status != TrackingStatus.READY) return old
            return save(old.resume(wall, elapsed, currentBoot, phone.interactive, phone.locked))
        }
        // Screen/keyguard events may reach UsageStats shortly after the activity resumes.
        // Show the saved paused state first, then reconcile once after the event stream settles.
        if (status == TrackingStatus.READY && elapsed < readyAfterElapsed) return old
        var events = emptyList<InactivityEvent>()
        if (status == TrackingStatus.READY && old.canReplay(wall, elapsed, currentBoot)) {
            val history = phone.events(old.cursorWall, wall, old)
            if (history == null) status = TrackingStatus.UNAVAILABLE else events = history
        }
        val completions = mutableMapOf<Long,Long?>()
        old.newlyQualifiedAt(prefs.getInt("break_minutes", 60))?.let { completions[it] = null }
        val updated = old.reconcileRanges(events, wall, elapsed, currentBoot, status == TrackingStatus.READY,
            phone.interactive, phone.locked) { start, end -> completions[end] = start }
        if (updated != old || completions.isNotEmpty()) save(updated, completions = completions)
        return updated
    }

    private fun completionTimes() = prefs.getStringSet("completed_breaks", emptySet()).orEmpty()
        .mapNotNull { it.toLongOrNull() }

    internal fun restartToday(now: Long) {
        val start = dayStarts(now, 0).first()
        val previous = completionTimes().filter { it < start }.mapTo(mutableSetOf()) { it.toString() }
        val edit = prefs.edit().putStringSet("completed_breaks", previous)
        completionTimes().filter { it >= start }.forEach { edit.remove("range_$it") }
        check(edit.commit())
        val fresh = FocusSession()
        save(if (monitoringEnabled && phone.access() == TrackingStatus.READY)
            fresh.resume(now, SystemClock.elapsedRealtime(), boot, phone.interactive, phone.locked)
            else fresh)
    }

    // Called on IO. Older versions only saved ends. Never present reconstructed starts as exact.
    internal fun todayRanges(now: Long): List<StreakRange> {
        val ends = todayCompletions(completionTimes(), now).sorted()
        val missing = ends.filterNot { prefs.contains("range_$it") }
        val events = if (missing.isEmpty()) emptyList() else
            phone.events(dayStarts(now,1).last(),now).orEmpty()
        return ends.map { end ->
            val exact = prefs.getLong("range_$end",0L).takeIf { it in 1 until end }
            val start = exact ?: estimateStart(events,end)
            StreakRange(start,end,exact == null && start != null)
        }
    }

    fun completedToday(): Int = todayCompletions(completionTimes(), System.currentTimeMillis()).size

    private fun save(value: FocusSession, enabled: Boolean = monitoringEnabled,
                     completions: Map<Long,Long?> = emptyMap()): FocusSession {
        fun encode(flag: Boolean?) = when (flag) { true -> 1; false -> 0; null -> -1 }
        // Commit the cursor and credit together so replay after a restart is idempotent.
        val editor = prefs.edit().putInt("break_minutes", FocusSession.GRID_MINUTES)
        if (completions.isNotEmpty()) {
            val cutoff = value.checkedWall - 32L * 86400000
            val today = (completionTimes() + completions.keys).filter { it >= cutoff }
            completionTimes().filter { it < cutoff }.forEach { editor.remove("range_$it") }
            completions.forEach { (end,start) -> if (start != null) editor.putLong("range_$end",start) }
            editor.putStringSet("completed_breaks", today.mapTo(mutableSetOf()) { it.toString() })
        }
        check(editor.putInt("schema", 5).putBoolean("monitoring_enabled", enabled).remove("target").remove("completion")
            .putLong("grid_seed", value.gridSeed).putLong("block_start",value.blockStart ?: 0L)
            .putLong("earned", value.earnedMillis).putLong("cursor", value.cursorWall)
            .putInt("interactive", encode(value.interactive)).putInt("locked", encode(value.locked))
            .putLong("checked_wall", value.checkedWall).putLong("checked_elapsed", value.checkedElapsed)
            .putInt("boot", value.bootCount).putBoolean("available", value.trackingAvailable)
            .putBoolean("uncertain", value.verificationLost)
            .commit()) { "Could not save phone-away progress." }
        return value
    }

    internal fun warningForLaunch(): Long? {
        if (!monitoringEnabled || phone.locked || !phone.interactive) return null
        readyAfterElapsed = 0
        return current().warningForLaunch()
    }

    fun setMonitoring(enabled: Boolean) {
        if (enabled == monitoringEnabled) return
        if (enabled) {
            save(read().pause(), true)
            current()
        } else {
            readyAfterElapsed = 0
            save(current().pause(), false)
        }
    }
}
