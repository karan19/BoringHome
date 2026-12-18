package app.olauncher.management

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.os.Build
import app.olauncher.data.PauseApp
import app.olauncher.data.activePause

internal class AdaptivePause(private val context: Context) {
    private val prefs = context.createDeviceProtectedStorageContext().getSharedPreferences("adaptive_pause",0)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val alarm get() = PendingIntent.getBroadcast(context, 17,
        Intent(context,LeaseReceiver::class.java).setAction("app.olauncher.ADAPTIVE_END"),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val enabled get() = prefs.getBoolean("enabled",true)
    val until get() = prefs.getLong("end",0)
    val active get() = if (enabled) activePause(prefs.getString("pkg",null),
        prefs.getLong("start",0),until,System.currentTimeMillis()) else null

    val canExpire get() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    private fun arm(end: Long): Boolean {
        if (!canExpire) return false
        return try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,end,alarm)
            true
        } catch (_: SecurityException) { false }
    }

    fun start(app: PauseApp, minutes: Int, now: Long): Boolean {
        val policy = context.getSystemService(DevicePolicyManager::class.java)
        if (Build.VERSION.SDK_INT < 28 || !enabled || active != null || !policy.isDeviceOwnerApp(context.packageName) ||
            ApprovalClient(context).configured || app.pkg in ManagedLease(context).tracked()) return false
        val end = now + minutes * 60000L
        if (activePause(app.pkg,now,end,now) != app) return false
        val limits = SharedViewLimit(context)
        if (limits.mustSuspend(app.pkg) || runCatching { context.packageManager.isPackageSuspended(app.pkg) }.getOrDefault(true)) return false
        if (!arm(end)) return false
        if (!prefs.edit().putString("pkg",app.pkg).putLong("start",now).putLong("end",end).commit()) {
            clear()
            return false
        }
        limits.reconcile()
        if (active != app || !runCatching { context.packageManager.isPackageSuspended(app.pkg) }.getOrDefault(false)) {
            stop()
            return false
        }
        return true
    }

    fun refresh() {
        if (!prefs.contains("pkg")) return
        if (active == null || !arm(until)) clear()
    }

    fun clear() {
        prefs.edit().remove("pkg").remove("start").remove("end").commit()
        alarms.cancel(alarm)
    }

    fun stop(allowFuture: Boolean = enabled) {
        prefs.edit().putBoolean("enabled",allowFuture).commit()
        clear()
        SharedViewLimit(context).reconcile()
    }
}
