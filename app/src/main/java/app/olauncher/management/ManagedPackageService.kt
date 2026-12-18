package app.olauncher.management

import android.annotation.TargetApi
import android.app.admin.DeviceAdminService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import app.olauncher.data.FocusStore
import app.olauncher.ui.StreakActivity

/** Android binds this service on managed devices so package events can arrive while Home is closed. */
@TargetApi(26)
class ManagedPackageService : DeviceAdminService() {
    private val reality by lazy { RealityMonitor(this) }
    private val handler = Handler(Looper.getMainLooper())
    private val checkStreak = Runnable {
        try {
            FocusStore(this).takeWarning()?.let { StreakActivity.show(this, it) }
        } catch (error: RuntimeException) {
            Log.w("Focus", "Unable to show streak warning", error)
        }
    }
    private val unlocks = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handler.removeCallbacks(checkStreak)
            // Wait for the screen-on and keyguard events to reach UsageStats.
            if (intent.action == Intent.ACTION_USER_PRESENT) {
                SharedViewLimit(context).reconcile()
                handler.postDelayed(checkStreak, 600)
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
        reality.start()
        // USER_PRESENT is a protected broadcast sent by SystemUI under its own UID.
        ContextCompat.registerReceiver(this, unlocks, IntentFilter(Intent.ACTION_USER_PRESENT).apply {
            addAction(Intent.ACTION_SCREEN_OFF)
        }, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onDestroy() {
        handler.removeCallbacks(checkStreak)
        unregisterReceiver(unlocks)
        reality.stop()
        super.onDestroy()
    }
}
