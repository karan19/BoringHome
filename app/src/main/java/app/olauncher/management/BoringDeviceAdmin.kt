package app.olauncher.management

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import app.olauncher.MainActivity

/** Only fully managed devices receive these policies. Normal Home installation stays a trial. */
class BoringDeviceAdmin : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        ensureManagedHome(context)
    }

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        super.onProfileProvisioningComplete(context, intent)
        provision(context, intent)
    }

    companion object {
        fun provision(context: Context, intent: Intent): Boolean {
            val policy = context.getSystemService(DevicePolicyManager::class.java)
            if (!policy.isDeviceOwnerApp(context.packageName)) return false
            @Suppress("DEPRECATION")
            val extras = intent.getParcelableExtra<android.os.PersistableBundle>(
                DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE) ?: return false
            val digest = extras.getString("recovery_digest") ?: return false
            if (!digest.matches(Regex("[0-9a-f]{64}"))) return false
            val origin = extras.getString("manager_origin")
            val token = extras.getString("device_token")
            if (origin == null && token == null) {
                val prefs = context.getSharedPreferences("boring_enrollment", Context.MODE_PRIVATE)
                if (!prefs.edit().putString("recovery_digest", digest).remove("origin").remove("token").commit()) return false
            } else {
                if (origin == null || token == null || !ApprovalClient(context).configure(origin, token, digest)) return false
                extras.getString("knox_license")?.let { InstallPolicy(context).configureLicense(it) }
            }
            return ensureManagedHome(context)
        }

        // Optional private release asset for USB enrollment. Android verifies the APK signature.
        // Seed once so removing a rule with the admin code survives a launcher restart.
        private fun seedOfflineRules(context: Context): Boolean {
            val prefs = context.getSharedPreferences("boring_enrollment", Context.MODE_PRIVATE)
            if (prefs.contains("recovery_digest")) return true
            val raw = try {
                context.assets.open("offline-enrollment.json").bufferedReader().use { it.readText() }
            } catch (_: java.io.FileNotFoundException) { return true }
            val config = org.json.JSONObject(raw)
            val digest = config.getString("recovery_digest")
            if (!digest.matches(Regex("[0-9a-f]{64}"))) return false
            val apps = config.getJSONArray("blocked_apps")
            val leases = ManagedLease(context)
            for (i in 0 until apps.length()) if (!leases.blockUse(apps.getString(i))) return false
            return prefs.edit().putString("recovery_digest", digest).commit()
        }

        fun ensureManagedHome(context: Context): Boolean {
            val policy = context.getSystemService(DevicePolicyManager::class.java)
            if (!policy.isDeviceOwnerApp(context.packageName)) return false
            val admin = ComponentName(context, BoringDeviceAdmin::class.java)
            if (!seedOfflineRules(context)) return false
            val filter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            policy.addPersistentPreferredActivity(admin, filter, ComponentName(context, MainActivity::class.java))
            policy.setUninstallBlocked(admin, context.packageName, true)
            val leases = ManagedLease(context)
            leases.tracked().forEach { leases.reconcile(it) }
            RuleSyncWorker.schedule(context)
            return true
        }
    }
}
