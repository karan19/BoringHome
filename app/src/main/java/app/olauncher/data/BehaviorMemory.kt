package app.olauncher.data

import android.content.Context
import java.util.Locale

// Only confirmed suspensions, keyed by app and scheduled start. No app content or model text.
internal data class PauseRecord(val app: PauseApp, val from: Long, val until: Long, val kind: String)

internal class BehaviorMemory(private val context: Context) {
    private val prefs = context.createDeviceProtectedStorageContext().getSharedPreferences("monk_outcomes",0)

    fun confirm(app: PauseApp, window: MonkWindow, kind: String, now: Long) {
        if (!window.active(now)) return
        val key = "${app.name}_${window.start}"
        if (!prefs.contains(key)) prefs.edit().putString(key,"$now,${window.end},$kind").apply()
    }

    fun cancel(now: Long) {
        val edit = prefs.edit()
        for ((key,v) in prefs.all) {
            val r = decode(key,v) ?: continue
            if (r.until > now) edit.putString(key,"${r.from},$now,${r.kind}")
        }
        edit.apply()
    }

    private fun decode(key: String, value: Any?): PauseRecord? = runCatching {
        val (from,end,kind) = (value as String).split(",")
        require(kind in setOf("SESSION","OPENS","DAILY","SCHEDULE"))
        PauseRecord(PauseApp.valueOf(key.substringBefore('_')),from.toLong(),end.toLong(),kind)
    }.getOrNull()

    fun read(days: List<DailyUsage>): BehaviorStats {
        val today = days.first().start
        val cutoff = dayStarts(today,30).last()
        val edit = prefs.edit()
        // Never treat pre-install days as evidence that no pause ran.
        val since = prefs.getLong("since",today).coerceAtLeast(cutoff)
        edit.putLong("since",since)
        val records = prefs.all.mapNotNull { (key,v) ->
            val r = decode(key,v) ?: return@mapNotNull null
            if (r.until <= cutoff) { edit.remove(key); null } else r
        }
        edit.apply()
        return BehaviorStats(days, since, records, FocusStore(context).todayRanges(System.currentTimeMillis()))
    }
}

private fun Double.num() = String.format(Locale.US,"%.1f",this)
private fun Double.delta() = if (this > 0) "+${num()}" else num()

internal class BehaviorStats(days: List<DailyUsage>, since: Long, records: List<PauseRecord>, streaks: List<StreakRange> = emptyList()) {
    val today = days.first()
    val timeline = timelineContext(streaks, today.unlockEvents)
    val history = selectDays(days,30).filterNot { it.partial }
    private val boundaries = dayStarts(today.start,30).zipWithNext().associate { (end,start) -> start to end }
    private val observed = history.filter { it.start > since && it.start in boundaries }
    private val byDay = observed.associateWith { d ->
        records.filter { it.from < boundaries.getValue(d.start) && it.until > d.start }
    }
    private val baseline = observed.filter { byDay.getValue(it).isEmpty() }

    private fun List<DailyUsage>.avg(get: (DailyUsage) -> Long) = map(get).average() / MONK_MINUTE
    val trend = if (history.isEmpty()) "No complete days yet." else
        "${history.size} complete days in the past 30 · daily average **${history.avg { it.screenMillis }.num()} min** and **${history.map { it.unlocks }.average().num()} unlocks**."

    // Separate single-app days from group days. Compare outcomes, not just time in the paused app.
    val comparisons = buildList {
        if (baseline.size < 2) return@buildList
        for (app in PauseApp.entries + listOf(null)) {
            val sample = observed.filter { d ->
                val targets = byDay.getValue(d).map { it.app }.toSet()
                if (app == null) targets.size > 1 else targets == setOf(app)
            }
            if (sample.size < 2) continue
            fun diff(get: (DailyUsage) -> Long) = (sample.avg(get) - baseline.avg(get)).delta()
            val change = sample.map { it.unlocks }.average() - baseline.map { it.unlocks }.average()
            val pauses = sample.flatMap { byDay.getValue(it) }.distinct()
            val minutes = pauses.avgDuration()
            val common = pauses.groupingBy { it.kind }.eachCount().maxByOrNull { it.value }!!.key
            val reason = when (common) {
                "SESSION" -> "continuous use"
                "OPENS" -> "return visits"
                "DAILY" -> "combined time"
                else -> "scheduled"
            }
            val shift = if (app == null) "" else
                ", ${app.label} ${diff { it.foregroundMillis[app.pkg] ?: 0L }} min, other entertainment ${diff { it.entertainmentMillis - (it.foregroundMillis[app.pkg] ?: 0L) }} min"
            add("${app?.label ?: "Multiple apps"} · ${sample.size} days vs ${baseline.size} without recorded pauses. " +
                "Most common trigger: $reason. Average pause $minutes min. " +
                "Nonessential time ${diff { it.screenMillis }} min/day, unlocks ${change.delta()}/day$shift.")
        }
    }
    private fun List<PauseRecord>.avgDuration() = map { (it.until-it.from).coerceAtLeast(0L) }.average()
        .div(MONK_MINUTE).num()

    val feedback = buildString {
        appendLine(trend)
        appendLine(timeline)
        if (history.isNotEmpty()) for (app in PauseApp.entries) {
            appendLine("${app.name} mean min/day ${history.avg { it.foregroundMillis[app.pkg] ?: 0L }.num()}")
        }
        if (comparisons.isEmpty()) append("Too few tracked days to evaluate pauses. Do not assume efficacy.")
        else {
            appendLine("30-day associations only. Busy days can trigger pauses. Compare overall minutes and unlocks.")
            appendLine(comparisons.joinToString("\n"))
            append("Prefer patterns linked to lower overall use. If time shifted or unlocks rose, change timing or session thresholds instead of lengthening the pause. Never infer causation.")
        }
    }
}
