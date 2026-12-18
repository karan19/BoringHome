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
            earnedMillis = FocusSession.migrateProgress(prefs.getLong("earned", 0), previousMinutes),
            interruptedMillis = FocusSession.migrateProgress(prefs.getLong("interrupted", 0), previousMinutes),
            unlockWall = prefs.getLong("unlock_wall", 0),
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
            val history = phone.events(old.cursorWall, wall)
            if (history == null) status = TrackingStatus.UNAVAILABLE else events = history
        }
        val completions = mutableSetOf<Long>()
        old.newlyQualifiedAt(prefs.getInt("break_minutes", 60))?.let { completions.add(it) }
        val updated = old.reconcile(events, wall, elapsed, currentBoot, status == TrackingStatus.READY,
            phone.interactive, phone.locked) { completions.add(it) }
        if (updated != old || completions.isNotEmpty()) save(updated, completions = completions)
        return updated
    }

    private fun completionTimes() = prefs.getStringSet("completed_breaks", emptySet()).orEmpty()
        .mapNotNull { it.toLongOrNull() }

    internal fun restartToday(now: Long) {
        val start = dayStarts(now, 0).first()
        val previous = completionTimes().filter { it < start }.mapTo(mutableSetOf()) { it.toString() }
        check(prefs.edit().putStringSet("completed_breaks", previous).commit())
        val fresh = FocusSession()
        save(if (monitoringEnabled && phone.access() == TrackingStatus.READY)
            fresh.resume(now, SystemClock.elapsedRealtime(), boot, phone.interactive, phone.locked)
            else fresh)
    }

    internal fun savedBreaks() = completionTimes()

    fun completedToday(): Int = todayCompletions(completionTimes(), System.currentTimeMillis()).size

    private fun save(value: FocusSession, enabled: Boolean = monitoringEnabled,
                     completions: Set<Long> = emptySet()): FocusSession {
        fun encode(flag: Boolean?) = when (flag) { true -> 1; false -> 0; null -> -1 }
        // Commit the cursor and credit together so replay after a restart is idempotent.
        val editor = prefs.edit().putInt("break_minutes", FocusSession.GRID_MINUTES)
        if (completions.isNotEmpty()) {
            val today = (completionTimes() + completions).filter { it >= value.checkedWall - 32L * 86400000 }
            editor.putStringSet("completed_breaks", today.mapTo(mutableSetOf()) { it.toString() })
        }
        check(editor.putInt("schema", 5).putBoolean("monitoring_enabled", enabled).remove("target").remove("completion")
            .putLong("grid_seed", value.gridSeed)
            .putLong("earned", value.earnedMillis).putLong("cursor", value.cursorWall)
            .putLong("interrupted", value.interruptedMillis).putLong("unlock_wall", value.unlockWall)
            .putInt("interactive", encode(value.interactive)).putInt("locked", encode(value.locked))
            .putLong("checked_wall", value.checkedWall).putLong("checked_elapsed", value.checkedElapsed)
            .putInt("boot", value.bootCount).putBoolean("available", value.trackingAvailable)
            .putBoolean("uncertain", value.verificationLost)
            .commit()) { "Could not save phone-away progress." }
        return value
    }

    /** Home and the wallpaper can reconcile the same unlock before USER_PRESENT. */
    fun takeWarning(): Long? {
        if (!monitoringEnabled || phone.locked || !phone.interactive) return null
        val session = current()
        val earned = session.warningAt(System.currentTimeMillis()) ?: return null
        // The first unlock after a completion includes its reads even at exactly 50:00.
        // Further quick reopens after Keep streak retain the normal grace period.
        val passes = earned / FocusSession.BLOCK_MILLIS
        val shown = prefs.getLong("reads_seed", -1) == session.gridSeed &&
            prefs.getLong("reads_passes", 0) >= passes
        save(session.copy(interruptedMillis = 0))
        if (shown && !FocusSession.shouldWarn(earned)) return null
        prefs.edit().putLong("reads_seed", session.gridSeed).putLong("reads_passes", passes).apply()
        return earned
    }

    fun keepOnScreenOff(earned: Long, seed: Long) {
        if (!monitoringEnabled || phone.interactive || phone.access() != TrackingStatus.READY) return
        // The time spent reading the warning earns no credit.
        save(FocusSession(earnedMillis = earned, gridSeed = seed).resume(
            System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot, false, phone.locked))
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
