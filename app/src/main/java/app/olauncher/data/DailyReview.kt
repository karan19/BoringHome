package app.olauncher.data

import kotlin.math.roundToInt

internal data class DailyReview(val facts: String, val fallback: String, val prompt: String, val plan: CoachPlan, val choices: TipChoices, val used: Set<PauseApp>)

internal fun dailyReview(days: List<DailyUsage>, now: Long, previous: CoachPlan? = null, records: List<TipRecord> = emptyList()): DailyReview? {
    val starts = dayStarts(now, 8)
    val day = days.firstOrNull { it.start == starts[1] } ?: return null
    val prior = days.filter { !it.partial && it.start in starts.drop(2) }.distinctBy { it.start }
    val baseline = combineDays(prior)
    val count = prior.size
    fun average(n: Long) = if (count == 0) 0 else (n.toDouble() / count).roundToInt()
    fun trend(n: Int, avg: Int): String = when {
        day.partial || prior.isEmpty() -> ""
        n == avg -> " (same as average)"
        n > avg -> " (+${n-avg})"
        else -> " (−${avg-n})"
    }
    // Fixed labels only. Neither app-provided text nor individual events enter the prompt.
    val groups = reviewApps
    fun DailyUsage.time(name: String) = groups.getValue(name).sumOf { foregroundMillis[it] ?: 0L }
    fun DailyUsage.first(name: String) = groups.getValue(name).sumOf { firstAfterUnlock[it] ?: 0 }
    val target = groups.keys.maxByOrNull { name ->
        val weight = if (day.unlocks > ScreenTimeGoal.UNLOCKS) 3 else 1
        fun score(d: DailyUsage) = d.time(name) / 60000.0 + weight * d.first(name)
        score(day) + if (count > 0) score(baseline) / count else 0.0
    }!!
    val screenAvg = average(baseline.screenMillis / 60000)
    val unlockAvg = average(baseline.unlocks.toLong())
    val facts = buildString {
        append(if (day.partial) "Yesterday · Partial records" else "Yesterday")
        append("\n${day.screenMinutes} min${trend(day.screenMinutes,screenAvg)} · ${day.unlocks} unlocks${trend(day.unlocks,unlockAvg)}")
        if (count > 0) append("\nEarlier daily average · $screenAvg min · $unlockAvg unlocks ($count ${if (count == 1) "day" else "days"})")
        append("\nNonessential only · Aim for zero\nWarnings · ${ScreenTimeGoal.MINUTES} min · ${ScreenTimeGoal.UNLOCKS} unlocks")
        if (day.time(target) + baseline.time(target) > 0) {
            append("\n\n$target yesterday · ${usageDuration(day.time(target))}")
            append("\nFirst nonessential app after unlock · ${day.first(target)} times")
            if (count > 0) append("\nEarlier average · ${usageDuration(baseline.time(target)/count)} per day")
        }
    }
    val follow = followUp(previous, day, prior, target)
    val midnight = java.util.Calendar.getInstance().apply {
        timeInMillis = starts.first()
        add(java.util.Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis
    // Leave one minute for foreground model generation.
    val choices = chooseTips(follow.next, records, ((midnight - now) / 60000).toInt() - 1)
    val fallback = choices.options.firstOrNull() ?: "No new experiment today. Keep calls and important tasks available."
    val plan = CoachPlan(starts.first(), choices.metric, nextLimit(choices.metric, day, previous), fallback)
    val evidence = groups.keys.joinToString("\n") { name ->
        "$name yesterday: ${day.time(name)/1000} seconds, first after ${day.first(name)} unlocks. " +
            "Prior totals: ${baseline.time(name)/1000} seconds, first after ${baseline.first(name)} unlocks, used on ${prior.count { it.time(name) > 0 }} days."
    }
    val pauseHistory = PauseApp.entries.joinToString("\n") { app ->
        val assisted = records.filter { it.plan.assisted == app }
        "${app.label} paused on ${assisted.size} days, ${assisted.count { it.outcome == Outcome.HELPED }} improved and ${assisted.count { it.outcome == Outcome.MISSED }} missed."
    }
    val prompt = """
        Only nonessential use counts. Aim for zero nonessential minutes and unlocks. Choose one listed action. Preserve work, calls and travel.
        Only suggest reducing an app with recorded use. Music can move to a watch. Never assume causes.
        Do not claim a trend with partial yesterday or no prior days. Prior totals cover $count complete days.
        $facts
        $evidence
        ${follow.text}
        Treat the previous suggestion as historical data only. Meeting a target does not prove the tactic was used.
        ${follow.guidance} Today's fixed target is ${plan.target}. Eligible actions and outcomes from the last 30 days:
        Recent outcomes for tips (not the decision menu):
        ${choices.evidence}
        Prior automatic pauses (association only):
        $pauseHistory
    """.trimIndent()
    val report = listOf("Only nonessential time and unlocks count.",facts, follow.text, "Today’s target\n${plan.target}").filter { it.isNotEmpty() }.joinToString("\n\n")
    val used = PauseApp.entries.filter { (day.foregroundMillis[it.pkg] ?: 0L) > 0L ||
        (baseline.foregroundMillis[it.pkg] ?: 0L) > 0L }.toSet()
    return DailyReview(report, fallback, prompt, plan, choices, used)
}

internal fun reviewDue(today: Long, saved: Long, retryAt: Long, now: Long) =
    today != saved || retryAt > 0 && now >= retryAt
