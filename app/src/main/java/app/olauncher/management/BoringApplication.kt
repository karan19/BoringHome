package app.olauncher.management

import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/** The launcher and wallpaper can be running while Android delays rebinding DeviceAdminService. */
class BoringApplication : Application() {
    internal val realityTimer = app.olauncher.data.RealityTimer()
    private val monitor by lazy { RealityMonitor(this) }
    private var watching = false

    override fun onCreate() {
        super.onCreate()
        if (getSystemService(android.os.UserManager::class.java).isUserUnlocked) {
            // Retire periodic jobs left by earlier releases, including before Home opens.
            androidx.work.WorkManager.getInstance(this).apply {
                cancelUniqueWork("break-news")
                cancelUniqueWork("public-break-news")
            }
        }
        watchPackages()
    }

    internal fun watchPackages() {
        if (watching || !getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(packageName)) return
        val changes = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(this, LeaseReceiver(), changes, ContextCompat.RECEIVER_NOT_EXPORTED)
        watching = true
        monitor.start()
        android.util.Log.i("BoringAdaptive", "Exact expiry available=" + AdaptivePause(this).canExpire)
        // Start closed after process death. Only the bound counter may reopen Instagram.
        SharedViewLimit(this).reconcile()
        // Recover installations missed while the process was stopped.
        ManagedNavigation.refreshAfterChange(this)
    }
}
