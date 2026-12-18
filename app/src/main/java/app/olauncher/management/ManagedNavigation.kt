package app.olauncher.management

import android.app.Activity
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.UserManager
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import app.olauncher.R

/** Preserve ordinary navigation and the lock screen while removing Android Overview. */
@RequiresApi(28)
internal class ManagedNavigation(private val context: Context) {
    private val policy = context.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(context, BoringDeviceAdmin::class.java)
    private val prefs get() = context.getSharedPreferences("boring_enrollment", Context.MODE_PRIVATE)
    private val activityManager = context.getSystemService(ActivityManager::class.java)
    val available get() = policy.isDeviceOwnerApp(context.packageName) &&
        context.getSystemService(UserManager::class.java).isUserUnlocked &&
        prefs.contains("recovery_digest") && !prefs.contains("origin")
    private val enabled get() = available && !prefs.getBoolean("releasing_navigation", false)

    fun refreshPackages() {
        if (!enabled) return
        // Keep system components, dialers and newly installed apps usable. Suspensions are
        // enforced independently by Android even if an install event arrives late.
        // Some system launchers can still open their Overview task from a keyboard
        // app-switch event. Keep Settings' low-priority fallback Home available.
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val otherLaunchers = context.packageManager.queryIntentActivities(home, 0)
            .filter { it.priority >= 0 && it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { it.activityInfo.packageName } - context.packageName
        val blocked = ManagedLease(context).tracked().toSet() + otherLaunchers
        val allowed = context.packageManager.getInstalledApplications(0)
            .map { it.packageName }.filterNot { it in blocked }.toTypedArray()
        if (context.packageName in allowed && policy.getLockTaskPackages(admin).toSet() != allowed.toSet()) {
            policy.setLockTaskPackages(admin, allowed)
        }
    }

    fun enter(activity: Activity) {
        if (!enabled || context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        try {
            // Recover even if the process was interrupted between the two policy calls.
            if (prefs.getBoolean(RESTORE_PENDING, false)) {
                refreshPackages()
                prefs.edit().remove(RESTORE_PENDING).apply()
            }
            if (activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) return
            refreshPackages()
            check(policy.isLockTaskPermitted(context.packageName))
            policy.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_HOME or
                DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD or DevicePolicyManager.LOCK_TASK_FEATURE_NOTIFICATIONS or
                DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO)
            activity.startLockTask()
        } catch (error: RuntimeException) {
            Log.w("ManagedNavigation", "Could not start managed navigation", error)
            Toast.makeText(context, R.string.recents_failed, Toast.LENGTH_LONG).show()
        }
    }

    /** Android finishes managed tasks when their package leaves the lock-task list.
     * Keep Home and non-launchable services available, then restore the exact prior policy.
     * Never stop lock task, suspend apps, or change any saved block rules.
     */
    fun closeAppTasks(targets: Set<String>): Boolean {
        if (!enabled || activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_LOCKED) return false
        return try {
            val original = policy.getLockTaskPackages(admin)
            if (context.packageName !in original) return false
            val keep = original.filter { it == context.packageName || it !in targets }.toTypedArray()
            if (keep.size == original.size) return true
            if (!prefs.edit().putBoolean(RESTORE_PENDING, true).commit()) return false
            try {
                policy.setLockTaskPackages(admin, keep)
                check(policy.getLockTaskPackages(admin).toSet() == keep.toSet())
            } finally {
                policy.setLockTaskPackages(admin, original)
                check(policy.getLockTaskPackages(admin).toSet() == original.toSet())
                prefs.edit().remove(RESTORE_PENDING).apply()
            }
            true
        } catch (error: RuntimeException) {
            Log.w("ManagedNavigation", "Could not clear app tasks", error)
            false
        }
    }

    fun clear() {
        if (!available) return
        // Removing the allowlist ends lock task mode even after the Home activity was recreated.
        policy.setLockTaskPackages(admin, emptyArray())
        policy.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS)
    }

    companion object {
        private const val RESTORE_PENDING = "restore_task_packages"

        fun refreshAfterChange(context: Context) {
            if (Build.VERSION.SDK_INT >= 28) {
                try { ManagedNavigation(context).refreshPackages() }
                catch (error: RuntimeException) { Log.w("ManagedNavigation", "Could not refresh permitted apps", error) }
            }
        }
    }
}
