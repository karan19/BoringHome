package app.olauncher.management

import android.app.admin.DevicePolicyManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.SystemClock
import android.os.UserManager
import android.telecom.TelecomManager
import android.util.Log
import androidx.core.content.ContextCompat
import app.olauncher.data.PhoneInactivity
import app.olauncher.data.RealityTimer
import app.olauncher.data.TrackingStatus
import app.olauncher.data.HomeFolder
import app.olauncher.data.isRealityTarget
import app.olauncher.ui.RealityActivity
import kotlinx.coroutines.*

/** Bound by Android only for the managed phone. No polling while locked or asleep. */
internal class RealityMonitor(private val context: Context) : BroadcastReceiver(),
    SharedPreferences.OnSharedPreferenceChangeListener {
    private val screen = PhoneInactivity(context)
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var prefs: SharedPreferences? = null
    private val timer = RealityTimer()

    fun start() {
        ContextCompat.registerReceiver(context, this, IntentFilter().apply {
            addAction(Intent.ACTION_USER_UNLOCKED)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }, ContextCompat.RECEIVER_EXPORTED) // Protected USER_PRESENT comes from SystemUI.
        refresh()
    }

    fun stop() {
        scope.cancel()
        context.unregisterReceiver(this)
        prefs?.unregisterOnSharedPreferenceChangeListener(this)
    }

    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_SCREEN_OFF) {
            job?.cancel()
            timer.reset()
        } else refresh()
    }

    override fun onSharedPreferenceChanged(p: SharedPreferences, key: String?) {
        if (key == ENABLED || key == null) {
            job?.cancel()
            timer.reset()
            refresh()
        }
    }

    private fun refresh() {
        if (android.os.Build.VERSION.SDK_INT < 28 ||
            !context.getSystemService(UserManager::class.java).isUserUnlocked ||
            ApprovalClient(context).configured) return
        val settings = prefs ?: context.getSharedPreferences("boring_trial", 0).also {
            prefs = it
            it.registerOnSharedPreferenceChangeListener(this)
        }
        if (job?.isActive == true || !settings.getBoolean(ENABLED, true) ||
            !screen.interactive || screen.locked ||
            !context.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(context.packageName)) return
        job = scope.launch {
            try {
                watch(settings)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                Log.w("RealityCheck", "Monitoring paused until next unlock", e)
            }
        }
    }

    private suspend fun watch(settings: SharedPreferences) {
        val telecom = context.getSystemService(TelecomManager::class.java)
        val audio = context.getSystemService(AudioManager::class.java)
        var cursor = System.currentTimeMillis() - 300_000L
        var last = SystemClock.elapsedRealtime()
        var active: String? = null
        var previous: String? = null
        var launchable: String? = null
        while (currentCoroutineContext().isActive && screen.interactive && !screen.locked) {
            val end = System.currentTimeMillis()
            val top = withContext(Dispatchers.IO) {
                if (screen.access() != TrackingStatus.READY) return@withContext null
                val events = usage.queryEvents(cursor.coerceAtMost(end), end) ?: return@withContext null
                val event = UsageEvents.Event()
                var pkg = active
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    when (event.eventType) {
                        UsageEvents.Event.ACTIVITY_RESUMED -> pkg = event.packageName
                        UsageEvents.Event.ACTIVITY_PAUSED -> if (pkg == event.packageName) pkg = null
                        UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN -> pkg = null
                    }
                }
                pkg
            }
            // Allow for slightly late usage events and replay them in timestamp order.
            cursor = end - 1500
            active = top
            val now = SystemClock.elapsedRealtime()
            val slots = HomeFolder.essentialPackages { settings.getString(it, null) }
            val eligible = top != null && audio.mode == AudioManager.MODE_NORMAL &&
                isRealityTarget(top, context.packageName, telecom.defaultDialerPackage, slots)
            if (!eligible) launchable = null
            else if (top != launchable) launchable = top?.takeIf {
                context.packageManager.getLaunchIntentForPackage(it) != null
            }
            // Only charge elapsed time when both samples were eligible. Never charge a cold start.
            if (previous != null && launchable != null) timer.advance(previous, (now - last).coerceAtMost(5000))
            previous = launchable
            last = now
            val target = launchable
            if (target != null && screen.interactive && !screen.locked && audio.mode == AudioManager.MODE_NORMAL) {
                timer.prompt(target)?.let { minutes ->
                    previous = null
                    val label = runCatching { context.packageManager.getApplicationLabel(
                        context.packageManager.getApplicationInfo(target, 0)).toString() }.getOrDefault(target)
                    context.startActivity(RealityActivity.intent(context, label, minutes))
                }
            }
            delay(if (target == null) 3000L else timer.remaining.coerceIn(500L, 3000L))
        }
    }

    companion object { const val ENABLED = "reality_check_enabled" }
}
