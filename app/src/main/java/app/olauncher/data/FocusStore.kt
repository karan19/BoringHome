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
    private val boot get() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
    private fun flag(name: String): Boolean? = when (prefs.getInt(name, -1)) { 0 -> false; 1 -> true; else -> null }

    private fun read(): FocusSession {
        val schema = prefs.getInt("schema", 0)
        // Earlier builds saved a cumulative total spanning multiple unlocks.
        if (schema != 5) return FocusSession()
        return FocusSession(
            earnedMillis = prefs.getLong("earned", 0),
            cursorWall = prefs.getLong("cursor", 0),
            interactive = flag("interactive"), locked = flag("locked"),
            checkedWall = prefs.getLong("checked_wall", 0), checkedElapsed = prefs.getLong("checked_elapsed", 0),
            bootCount = prefs.getInt("boot", -1), trackingAvailable = prefs.getBoolean("available", false),
            verificationLost = prefs.getBoolean("uncertain", false))
    }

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
        val updated = old.reconcile(events, wall, elapsed, currentBoot, status == TrackingStatus.READY,
            phone.interactive, phone.locked)
        if (updated != old) save(updated)
        return updated
    }

    private fun save(value: FocusSession, enabled: Boolean = monitoringEnabled): FocusSession {
        fun encode(flag: Boolean?) = when (flag) { true -> 1; false -> 0; null -> -1 }
        check(prefs.edit().putInt("schema", 5).putBoolean("monitoring_enabled", enabled).remove("target").remove("completion")
            .putLong("earned", value.earnedMillis).putLong("cursor", value.cursorWall)
            .putInt("interactive", encode(value.interactive)).putInt("locked", encode(value.locked))
            .putLong("checked_wall", value.checkedWall).putLong("checked_elapsed", value.checkedElapsed)
            .putInt("boot", value.bootCount).putBoolean("available", value.trackingAvailable)
            .putBoolean("uncertain", value.verificationLost)
            .commit()) { "Could not save phone-away progress." }
        return value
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
