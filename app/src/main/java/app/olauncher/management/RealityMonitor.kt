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
import app.olauncher.data.MonkMeter
import app.olauncher.data.encode
import app.olauncher.data.UsageHistory
import app.olauncher.data.dayStarts
import app.olauncher.data.usageSignal
import app.olauncher.data.PhoneInactivity
import app.olauncher.data.TrackingStatus
import app.olauncher.data.HomeFolder
import app.olauncher.data.isRealityTarget
import app.olauncher.ui.RealityActivity
import kotlinx.coroutines.*

/** One process-wide monitor for the managed phone. No polling while locked or asleep. */
internal class RealityMonitor(private val context: Context) : BroadcastReceiver(),
    SharedPreferences.OnSharedPreferenceChangeListener {
    private val monk = MonkMode(context)
    private val screen = PhoneInactivity(context)
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var prefs: SharedPreferences? = null
    private val timer = (context.applicationContext as BoringApplication).realityTimer

    fun start() {
        monk.listen(this, true)
        ContextCompat.registerReceiver(context, this, IntentFilter().apply {
            addAction(Intent.ACTION_USER_UNLOCKED)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }, ContextCompat.RECEIVER_EXPORTED) // Protected USER_PRESENT comes from SystemUI.
        refresh()
    }

    fun stop() {
        monk.listen(this, false)
        timer.reset()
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
        if (key == ENABLED || key == "enabled" || key == null) {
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
        if (job?.isActive == true || (!settings.getBoolean(ENABLED, true) && !monk.enabled) ||
            !screen.interactive || screen.locked ||
            !context.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(context.packageName)) return
        job = scope.launch {
            if (monk.enabled) Log.i("BoringMonk","Foreground monitor started")
            try {
                watch(settings)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                Log.w("RealityCheck", "Monitoring paused until next unlock", e)
            }
        }
    }

    // Keep the replay cursor between unlocks. A cancelled poll can finish before a new one starts.
    private var meter: MonkMeter? = null
    private var cursor = 0L
    private var foreground: String? = null
    private var foregroundClass: String? = null

    @Synchronized
    private fun sample(end: Long): Pair<MonkMeter, String?> {
        val start = UsageHistory.trackingStart(context, dayStarts(end,0).first())
        if (meter?.start != start || cursor > end) {
            // Warm up keyguard state for an unlocked session crossing midnight.
            meter = MonkMeter(start)
            cursor = start - 3 * 3600_000L
            foreground = null
        }
        val current = requireNotNull(meter)
        val settled = end - 1500L
        val top = run {
            if (screen.access() != TrackingStatus.READY) return@run null
            val events = usage.queryEvents(cursor, end) ?: return@run null
            val event = UsageEvents.Event()
            var pkg = foreground
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val signal = usageSignal(event.eventType) ?: continue
                val source = app.olauncher.data.WebsitePolicy.usagePackage(event.packageName,event.className,context.packageName)
                // Only commit settled events once. Newer events can veto a stale foreground match.
                if (event.timeStamp < settled) {
                    current.event(event.timeStamp,signal,source.orEmpty(),event.className.orEmpty())
                }
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        pkg = source
                        foregroundClass = event.className
                    }
                    UsageEvents.Event.ACTIVITY_PAUSED -> if (pkg == source && foregroundClass == event.className) pkg = null
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN -> pkg = null
                }
            }
            current.advance(settled)
            cursor = settled
            pkg
        }
        foreground = top
        return current to top
    }

    private suspend fun watch(settings: SharedPreferences) {
        val telecom = context.getSystemService(TelecomManager::class.java)
        val audio = context.getSystemService(AudioManager::class.java)
        val prompts = settings.getBoolean(ENABLED,true)
        var last = SystemClock.elapsedRealtime()
        var loaded: app.olauncher.data.MonkRules? = null
        var previous: String? = null
        var launchable: String? = null
        while (currentCoroutineContext().isActive && screen.interactive && !screen.locked) {
            val end = System.currentTimeMillis()
            val (current, top) = withContext(Dispatchers.IO) { sample(end) }
            val now = SystemClock.elapsedRealtime()
            val slots = HomeFolder.essentialPackages { settings.getString(it, null) }
            val live = monk.rules()
            if (live != loaded) {
                loaded = live
                if (live != null) Log.i("BoringMonk","Monitor loaded " + live.encode().replace('\n','|'))
            }
            if (live != null && top != null && top == current.active?.pkg && audio.mode == AudioManager.MODE_NORMAL &&
                monk.enforce(current,System.currentTimeMillis(),live)) {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                previous = null
                launchable = null
                delay(1500)
                continue
            }
            val eligible = prompts && top != null && audio.mode == AudioManager.MODE_NORMAL &&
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
