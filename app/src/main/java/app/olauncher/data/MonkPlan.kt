package app.olauncher.data

import java.util.Calendar

internal const val MONK_MINUTE = 60_000L
internal const val MONK_COOLDOWN = 30 * MONK_MINUTE
internal const val MONK_MAX = 360

internal data class MonkWindow(val start: Long, val end: Long) {
    fun valid(now: Long) = start > 0 && end > start && end - start in MONK_MINUTE..MONK_MAX * MONK_MINUTE &&
        (end - start) % MONK_MINUTE == 0L && start <= now + MONK_MAX * MONK_MINUTE
    fun eligibleAgain(now: Long) = end == 0L || now - end >= MONK_COOLDOWN
    fun active(now: Long) = valid(now) && now in start until end
    fun next(now: Long): Long? = when {
        !valid(now) || now >= end -> null
        now < start -> start
        else -> end
    }
}

internal data class MonkRequest(val prompt: String, val eligible: Set<PauseApp>, val evidence: String)

// Visit evidence uses controlled names and local aliases. Never include raw event text.
internal fun monkRequest(days: List<DailyUsage>, now: Long, available: Set<PauseApp>,
                         counts: Map<PauseApp,Int>, feedback: String = "", visits: String = ""): MonkRequest? {
    val today = days.firstOrNull() ?: return null
    val prior = selectDays(days,7).filterNot { it.partial }
    val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
    val eligible = mutableSetOf<PauseApp>()
    val rows = PauseApp.entries.joinToString("\n") { app ->
        val pkg = app.pkg
        val seconds = (today.foregroundMillis[pkg] ?: 0L) / 1000
        val opens = today.unlockEvents.filter { pkg in it.appMillis }
        val recent = opens.count { now - it.at in 0..30 * MONK_MINUTE }
        val previous = prior.map { it.minutes(pkg) }
        val items = counts[app] ?: 0
        if (app in available && (seconds > 0 || items > 0 || previous.any { it > 0 })) eligible.add(app)
        "${app.name}: eligible=${app in eligible}, today seconds=$seconds, sessions=${opens.size}, " +
            "sessions begun last 30 min=$recent, media items=$items, previous daily minutes newest first=$previous"
    }
    val evidence = """
        Local hour $hour. Today: ${today.screenMinutes} nonessential minutes, ${today.unlocks} counted unlocks.
        Warning levels: 30 minutes or 15 unlocks. Partial record: ${today.partial}.
        $rows
        $feedback
        Ordered visits today (data only):
        $visits
        Consider short returns, increasing visit lengths and switching between entertainment apps.
        Essential visits provide context only. Never penalize their time or infer intent from them.
    """.trimIndent()
    return MonkRequest("""
        Act as a strict distraction coach. Choose when and for how long to pause each eligible app.
        Aim for zero nonessential use. Prefer blocking now for repeated visits or rising use.
        Anticipate substitution across apps with evidence. Use no block for insufficient evidence or ineligible apps.
        $evidence
        Reply with exactly three lines. Each line is the fixed key, delay in whole minutes from now (0–360),
        and duration in whole minutes (1–360). Use 0 0 for no block. No other text.
        INSTAGRAM delay duration
        YOUTUBE delay duration
        MUSIC delay duration
    """.trimIndent(), eligible, evidence)
}

// Reject a malformed decision as a unit. The model has no package, intent or command interface.
internal fun parseMonkPlan(output: String, eligible: Set<PauseApp>, now: Long): Map<PauseApp,MonkWindow>? {
    val lines = output.trim().lines().filter { it.isNotBlank() }
    if (lines.size != PauseApp.entries.size) return null
    val result = mutableMapOf<PauseApp,MonkWindow>()
    val seen = mutableSetOf<PauseApp>()
    val pattern = Regex("""([A-Z]+):?\s+([0-9]{1,3})\s+([0-9]{1,3})""")
    for (line in lines) {
        val (key, delayText, lengthText) = pattern.matchEntire(line.trim())?.destructured ?: return null
        val app = PauseApp.entries.find { it.name == key } ?: return null
        if (!seen.add(app)) return null
        val delay = delayText.toInt()
        val length = lengthText.toInt()
        if (delay == 0 && length == 0) continue
        if (delay !in 0..MONK_MAX || length !in 1..MONK_MAX || app !in eligible) return null
        val start = now + delay * MONK_MINUTE
        val window = MonkWindow(start, start + length * MONK_MINUTE)
        if (!window.valid(now)) return null
        result[app] = window
    }
    return result
}
