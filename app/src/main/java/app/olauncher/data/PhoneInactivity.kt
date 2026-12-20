package app.olauncher.data

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process

enum class TrackingStatus { READY, NEEDS_PERMISSION, UNSUPPORTED, UNAVAILABLE }

internal fun scoreExemptions(context: Context): Set<String> {
    val home = context.getSharedPreferences("boring_trial", 0)
    val slots = HomeFolder.essentialPackages { home.getString(it, null) }
    val dialer = context.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage
    return excludedFromScore(dialer, slots) + context.packageName
}

internal fun usageSignal(type: Int): Signal? = when (type) {
    UsageEvents.Event.ACTIVITY_RESUMED -> Signal.RESUME
    UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> Signal.PAUSE
    UsageEvents.Event.SCREEN_INTERACTIVE -> Signal.ON
    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> Signal.OFF
    UsageEvents.Event.KEYGUARD_SHOWN -> Signal.LOCK
    UsageEvents.Event.KEYGUARD_HIDDEN -> Signal.UNLOCK
    UsageEvents.Event.DEVICE_STARTUP, UsageEvents.Event.DEVICE_SHUTDOWN -> Signal.RESET
    else -> null
}

/** Only streak reconciliation needs app transitions. Return no package names to callers. */
class PhoneInactivity(private val context: Context) {
    val interactive get() = context.getSystemService(PowerManager::class.java).isInteractive
    val locked get() = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    fun access(): TrackingStatus {
        if (Build.VERSION.SDK_INT < 28) return TrackingStatus.UNSUPPORTED
        val ops = context.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return if (mode == AppOpsManager.MODE_ALLOWED) TrackingStatus.READY else TrackingStatus.NEEDS_PERMISSION
    }

    fun events(start: Long, end: Long, focus: FocusSession? = null): List<InactivityEvent>? {
        if (access() != TrackingStatus.READY || end < start) return null
        return try {
            val manager = context.getSystemService(UsageStatsManager::class.java)
            val screenTypes = intArrayOf(UsageEvents.Event.SCREEN_INTERACTIVE,
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN,
                UsageEvents.Event.KEYGUARD_HIDDEN, UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP)
            val types = if (focus == null) screenTypes else screenTypes + intArrayOf(
                UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED)
            val history = if (Build.VERSION.SDK_INT >= 35)
                manager.queryEvents(UsageEventsQuery.Builder(start, end).setEventTypes(*types).build())
            else manager.queryEvents(start, end)
            if (history == null) return null
            val replay = FocusReplay(start, focus, if (focus != null) scoreExemptions(context) else emptySet())
            val event = UsageEvents.Event()
            while (history.hasNextEvent()) {
                history.getNextEvent(event)
                val signal = usageSignal(event.eventType) ?: continue
                replay.event(event.timeStamp, signal, WebsitePolicy.usagePackage(event.packageName, event.className, context.packageName) ?: OTHER, event.className.orEmpty())
            }
            replay.finish(end)
        } catch (_: Exception) { null }
    }
}
