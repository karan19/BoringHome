package app.olauncher.data

internal fun memoryDays(now: Long) = dayStarts(now, 30).drop(1)

internal enum class Outcome(val label: String) {
    HELPED("Target met and usage improved"), MISSED("Target missed without improvement"),
    MIXED("Mixed results"), UNKNOWN("Insufficient history")
}

internal data class TipRecord(val plan: CoachPlan, val outcome: Outcome)
internal fun grade(plan: CoachPlan, days: List<DailyUsage>): Outcome {
    val day = days.firstOrNull { it.start == plan.day } ?: return Outcome.UNKNOWN
    val met = plan.achieved(day) ?: return Outcome.UNKNOWN
    val earlier = dayStarts(plan.day,7).drop(1)
    val prior = days.filter { !it.partial && it.start in earlier }.distinctBy { it.start }
    if (prior.isEmpty()) return Outcome.UNKNOWN
    val time = day.screenMillis * prior.size - prior.sumOf { it.screenMillis }
    val opens = day.unlocks * prior.size - prior.sumOf { it.unlocks }
    return when {
        met && time <= 0 && opens <= 0 && (time < 0 || opens < 0) -> Outcome.HELPED
        !met && time >= 0 && opens >= 0 -> Outcome.MISSED
        else -> Outcome.MIXED
    }
}

internal data class TipChoices(val metric: String, val options: List<String>, val evidence: String) {
    fun parse(text: String): String? = text.trim().toIntOrNull()?.let { options.getOrNull(it-1) }
}

internal fun chooseTips(metric: String, records: List<TipRecord>, availableMinutes: Int = Int.MAX_VALUE): TipChoices {
    val voluntary = records.filter { it.plan.assisted == null }
    val tried = voluntary.filter { it.plan.followed == true }.groupBy { it.plan.tip }
    val recent = records.maxByOrNull { it.plan.day }?.plan
    for (group in listOf(metric, SCREEN, UNLOCKS).distinct()) {
        val ranked = tactics.getValue(group).mapNotNull { tip ->
            if (checkRules.getValue(group).first { it.tip == tip }.minutes > availableMinutes) return@mapNotNull null
            val missesOfAction = voluntary.count { it.plan.tip == tip && it.plan.matched == false }
            if (missesOfAction >= 2) return@mapNotNull null
            val results = tried[tip].orEmpty().sortedByDescending { it.plan.day }
            val decisive = results.filter { it.outcome == Outcome.HELPED || it.outcome == Outcome.MISSED }
            if (decisive.size >= 2 && decisive.take(2).all { it.outcome == Outcome.MISSED }) return@mapNotNull null
            val wins = decisive.count { it.outcome == Outcome.HELPED }
            val misses = decisive.size - wins
            val score = (wins + 1.0) / (wins + misses + missesOfAction + 2.0)
            Triple(tip,score,"$wins improvements, $misses misses")
        }
        if (ranked.isEmpty()) continue
        val fresh = ranked.filter { it.first != recent?.tip }.ifEmpty { ranked }
        val best = fresh.maxOf { it.second }
        val pool = fresh.filter { it.second == best }
        return TipChoices(group, pool.map { it.first }, pool.mapIndexed { i, t ->
            "${i+1}. ${t.first} (${t.third})"
        }.joinToString("\n"))
    }
    return TipChoices(SCREEN, emptyList(), "")
}
