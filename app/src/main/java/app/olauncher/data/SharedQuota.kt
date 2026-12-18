package app.olauncher.data

import java.util.Calendar

internal object SharedQuota {
    const val PACKAGE = "com.instagram.android"
    const val YOUTUBE = "com.google.android.youtube"
    // Keep existing Instagram keys. Shorts started after the Instagram allowance was spent.
    fun key(pkg: String, field: String) = when (pkg) {
        PACKAGE -> field
        YOUTUBE -> "youtube_$field"
        else -> error("Unknown app")
    }

    const val LIMIT = 25
    fun day(now: Calendar = Calendar.getInstance()) = now.get(Calendar.YEAR) * 1000 + now.get(Calendar.DAY_OF_YEAR)
    fun midnight(now: Calendar = Calendar.getInstance()) = (now.clone() as Calendar).apply {
        add(Calendar.DATE, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    val validLimits = 1..999
    fun next(total: Int, limit: Int = LIMIT) = if (total >= limit) total else total + 1
    fun blocked(total: Int, limit: Int = LIMIT) = total >= limit
    fun mustSuspend(total: Int, limit: Int, connected: Boolean, enabled: Boolean = true) =
        enabled && (!connected || blocked(total, limit))

}

/** Keep the current feed card while its carousel, buttons or overlays change. */
internal class FeedTracker {
    private var last: Int? = null
    private var candidate: Int? = null
    private var since = 0L
    val pending get() = candidate != null && candidate != last

    fun observe(id: Int?, now: Long): Boolean {
        if (id != candidate) {
            candidate = id
            since = now
        }
        if (id == null || id == last || now - since < 250) return false
        last = id
        return true
    }

    fun leave() {
        candidate = null
        last = null
    }
}

internal data class FeedRow(val id: Int, val top: Int, val bottom: Int)

internal fun activePost(rows: List<FeedRow>, centre: Int): Int? =
    (rows.firstOrNull { centre in it.top until it.bottom }
        ?: rows.maxByOrNull { it.bottom - it.top })?.id
