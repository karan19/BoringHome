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

/** Reads only screen/keyguard events. No app names, message contents, or network transmission. */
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

    fun events(start: Long, end: Long): List<InactivityEvent>? {
        if (access() != TrackingStatus.READY || end < start) return null
        return try {
            val manager = context.getSystemService(UsageStatsManager::class.java)
            val history = if (Build.VERSION.SDK_INT >= 35)
                manager.queryEvents(UsageEventsQuery.Builder(start, end).setEventTypes(
                    UsageEvents.Event.SCREEN_INTERACTIVE, UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                    UsageEvents.Event.KEYGUARD_SHOWN, UsageEvents.Event.KEYGUARD_HIDDEN,
                    UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP).build())
            else {
                @Suppress("DEPRECATION")
                manager.queryEvents(start, end)
            } ?: return null
            val out = ArrayList<InactivityEvent>()
            val event = UsageEvents.Event()
            while (history.hasNextEvent()) {
                history.getNextEvent(event)
                val kind = when (event.eventType) {
                    UsageEvents.Event.SCREEN_INTERACTIVE -> InactivityKind.SCREEN_ON
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> InactivityKind.SCREEN_OFF
                    UsageEvents.Event.KEYGUARD_SHOWN -> InactivityKind.LOCKED
                    UsageEvents.Event.KEYGUARD_HIDDEN -> InactivityKind.UNLOCKED
                    UsageEvents.Event.DEVICE_SHUTDOWN -> InactivityKind.SHUTDOWN
                    UsageEvents.Event.DEVICE_STARTUP -> InactivityKind.STARTUP
                    else -> null
                }
                if (kind != null) out.add(InactivityEvent(event.timeStamp, kind))
            }
            out
        } catch (_: Exception) { null }
    }
}
