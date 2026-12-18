package app.olauncher.management

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import app.olauncher.data.TrialApps

/** Device-protected records allow revocation on locked boot, before an employee signs in. */
internal class ManagedLease(private val context: Context) {
    private val policy = context.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(context, BoringDeviceAdmin::class.java)
    private val store = context.createDeviceProtectedStorageContext().getSharedPreferences("managed_lease", 0)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val boot get() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    private val installs = InstallPolicy(context)
    private enum class Target { ABSENT, INSTALLED, PROTECTED }
    private fun target(pkg: String): Target {
        if (!policy.isDeviceOwnerApp(context.packageName) || pkg == context.packageName ||
            pkg in TrialApps.essentials || pkg == context.getSystemService(TelecomManager::class.java).defaultDialerPackage ||
            policy.activeAdmins.orEmpty().any { it.packageName == pkg }) return Target.PROTECTED
        return try {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            if (info.flags and ApplicationInfo.FLAG_SYSTEM == 0) Target.INSTALLED else Target.PROTECTED
        } catch (_: PackageManager.NameNotFoundException) { Target.ABSENT }
    }

    fun canGrant(pkg: String): Boolean = when (target(pkg)) {
        Target.ABSENT -> installs.available
        Target.INSTALLED -> true
        Target.PROTECTED -> false
    }

    /** An unavailable OEM feature never counts as confirmation of an install policy. */
    private fun apply(pkg: String, allowed: Boolean): Boolean {
        val target = target(pkg)
        if (target == Target.PROTECTED) return false
        val everManagedInstall = store.getBoolean("install:$pkg", false)
        val requireInstallRule = installs.available || everManagedInstall || target == Target.ABSENT
        val suspendedOk = target != Target.INSTALLED || policy.setPackagesSuspended(admin, arrayOf(pkg), !allowed).isEmpty()
        if (!suspendedOk && allowed) return false
        if (!requireInstallRule) return suspendedOk
        if (!installs.available) return false
        if (!store.edit().putBoolean("install:$pkg", true).commit()) return false
        return installs.setAllowed(pkg, allowed) && suspendedOk
    }

    fun releaseRule(pkg: String): Boolean {
        if (store.getBoolean("install:$pkg", false) && !installs.setAllowed(pkg, true)) return false
        val dailyBlock = pkg in SharedViewLimit.managedApps && SharedViewLimit(context).mustSuspend(pkg)
        if (dailyBlock) SharedViewLimit(context).reconcile()
        if (target(pkg) == Target.INSTALLED && policy.setPackagesSuspended(admin, arrayOf(pkg), dailyBlock).isNotEmpty()) return false
        alarms.cancel(alarm(pkg))
        alarms.cancel(alarm(pkg, backup = true))
        return store.edit().remove("local:$pkg").remove("track:$pkg").remove("until:$pkg").remove("install:$pkg").remove("boot:$pkg").commit()
    }

    private fun alarm(pkg: String, backup: Boolean = false): PendingIntent {
        val action = if (backup) LeaseReceiver.AUDIT else LeaseReceiver.EXPIRE
        val intent = Intent(context, LeaseReceiver::class.java).setAction(action)
            .setData(Uri.fromParts("package", pkg, null))
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun reconcile(pkg: String): Boolean {
        if (store.getBoolean("local:$pkg", false)) {
            return when (target(pkg)) {
                Target.ABSENT -> true
                Target.INSTALLED -> policy.setPackagesSuspended(admin, arrayOf(pkg), true).isEmpty()
                Target.PROTECTED -> false
            }
        }
        if (target(pkg) == Target.PROTECTED) return false
        val deadline = store.getLong("until:$pkg", 0)
        val valid = boot >= 0 && store.getInt("boot:$pkg", -1) == boot && SystemClock.elapsedRealtime() < deadline
        if (valid && scheduleExpiry(pkg, deadline)) return true
        if (!apply(pkg, false)) return false
        store.edit().remove("until:$pkg").remove("boot:$pkg").apply()
        alarms.cancel(alarm(pkg))
        alarms.cancel(alarm(pkg, backup = true))
        return true
    }

    private fun scheduleExpiry(pkg: String, deadline: Long): Boolean {
        if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) return false
        return try {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline + 1000, alarm(pkg, backup = true))
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, alarm(pkg))
            true
        } catch (_: SecurityException) { false }
    }

    fun track(pkg: String): Boolean {
        if (!policy.isDeviceOwnerApp(context.packageName) || pkg in TrialApps.essentials ||
            pkg == context.packageName || !pkg.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))) return false
        if (!store.edit().putBoolean("track:$pkg",true).commit()) return false
        return reconcile(pkg)
    }

    fun applyAndReport(pkg: String): String {
        if (target(pkg) == Target.PROTECTED) return "protected_app"
        val applied = track(pkg)
        if (!applied) {
            return if (target(pkg) == Target.ABSENT && !installs.available) "install_unsupported" else "failed"
        }
        val active = boot >= 0 && boot == store.getInt("boot:$pkg", -1) &&
            SystemClock.elapsedRealtime() < store.getLong("until:$pkg", 0)
        return when {
            active -> "temporary_access"
            installs.available -> "install_blocked"
            else -> "use_blocked"
        }
    }

    fun blockUse(pkg: String): Boolean {
        if (pkg == "com.android.vending" || app.olauncher.data.PlayStorePackage.parse(pkg) != pkg ||
            target(pkg) == Target.PROTECTED) return false
        if (!store.edit().putBoolean("local:$pkg", true).putBoolean("track:$pkg", true).commit()) return false
        return reconcile(pkg)
    }

    fun tracked() = store.all.keys.filter { it.startsWith("track:") }.map { it.removePrefix("track:") }

    fun grant(pkg: String, deadline: Long): Boolean {
        if (pkg in SharedViewLimit.managedApps && SharedViewLimit(context).mustSuspend(pkg)) return false
        val remaining = deadline - SystemClock.elapsedRealtime()
        if (remaining !in 1L..900_000L || !store.getBoolean("track:$pkg",false) || !canGrant(pkg) || boot < 0) return false
        if (!scheduleExpiry(pkg, deadline)) return false
        if (!store.edit().putInt("boot:$pkg",boot).putLong("until:$pkg",deadline).commit()) return false
        if (try { apply(pkg, true) } catch (_: SecurityException) { false }) return true
        store.edit().remove("until:$pkg").commit()
        reconcile(pkg)
        return false
    }
}

class LeaseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val leases = ManagedLease(context)
        val pkg = intent.data?.schemeSpecificPart
        if (pkg == null || pkg in SharedViewLimit.managedApps) SharedViewLimit(context).reconcile()
        if (pkg != null) {
            if (pkg in leases.tracked()) leases.reconcile(pkg)
            if (intent.action == Intent.ACTION_PACKAGE_ADDED || intent.action == Intent.ACTION_PACKAGE_REMOVED) {
                ManagedNavigation.refreshAfterChange(context)
            }
        } else {
            leases.tracked().forEach { leases.reconcile(it) }
            if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                ManagedNavigation.refreshAfterChange(context)
            }
        }
    }
    companion object {
        const val EXPIRE = "app.olauncher.EXPIRE_MANAGED_ACCESS"
        const val AUDIT = "app.olauncher.CHECK_MANAGED_ACCESS"
    }
}
