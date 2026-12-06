package app.olauncher.management

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Build
import android.os.Bundle

/** System-only entry point for fully managed setup on Android 12 and later. */
class ManagedSetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (intent.action) {
                DevicePolicyManager.ACTION_GET_PROVISIONING_MODE -> {
                    val allowed = intent.getIntegerArrayListExtra(DevicePolicyManager.EXTRA_PROVISIONING_ALLOWED_PROVISIONING_MODES)
                    val fullyManaged = DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE
                    if (allowed?.contains(fullyManaged) == true) {
                        setResult(RESULT_OK, Intent().putExtra(DevicePolicyManager.EXTRA_PROVISIONING_MODE, fullyManaged))
                    }
                }
                DevicePolicyManager.ACTION_ADMIN_POLICY_COMPLIANCE ->
                    if (BoringDeviceAdmin.provision(this, intent)) setResult(RESULT_OK, Intent())
            }
        }
        finish()
    }
}
