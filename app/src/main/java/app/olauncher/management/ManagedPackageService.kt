package app.olauncher.management

import android.annotation.TargetApi
import android.app.admin.DeviceAdminService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/** Android binds this service on managed devices so package events can arrive while Home is closed. */
@TargetApi(26)
class ManagedPackageService : DeviceAdminService() {
    private val unlocks = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_USER_PRESENT) {
                SharedViewLimit(context).reconcile()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Enrollment may have finished since Application.onCreate.
        (application as BoringApplication).watchPackages()
        val leases = ManagedLease(this)
        leases.tracked().forEach { leases.reconcile(it) }
        SharedViewLimit(this).reconcile()
        // USER_PRESENT is a protected broadcast sent by SystemUI under its own UID.
        ContextCompat.registerReceiver(this, unlocks, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onDestroy() {
        unregisterReceiver(unlocks)
        super.onDestroy()
    }
}
