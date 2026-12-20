package app.olauncher.management

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserManager
import app.olauncher.data.SharedQuota
import app.olauncher.data.MusicQuota
import app.olauncher.data.SharedQuota.key
import app.olauncher.data.reelTotal
import app.olauncher.ui.ReelCounterService

/** The daily suspension is independent of the permanent administrator block list. */
internal class SharedViewLimit(private val context: Context) {
    private val prefs = context.createDeviceProtectedStorageContext().getSharedPreferences("instagram_daily", 0)
    private val policy = context.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(context, BoringDeviceAdmin::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val alarm get() = PendingIntent.getBroadcast(context, 0,
        Intent(context, LeaseReceiver::class.java).setAction("app.olauncher.INSTAGRAM_MIDNIGHT"),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun count(pkg: String, today: Int = SharedQuota.day()): Int {
        // Discard the diagnostic feed run once on phones that received build 178.
        if (prefs.contains("test52")) {
            prefs.edit().remove("test52").putInt("day", today).putInt("count", 0).commit()
        }
        if (!prefs.contains("day") && context.getSystemService(UserManager::class.java).isUserUnlocked) {
            val old = context.getSharedPreferences("reel_counter", 0)
            prefs.edit().putInt("day", old.getInt("day", 0)).putInt("count", old.getInt("count", 0)).apply()
        }
        return reelTotal(prefs.getInt(key(pkg, "day"), 0), today, prefs.getInt(key(pkg, "count"), 0))
    }

    internal fun recordedViews(pkg: String, day: Int): Int {
        val saved = if (prefs.getInt(key(pkg, "day"), 0) == day) prefs.getInt(key(pkg, "count"), 0) else 0
        return prefs.getInt(key(pkg, "views_$day"), saved)
    }

    internal fun pruneViews(before: Int) {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith("views_") || it.startsWith("youtube_views_") }
            .filter { (it.substringAfterLast('_').toIntOrNull() ?: before) < before }.forEach { editor.remove(it) }
        editor.apply()
    }

    fun maximum(pkg: String) = prefs.getInt(key(pkg, "maximum"), SharedQuota.LIMIT)
    fun enabled(pkg: String) = prefs.getBoolean(key(pkg, "enabled"), true)
    fun exhausted(pkg: String) = enabled(pkg) && SharedQuota.blocked(count(pkg), maximum(pkg))
    fun musicEnabled() = prefs.getBoolean("music_enabled", false)
    fun videoEnabled() = prefs.getBoolean("video_enabled", false)
    fun activateMusic() {
        if (!prefs.contains("video_enabled")) prefs.edit().putBoolean("video_enabled", true).apply()
        // The original single hashes cannot be split into the new replay keys.
        if (prefs.contains("music_ids")) prefs.edit().remove("music_ids").remove("music_block_day").commit()
        if (!prefs.contains("music_enabled")) prefs.edit().putBoolean("music_enabled", true).apply()
        reconcile()
    }

    private fun items(prefix: String, day: Int) = if (prefs.getInt("${prefix}_day", 0) == day)
        prefs.getStringSet("${prefix}_tracks", emptySet()).orEmpty() else emptySet()
    fun musicCount() = items("music", SharedQuota.day()).size
    fun videoCount() = items("video", SharedQuota.day()).size
    fun musicBlocked() = prefs.getInt("music_block_day", 0) == SharedQuota.day()
    fun videoBlocked() = prefs.getInt("video_block_day", 0) == SharedQuota.day()

    fun setPlaybackEnabled(video: Boolean, on: Boolean): Boolean {
        val key = if (video) "video_enabled" else "music_enabled"
        if (!policy.isDeviceOwnerApp(context.packageName) ||
            !prefs.edit().putBoolean(key, on).commit()) return false
        reconcile()
        MusicCounterService.refresh()
        return true
    }

    fun resetPlayback(video: Boolean): Boolean {
        val prefix = if (video) "video" else "music"
        if (!policy.isDeviceOwnerApp(context.packageName) ||
            !prefs.edit().remove("${prefix}_tracks").remove("${prefix}_block_day").commit()) return false
        reconcile()
        MusicCounterService.refresh()
        return true
    }

    fun recordPlayback(video: Boolean, day: Int, id: String): Boolean {
        if (!(if (video) videoEnabled() else musicEnabled())) return false
        val prefix = if (video) "video" else "music"
        val seen = items(prefix, day)
        val max = if (video) MusicQuota.VIDEOS else MusicQuota.LIMIT
        val locked = prefs.getInt("${prefix}_block_day", 0) == day
        return when (MusicQuota.decide(seen, id, locked, max)) {
            MusicQuota.Decision.REPLAY -> {
                val old = MusicQuota.match(seen, id)!!
                val richer = MusicQuota.enrich(old, id)
                if (richer != old) prefs.edit().putStringSet("${prefix}_tracks", seen - old + richer).apply()
                false
            }
            MusicQuota.Decision.ADD -> !prefs.edit().putInt("${prefix}_day", day)
                .putStringSet("${prefix}_tracks", seen + id).commit()
            MusicQuota.Decision.BLOCK -> {
                prefs.edit().putInt("${prefix}_block_day", day).commit()
                true
            }
        }
    }

    fun mustSuspend(pkg: String): Boolean {
        if (MonkMode(context).blocks(pkg)) return true
        if (AdaptivePause(context).active?.pkg == pkg) return true
        if (pkg == MusicQuota.PACKAGE) return musicEnabled() && (!MusicCounterService.connected || musicBlocked())
        if (pkg == YOUTUBE && videoEnabled() &&
            (!MusicCounterService.connected || !ReelCounterService.connected || videoBlocked())) return true
        return pkg in apps && SharedQuota.mustSuspend(count(pkg), maximum(pkg), ReelCounterService.connected, enabled(pkg))
    }

    fun setEnabled(pkg: String, enabled: Boolean): Boolean {
        if (pkg !in apps || !policy.isDeviceOwnerApp(context.packageName)) return false
        if (!prefs.edit().putBoolean(key(pkg, "enabled"), enabled).commit()) return false
        reconcile()
        return true
    }

    fun resetToday(): Boolean {
        if (!policy.isDeviceOwnerApp(context.packageName)) return false
        val now = System.currentTimeMillis()
        val day = SharedQuota.day(java.util.Calendar.getInstance().apply { timeInMillis = now })
        val edit = prefs.edit()
        for (pkg in apps) {
            edit.putInt(key(pkg, "day"), day).putInt(key(pkg, "count"), 0)
                .putInt(key(pkg, "views_$day"), 0)
        }
        for (prefix in listOf("music", "video")) {
            edit.remove("${prefix}_tracks").remove("${prefix}_block_day").putInt("${prefix}_day", day)
        }
        if (!edit.commit()) return false
        reconcile()
        MusicCounterService.refresh()
        app.olauncher.data.FocusStore(context).restartToday(now)
        return app.olauncher.data.UsageHistory.restartToday(context, now)
    }

    fun resetCounts(): Boolean {
        if (!policy.isDeviceOwnerApp(context.packageName)) return false
        val today = SharedQuota.day()
        val edit = prefs.edit()
        for (pkg in apps) {
            edit.putInt(key(pkg, "day"), today).putInt(key(pkg, "count"), 0)
        }
        if (!edit.commit()) return false
        reconcile()
        return true
    }

    fun changeMaximum(pkg: String, value: Int): Boolean {
        if (pkg !in apps || value !in SharedQuota.validLimits || !policy.isDeviceOwnerApp(context.packageName)) return false
        if (!prefs.edit().putInt(key(pkg, "maximum"), value).commit()) return false
        reconcile()
        return true
    }

    fun record(pkg: String): Boolean {
        if (!enabled(pkg)) return false
        val today = SharedQuota.day()
        val total = SharedQuota.next(count(pkg, today), maximum(pkg))
        val historyKey = key(pkg, "views_$today")
        val views = prefs.getInt(historyKey, count(pkg, today)) + 1
        prefs.edit().putInt(key(pkg, "day"), today).putInt(key(pkg, "count"), total)
            .putInt(historyKey, views).apply()
        if (!SharedQuota.blocked(total, maximum(pkg))) return false
        reconcile()
        return true
    }

    fun reconcile() {
        if (!policy.isDeviceOwnerApp(context.packageName)) return
        MonkMode(context).refresh()
        AdaptivePause(context).refresh()
        val instagramOk = applyRule(PACKAGE, "daily")
        val youtubeOk = applyRule(YOUTUBE, "youtube_off")
        val musicOk = applyRule(MusicQuota.PACKAGE, "music_suspended")
        when {
            !instagramOk || !youtubeOk || !musicOk -> retry()
            musicEnabled() && musicBlocked() -> schedule()
            videoEnabled() && videoBlocked() -> schedule()
            apps.any(::exhausted) -> schedule()
            else -> alarms.cancel(alarm)
        }
    }

    private fun applyRule(pkg: String, key: String): Boolean {
        val owned = prefs.getBoolean(key, false)
        if (mustSuspend(pkg)) {
            if (!owned && !prefs.edit().putBoolean(key, true).commit()) return false
            val success = suspendApp(pkg, true)
            if (success && runCatching { policy.isPackageSuspended(admin,pkg) }.getOrDefault(false)) {
                MonkMode(context).confirmed(pkg)
            }
            return success
        }
        if (!owned) return true
        if (pkg !in ManagedLease(context).tracked() && !suspendApp(pkg, false)) return false
        prefs.edit().remove(key).apply()
        return true
    }

    private fun retry() {
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 60000, alarm)
    }

