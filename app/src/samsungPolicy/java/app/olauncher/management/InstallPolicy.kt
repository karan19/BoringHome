package app.olauncher.management

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.samsung.android.knox.EnterpriseDeviceManager
import com.samsung.android.knox.license.KnoxEnterpriseLicenseManager

/** Compiled against the administrator-supplied official Knox SDK for a licensed Samsung deployment. */
internal class InstallPolicy(private val context: Context) {
    val available: Boolean get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true) &&
        context.checkSelfPermission("com.samsung.android.knox.permission.KNOX_APP_MGMT") == PackageManager.PERMISSION_GRANTED

    fun configureLicense(key: String) {
        if (key.isNotBlank() && Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            KnoxEnterpriseLicenseManager.getInstance(context).activateLicense(key)
        }
    }

    fun setAllowed(pkg: String, allowed: Boolean): Boolean {
        if (!available) return false
        return try {
            val policy = EnterpriseDeviceManager.getInstance(context).applicationPolicy
            if (allowed) policy.setApplicationInstallationEnabled(pkg)
            else policy.setApplicationInstallationDisabled(pkg)
            policy.getApplicationInstallationEnabled(pkg) == allowed
        } catch (_: RuntimeException) { false }
    }
}
