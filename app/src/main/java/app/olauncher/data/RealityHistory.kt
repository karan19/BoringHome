package app.olauncher.data

import android.content.Context

/** Accessed on the main thread. Text keys keep results attached to the same comment after edits. */
internal class RealityHistory(private val context: Context) {
    private val prefs = context.getSharedPreferences("reality_history", Context.MODE_PRIVATE)
    private val sequence get() = prefs.getInt("sequence", 0)

    fun stats(message: String) = CommentStats(
        prefs.getInt("shown:$message", 0), prefs.getInt("continued:$message", 0),
        prefs.getInt("short:$message", 0), prefs.getInt("worked:$message", 0),
        prefs.getInt("full:$message", 0), prefs.getInt("last:$message", 0)
    )

    fun choose(messages: Array<String>): Int {
        settle()
        return RealityLearning.choose(messages.map(::stats), sequence)
    }

    fun shown(message: String) {
        val next = sequence + 1
        prefs.edit().putInt("sequence", next).putInt("last:$message", next)
            .putInt("shown:$message", stats(message).shown + 1).apply()
    }

    fun continued(message: String) {
        prefs.edit().putInt("continued:$message", stats(message).continued + 1).apply()
    }

    fun putAway(message: String, moment: Long) {
        prefs.edit().putString("pending", message).putLong("moment", moment).apply()
    }

    // Resolve lazily on the next prompt or report, without polling a sleeping phone.
    fun settle() {
        val message = prefs.getString("pending", null) ?: return
        val moment = prefs.getLong("moment", 0)
        val now = System.currentTimeMillis()
        val events = if (now - moment in 0L..7 * 86400000L)
            PhoneInactivity(context).events(moment - 5000, now) else null
        val response = events?.let { RealityLearning.outcome(moment, it) }
        if (response == null && now - moment in 0..15000L) return
        val edit = prefs.edit().remove("pending").remove("moment")
        if (response != null) {
            val updated = stats(message).record(response)
            edit.putInt("short:$message", updated.short).putInt("worked:$message", updated.worked)
                .putInt("full:$message", updated.full)
        }
        edit.apply()
    }
}