    private fun suspendApp(pkg: String, block: Boolean): Boolean {
        return try {
            context.packageManager.getApplicationInfo(pkg, 0)
            if (block && policy.isPackageSuspended(admin, pkg)) return true
            policy.setPackagesSuspended(admin, arrayOf(pkg), block).isEmpty()
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            true // PACKAGE_ADDED rechecks the current day's quota.
        } catch (_: SecurityException) { false }
    }

    private fun schedule() {
        val at = SharedQuota.midnight()
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
                return
            } catch (_: SecurityException) { /* Exact alarm access changed. */ }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
    }

    fun release() {
        MonkMode(context).clear()
        AdaptivePause(context).clear()
        alarms.cancel(alarm)
        if (prefs.getBoolean("daily", false)) check(suspendApp(PACKAGE, false))
        if (prefs.getBoolean("youtube_off", false)) check(suspendApp(YOUTUBE, false))
        if (prefs.getBoolean("music_suspended", false)) check(suspendApp(MusicQuota.PACKAGE, false))
        prefs.edit().remove("music_suspended").remove("daily").remove("youtube_off").commit()
    }

    companion object {
        const val PACKAGE = SharedQuota.PACKAGE
        const val YOUTUBE = SharedQuota.YOUTUBE
        val apps = setOf(PACKAGE, YOUTUBE)
        val managedApps = apps + MusicQuota.PACKAGE
    }
}
