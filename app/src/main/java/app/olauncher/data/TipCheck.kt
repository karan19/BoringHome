package app.olauncher.data

internal data class CheckRule(val tip: String, val metric: String, val minutes: Int, val cap: Int)

internal val checkRules = buildMap {
    put(UNLOCKS, listOf(
        CheckRule("Batch routine checks. Unlock at most twice in the next hour.", UNLOCKS, 60, 2),
        CheckRule("Take a 30-minute break without another unlock.", UNLOCKS, 30, 0),
        CheckRule("Keep the next two hours to four unlocks or fewer.", UNLOCKS, 120, 4),
        CheckRule("Try a 45-minute focus block with at most one more unlock.", UNLOCKS, 45, 1)
    ))
    put(SCREEN, listOf(
        CheckRule("Keep calls available. Aim for at most 10 minutes of screen time in the next hour.", SCREEN, 60, 10),
        CheckRule("Finish your current task and keep the next 30 minutes to five minutes of screen time.", SCREEN, 30, 5),
        CheckRule("Try a 45-minute break with at most two minutes of screen time.", SCREEN, 45, 2),
        CheckRule("Keep screen time to 15 minutes or less over the next two hours.", SCREEN, 120, 15)
    ))
    for (name in reviewApps.keys) put(name, listOf(
        CheckRule("Keep $name to five minutes of screen time or less in the next hour.", name, 60, 5),
        CheckRule("Take a 45-minute break from opening $name.", name, 45, 0),
        CheckRule("Limit $name to ten minutes on screen over the next two hours.", name, 120, 10)
    ))
}
internal val tactics = checkRules.mapValues { (_, rules) -> rules.map { it.tip } }

internal fun ruleFor(plan: CoachPlan) = checkRules[plan.metric]?.find { it.tip == plan.tip }

// Replayed from Android usage events. No timer, app content, or event log is needed.
internal class TipCheck(val rule: CheckRule, val start: Long) {
    val end = start + rule.minutes * 60000L
    private var total = 0L
    private var interrupted = false

    fun signal(at: Long, type: Signal) {
        if (at < start || at >= end) return
        if (type == Signal.RESET) interrupted = true
        if (type == Signal.UNLOCK && rule.metric == UNLOCKS) total++
    }

    fun credit(from: Long, to: Long, pkg: String) {
        if (rule.metric == UNLOCKS || from >= end || to <= start) return
        if (rule.metric != SCREEN && pkg !in reviewApps.getValue(rule.metric)) return
        total += minOf(to,end) - maxOf(from,start)
    }

    fun result(until: Long, partial: Boolean): Boolean? {
        if (partial || interrupted || until < end) return null
        return total <= rule.cap * if (rule.metric == UNLOCKS) 1L else 60000L
    }
}
