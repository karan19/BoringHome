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
    val enabled get() = available && prefs.getBoolean("disable_recents", true)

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
        if (context.packageName in allowed) policy.setLockTaskPackages(admin, allowed)
    }

    fun enter(activity: Activity) {
        if (!enabled || activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE ||
            context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        try {
            refreshPackages()
            check(policy.isLockTaskPermitted(context.packageName))
            policy.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_HOME or
                DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD or DevicePolicyManager.LOCK_TASK_FEATURE_NOTIFICATIONS or
                DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO)
            activity.startLockTask()
        } catch (error: RuntimeException) {
            Log.w("ManagedNavigation", "Could not start managed navigation", error)
            prefs.edit().putBoolean("disable_recents", false).apply()
            Toast.makeText(context, R.string.recents_failed, Toast.LENGTH_LONG).show()
        }
    }

    fun setEnabled(activity: Activity, enable: Boolean) {
        check(available && prefs.edit().putBoolean("disable_recents", enable).commit())
        if (enable) enter(activity) else clear()
    }

    fun clear() {
        if (!available) return
        // Removing the allowlist ends lock task mode even after the Home activity was recreated.
        policy.setLockTaskPackages(admin, emptyArray())
        policy.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS)
    }

    companion object {
        fun refreshAfterChange(context: Context) {
            if (Build.VERSION.SDK_INT >= 28) {
                try { ManagedNavigation(context).refreshPackages() }
                catch (error: RuntimeException) { Log.w("ManagedNavigation", "Could not refresh permitted apps", error) }
            }
        }
    }
}
