package app.olauncher.management

import android.annotation.TargetApi
import android.app.admin.DeviceAdminService
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/** Android binds this service on managed devices so package events can arrive while Home is closed. */
@TargetApi(26)
class ManagedPackageService : DeviceAdminService() {
    private val receiver = LeaseReceiver()

    override fun onCreate() {
        super.onCreate()
        val changes = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(this, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
        val leases = ManagedLease(this)
        leases.tracked().forEach { leases.reconcile(it) }
    }

    override fun onDestroy() {
        unregisterReceiver(receiver)
        super.onDestroy()
    }
}
