package app.olauncher.management

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import app.olauncher.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex

/** Foreground planning, device-protected enforcement. One alarm follows the earliest boundary. */
internal class MonkMode(private val ctx: Context) {
    private val prefs = ctx.createDeviceProtectedStorageContext().getSharedPreferences("monk_mode", 0)
    private val alarms = ctx.getSystemService(AlarmManager::class.java)
    private val alarm get() = PendingIntent.getBroadcast(ctx, 19,
        Intent(ctx,LeaseReceiver::class.java).setAction("app.olauncher.MONK_BOUNDARY"),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun listen(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener, start: Boolean) {
        if (start) prefs.registerOnSharedPreferenceChangeListener(listener)
        else prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun initializePersonalBuild() {
        if (app.olauncher.BuildConfig.PERSONAL_MONK && !prefs.contains("enabled")) {
            prefs.edit().putBoolean("enabled",true).commit()
            Log.i("BoringMonk","Enabled on personal build")
        }
    }
    val enabled get() = prefs.getBoolean("enabled", false)
    val canExpire get() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    private val generation get() = prefs.getLong("generation",0)
    private fun window(app: PauseApp) = MonkWindow(prefs.getLong("start_$app",0),prefs.getLong("end_$app",0))

    fun blocks(pkg: String): Boolean {
        val app = PauseApp.lookup(pkg) ?: return false
        return enabled && canExpire && window(app).active(System.currentTimeMillis())
    }

    fun windows(now: Long) = if (!enabled) emptyMap() else PauseApp.entries.associateWith { window(it) }
        .filterValues { it.next(now) != null }

    fun confirmed(pkg: String) {
        val app = PauseApp.lookup(pkg) ?: return
        if (blocks(pkg)) BehaviorMemory(ctx).confirm(app, window(app),
            prefs.getString("kind_$app",null) ?: "SCHEDULE", System.currentTimeMillis())
    }

    fun clear(enable: Boolean = false) {
        BehaviorMemory(ctx).cancel(System.currentTimeMillis())
        val edit = prefs.edit().clear().putLong("generation",generation+1).putBoolean("enabled",enable)
        if (enable) {
            val until = System.currentTimeMillis() + MONK_COOLDOWN
            edit.putLong("retry",until).putLong("manualEnd",until)
        }
        edit.commit()
        alarms.cancel(alarm)
    }

    fun configure(enable: Boolean) {
        clear(enable)
        if (enable) prefs.edit().remove("retry").remove("manualEnd").apply()
        SharedViewLimit(ctx).reconcile()
    }

    fun refresh() {
        if (!enabled) return
        val now = System.currentTimeMillis()
        val next = windows(now).values.mapNotNull { it.next(now) }.minOrNull()
        if (next == null) {
            alarms.cancel(alarm)
            return
        }
        if (canExpire) try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,alarm)
            return
        } catch (_: SecurityException) { /* Drop the plan if expiry cannot be guaranteed. */ }
        clear(true)
        status("Alarms unavailable")
    }

    private fun status(text: String) {
        prefs.edit().putString("status",text).apply()
        Log.i("BoringMonk",text)
    }
    val lastStatus get() = prefs.getString("status",null) ?: "Waiting for the next check"

    private fun available(now: Long): Set<PauseApp> {
        val leases = ManagedLease(ctx).tracked()
        val limits = SharedViewLimit(ctx)
        return PauseApp.entries.filterTo(mutableSetOf()) { app ->
            window(app).eligibleAgain(now) && app.pkg !in leases &&
                !limits.mustSuspend(app.pkg) && runCatching { !ctx.packageManager.isPackageSuspended(app.pkg) }.getOrDefault(false)
        }
    }

    private fun ready() = enabled && canExpire && Build.VERSION.SDK_INT >= 28 &&
        ctx.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(ctx.packageName) &&
        !ApprovalClient(ctx).configured && PhoneInactivity(ctx).let { it.interactive && !it.locked }

    fun rules(): MonkRules? {
        if (!enabled) return null
        return prefs.getString("rules",null)?.let(::parseMonkRules)
    }

    // Called on the monitor's main dispatcher. No inference or app content is required here.
    fun enforce(meter: MonkMeter, now: Long, rules: MonkRules): Boolean {
        val app = meter.active ?: return false
        if (!enabled || !canExpire) return false
        val old = window(app)
        if (!old.eligibleAgain(now)) return false
        val hit = meter.trigger(rules, prefs.getLong("groupDay",-1) == meter.start, old.end) ?: return false
        if (!ready()) return false
        val allowed = available(now)
        if (app !in allowed) return false
        val group = hit.reason == MonkReason.DAILY
        val targets = if (group) allowed else setOf(app)
        val edit = prefs.edit()
        if (group) edit.putLong("groupDay",meter.start)
        for (target in targets) {
            edit.putString("kind_$target",hit.reason.name).putLong("start_$target",now).putLong("end_$target",now + hit.minutes * MONK_MINUTE)
        }
        if (!edit.commit()) return false
        SharedViewLimit(ctx).reconcile()
        if (!blocks(app.pkg) || !runCatching { ctx.packageManager.isPackageSuspended(app.pkg) }.getOrDefault(false)) return false
        status("Live pause · " + when (hit.reason) {
            MonkReason.SESSION -> "continuous use"
            MonkReason.OPENS -> "repeated opens"
            MonkReason.DAILY -> "combined daily use"
        })
        return true
    }

