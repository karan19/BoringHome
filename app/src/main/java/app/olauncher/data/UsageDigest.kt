package app.olauncher.data

// Only numeric fields pass into the model. Never accept a free-form label or event.
internal class UsageDigest(days: List<DailyUsage>, private val period: Int) {
    private val totals = combineDays(days)
    private val count = days.size
    private val screen = totals.screenMinutes
    private val opens = totals.unlocks
    private val instagram = totals.minutes("com.instagram.android") + totals.minutes("com.instagram.lite")
    private val video = totals.minutes("com.google.android.youtube")
    private val music = totals.minutes("com.google.android.apps.youtube.music")
    private val first = totals.firstAfterUnlock.filterKeys { it in entertainment }.values.sum()
    private val coverage = when(period) {
        0 -> "Today so far"
        1 -> "Yesterday"
        else -> "$count of $period days"
    } + if (totals.partial) " · Partial records" else ""

    fun summary() = """
        $coverage · Nonessential
        $screen min on screen · $opens unlocks
        Aim for zero · Warnings at 30 min and 15 unlocks

        Instagram $instagram min · YouTube $video min
        YouTube Music $music min
        First nonessential app after unlock · $first

    """.trimIndent() + when {
        music > 0 && music >= maxOf(video, instagram) -> "Try starting music on your watch tomorrow."
        video > instagram -> "Try saving YouTube for one planned session."
        instagram > 0 -> "Try one planned Instagram check after lunch."
        opens > count * ScreenTimeGoal.UNLOCKS -> "Try batching routine checks between focus sessions."
        else -> "Keep calls and errands available. Check again after a full day."
    }

    fun prompt() = """
        Give one observation and one small experiment in two short English sentences to reduce phone use.
        Keep calls, work and travel available. Music can move to a watch. Never infer motive or invent numbers.
        Only nonessential time and unlocks count. Aim for zero. Warnings at 30 minutes and 15 unlocks. Recorded totals for $coverage:
        screen minutes $screen, unlocks $opens, Instagram minutes $instagram, YouTube minutes $video,
        YouTube Music minutes $music. First nonessential opens across these apps combined = $first.
    """.trimIndent()
}