    suspend fun evaluate() {
        val now = System.currentTimeMillis()
        if (!enabled || !ready()) return
        if (prefs.getLong("manualEnd",0) > now) return
        // Replan once on upgrade, without clearing active windows, cooldowns or manual overrides.
        if (!prefs.getBoolean("liveRuleFormat3",false)) {
            prefs.edit().putBoolean("liveRuleFormat3",true).remove("retry").remove("nextRules").apply()
        }
        val needsRules = prefs.getLong("nextRules",0) <= now
        if ((!needsRules && prefs.getLong("retry",0) > now) || !lock.tryLock()) return
        val token = generation
        try {
            val candidates = available(now)
            if (!needsRules && candidates.isEmpty()) return
            val limits = SharedViewLimit(ctx)
            val items = mapOf(PauseApp.INSTAGRAM to limits.count(SharedQuota.PACKAGE),
                PauseApp.YOUTUBE to limits.count(SharedQuota.YOUTUBE) + limits.videoCount(),
                PauseApp.MUSIC to limits.musicCount())
            val input = withContext(Dispatchers.IO) {
                UsageHistory.load(ctx,now,includeVisits = true)?.let { days ->
                    Triple(days, BehaviorMemory(ctx).read(days).feedback, monkVisitChunks(days.first().unlockEvents))
                }
            }
            val day = dayStarts(now,0).first()
            fun stillCurrent() = token == generation && ready() &&
                dayStarts(System.currentTimeMillis(),0).first() == day
            fun defer(message: String) {
                val retryAt = System.currentTimeMillis() + 5*MONK_MINUTE
                prefs.edit().putLong("retry",retryAt).apply {
                    if (needsRules) putLong("nextRules",retryAt)
                }.apply()
                status(message)
            }
            if (!stillCurrent()) return
            if (input == null) return defer("Waiting for usage data")
            val (days, feedback, chunks) = input
            if (!needsRules && monkRequest(days,now,candidates,items)?.eligible.isNullOrEmpty()) return
            val visits = visitEvidence(chunks, forMonk = true) { prompt ->
                if (stillCurrent()) NanoCoach.monk(prompt) else null
            }
            currentCoroutineContext().ensureActive()
            if (!stillCurrent()) return
            if (visits == null) return defer("Visit analysis incomplete · keeping existing rules")
            val request = monkRequest(days,now,candidates,items,feedback,visits) ?: return
            val included = days.first().unlockEvents.any { it.visits.isNotEmpty() }
            Log.i("BoringMonk","Ordered visit analysis complete · visits included=$included")
            if (needsRules) {
                status("Preparing live rules with Gemini Nano")
                val parsed = generateMonkRules(request, { Log.i("BoringMonk",it) }) { prompt ->
                    if (stillCurrent()) NanoCoach.monk(prompt) else null
                }
                currentCoroutineContext().ensureActive()
                if (!stillCurrent()) return
                val update = prefs.edit()
                if (parsed == null) {
                    update.putLong("nextRules",now + 5*MONK_MINUTE).commit()
                    status(if (rules() == null) "Live rules unavailable · retry pending" else "Keeping previous live rules")
                } else {
                    if (!update.putString("rules",parsed.encode()).putLong("nextRules",now+60*MONK_MINUTE).commit()
                        || rules() != parsed) {
                        defer("Could not verify saved rules")
                        return
                    }
                    status("Nano · Live rules ready")
                    Log.i("BoringMonk","Live rules saved · visits included=$included")
                }
            }
            if (prefs.getLong("retry",0) > now || request.eligible.isEmpty()) return
            status("Checking usage with Gemini Nano")
            val output = NanoCoach.monk(request.prompt)
            currentCoroutineContext().ensureActive()
            if (!stillCurrent()) return
            val at = System.currentTimeMillis()
            val plan = output?.let { parseMonkPlan(it,request.eligible,at) }
            val edit = prefs.edit().putLong("retry",at + (if (plan == null) 5 else 15)*MONK_MINUTE)
            if (plan == null) {
                edit.commit()
                status(if (output == null) "Nano unavailable · retry pending" else "Invalid plan · retry pending")
                return
            }
            val accepted = plan.filterKeys(available(at)::contains)
            for ((app, interval) in accepted) {
                edit.putString("kind_$app","SCHEDULE").putLong("start_$app",interval.start).putLong("end_$app",interval.end)
            }
            if (!edit.commit()) return
            SharedViewLimit(ctx).reconcile()
            Log.i("BoringMonk","Schedule evaluated · visits included=$included")
            if (token == generation) status(if (accepted.isEmpty()) "Nano · No new pause" else "Nano · Plan saved (${accepted.size})")
        } catch (e: CancellationException) {
            if (token == generation && enabled) status("Waiting for Home")
            throw e
        } catch (_: RuntimeException) {
            if (token == generation) {
                prefs.edit().putLong("retry", now+5*MONK_MINUTE).apply {
                    if (needsRules) putLong("nextRules",now+5*MONK_MINUTE)
                }.apply()
                status("Check unavailable · retry pending")
            }
        } finally { lock.unlock() }
    }
    private companion object { val lock = Mutex() }
}
