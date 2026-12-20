package app.olauncher.data

import android.app.KeyguardManager
import android.content.Context
import app.olauncher.management.AdaptivePause
import app.olauncher.management.MonkMode
import android.os.PowerManager
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex

internal class ReviewStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("daily_review", Context.MODE_PRIVATE)
    private fun today() = dayStarts(System.currentTimeMillis(),0).first()
    fun check(day: Long): TipCheck? {
        val plan = loadPlan(day) ?: return null
        val issued = prefs.getLong("seen_$day",0)
        if (issued < day || plan.tried != null) return null
        return TipCheck(ruleFor(plan) ?: return null,issued)
    }

    // Called only after the review dialog draws the current suggestion while unlocked.
    fun displayed(text: String) {
        val day = today()
        val now = System.currentTimeMillis()
        if (prefs.getLong("day",0) != day || prefs.getLong("reviewVersion",0) != 2L) return
        val plan = loadPlan(day) ?: return
        val rule = ruleFor(plan) ?: return
        if (!text.startsWith(plan.tip) || text != read() || !canStartCheck(visible(),
                prefs.contains("seen_$day"),now,SharedQuota.midnight(),rule.minutes)) return
        if (!prefs.edit().putLong("seen_$day",now).commit()) return
        if (MonkMode(context).enabled) return
        val app = PauseApp.lookup(prefs.getString("pause_$day",null)) ?: return
        val length = prefs.getInt("minutes_$day",0)
        val started = length in 1..rule.minutes && AdaptivePause(context).start(app,length,now)
        prefs.edit().putBoolean("started_$day",started).apply()
    }

    // Only operational status and an allowlisted pause ID. No review text or usage totals.
    fun hasStarted() = prefs.contains("seen_${today()}")

    fun diagnostics(): String {
        val day = today()
        val check = check(day)
        val state = when {
            check != null -> if (System.currentTimeMillis() < check.end) "running" else "finished"
            prefs.contains("seen_$day") -> "seen"
            loadPlan(day) != null -> "not-started"
            else -> "no-plan"
        }
        val selected = PauseApp.lookup(prefs.getString("pause_$day",null))
        val duration = prefs.getInt("minutes_$day",0).takeIf { it in listOf(15,30,45) }
        return "ReviewStatus timer=$state selected=${selected?.name} pauseMinutes=$duration checkMinutes=${loadPlan(day)?.let(::ruleFor)?.minutes} " +
            "started=${prefs.getBoolean("started_$day",false)} active=${AdaptivePause(context).active != null}"
    }

    fun read(): String {
        val day = today()
        if (prefs.getLong("day",0) != day || prefs.getLong("reviewVersion",0) != 2L) return "Preparing your review…"
        val body = prefs.getString("body", null) ?: return "Preparing your review…"
        val plan = loadPlan(day) ?: return body
        if (!body.startsWith(plan.tip)) return body
        val rule = ruleFor(plan) ?: return body
        val check = check(day)
        val app = PauseApp.lookup(prefs.getString("pause_$day",null))
        val adaptive = AdaptivePause(context)
        val monk = MonkMode(context).enabled
        val format = android.text.format.DateFormat.getTimeFormat(context)
        fun time(t: Long) = format.format(java.util.Date(t))
        val status = buildString {
            if (check == null) {
                if (System.currentTimeMillis() + rule.minutes * 60000L > SharedQuota.midnight())
                    append("Too late to finish today · no check or pause")
                else if (app != null && adaptive.enabled && !monk) append("${app.label} · ${prefs.getInt("minutes_$day",0)} min pause")
            } else {
                if (app != null) {
                    append(when {
                        adaptive.active == app -> "${app.label} paused until ${time(adaptive.until)}"
                        prefs.getBoolean("started_$day",false) -> "${app.label} · adaptive pause ended"
                        else -> "No adaptive pause applied"
                    })
                    append("\n")
                }
                else append(if (monk) "Monk mode manages pauses separately\n" else "Advice only · No app paused\n")
                val state = if (System.currentTimeMillis() < check.end) "Check running" else "Check finished"
                append("$state · ${time(check.start)} – ${time(check.end)}")
            }
        }
        val source = when (prefs.getString("source_$day", null)) {
            "nano" -> "Gemini Nano selection"
            "local" -> "Local fallback"
            else -> if (app != null) "Gemini Nano selection" else "Daily suggestion"
        }
        return plan.tip + "\n\n" + status + "\n" + source + body.removePrefix(plan.tip)
    }

    fun observe(update: (String) -> Unit): () -> Unit {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            update(read())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun visible() = context.getSystemService(PowerManager::class.java).isInteractive &&
        !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    // Freeze the comparison before the seven baseline days roll out of UsageHistory.
    private fun memory(day: Long, days: List<DailyUsage>? = null): List<TipRecord> {
        val edit = prefs.edit()
        val records = memoryDays(day).mapNotNull { date ->
            val savedPlan = loadPlan(date) ?: return@mapNotNull null
            val seen = prefs.contains("seen_$date")
            val match = if (seen) savedPlan.matched ?: days?.firstOrNull { it.start == date && !it.partial }?.tipMatched else null
            if (match != null && savedPlan.matched == null) edit.putBoolean("matched_$date",match)
            val assisted = if (prefs.getBoolean("started_$date",false)) PauseApp.lookup(prefs.getString("pause_$date",null)) else null
            val plan = savedPlan.copy(matched = match, assisted = assisted)
            val saved = prefs.getString("outcome_$date", null)
            val outcome = Outcome.entries.firstOrNull { it.name == saved }
                ?: if (days == null) Outcome.UNKNOWN else grade(plan, days)
            if (saved == null && outcome != Outcome.UNKNOWN) edit.putString("outcome_$date", outcome.name)
            TipRecord(plan, outcome)
        }
        if (days != null) {
            val keep = memoryDays(day) + day
            prefs.all.keys.filter { it.substringAfter('_').toLongOrNull()?.let { date -> date !in keep } == true }
                .forEach { edit.remove(it) }
            edit.apply()
        }
        return records
    }

    fun history(): String {
        val records = memory(today())
        if (records.isEmpty()) return "Your first automatic result appears after a complete day."
        val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
        val tried = records.filter { it.plan.followed == true && it.outcome != Outcome.UNKNOWN }
        val wins = tried.count { it.outcome == Outcome.HELPED }
        val rows = records.joinToString("\n\n") {
            val result = when (it.plan.tried) {
                true -> it.outcome.label
                false -> "Skipped"
                null -> when (it.plan.matched) {
                    true -> "Matched · ${it.outcome.label}"
                    false -> "Did not match"
                    null -> if (prefs.contains("seen_${it.plan.day}")) "Insufficient evidence" else "Not evaluated"
                }
            }
            val assist = it.plan.assisted?.let { app -> " · ${app.label} paused" }.orEmpty()
            "${date.format(java.util.Date(it.plan.day))} · $result$assist\n${it.plan.tip}\n${it.plan.target}"
        }
        return "$wins improvements across ${tried.size} measured attempts. Compared with up to seven earlier days.\n\n$rows"
    }

    // A retry must never grade today's draft.
    private fun loadPlan(day: Long): CoachPlan? {
        val metric = prefs.getString("metric_$day", null) ?: return null
        if (metric !in reviewApps && metric != SCREEN && metric != UNLOCKS) return null
        val tip = prefs.getString("tip_$day", null) ?: return null
        return CoachPlan(day, metric, prefs.getInt("limit_$day", 0), tip,
            if (prefs.contains("tried_$day")) prefs.getBoolean("tried_$day",false) else null,
            if (prefs.contains("matched_$day")) prefs.getBoolean("matched_$day",false) else null)
    }

    private fun savePlan(plan: CoachPlan, body: String, advice: Advice? = null) {
        val day = plan.day
        val edit = prefs.edit()
        edit.putString("source_$day", if (advice == null) "local" else "nano")
        edit.putString("pause_$day",advice?.app?.pkg).putInt("minutes_$day",advice?.minutes ?: 0)
        edit.putLong("reviewVersion",2).putLong("day",day).putString("body",body).putLong("retry",0)
            .putString("tip_$day",plan.tip).putString("metric_$day",plan.metric)
            .putInt("limit_$day",plan.limit).apply()
    }

    suspend fun refresh() {
        val now = System.currentTimeMillis()
        val day = today()
        val saved = prefs.getLong("day",0)
        val upgrade = saved == day && prefs.getLong("reviewVersion",0) != 2L
        if ((!upgrade && !reviewDue(day,saved,prefs.getLong("retry",0),now)) ||
            !visible() || !mutex.tryLock()) return
        try {
            val days = withContext(Dispatchers.IO) { UsageHistory.load(context,now) } ?: return saveFailure(day, now)
            val yesterday = dayStarts(now,1).last()
            val records = memory(day,days)
            val evaluated = records.filter { it.plan.followed != null }
            val review = dailyReview(days,now,evaluated.firstOrNull { it.plan.day == yesterday }?.plan,evaluated)
            fun save(body: String, retry: Long = 0) {
                prefs.edit().putLong("reviewVersion",2).putLong("day",day).putString("body",body).putLong("retry",retry).apply()
            }
            if (review == null) {
                save("Yesterday’s history is missing. Keep Usage Access enabled for tomorrow’s review.", now + 3600000)
                return
            }
            if (!visible()) return
            val local = review.fallback + "\n\n" + review.facts
            if (review.choices.options.isEmpty()) {
                save(local)
                return
            }
            // Publish one stable action. Returning to Home cannot restart its measurement window.
            try {
                val suggestion = NanoCoach.daily(review,!MonkMode(context).enabled && AdaptivePause(context).let { it.enabled && it.canExpire })
                currentCoroutineContext().ensureActive()
                if (today() != day) return
                if (suggestion != null) {
                    savePlan(review.plan.copy(tip = suggestion.tip), suggestion.tip + "\n\n" + review.facts, suggestion)
                    android.util.Log.i("BoringNano", "Daily review ready")
                } else savePlan(review.plan, local)
            } catch (cancel: CancellationException) {
                if (today() == day) savePlan(review.plan,local)
                throw cancel
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: RuntimeException) {
            saveFailure(day, now)
        } finally { mutex.unlock() }
    }

    private fun saveFailure(day: Long, now: Long) {
        prefs.edit().putLong("reviewVersion",2).putLong("day", day).putLong("retry", now + 3600000)
            .putString("body","Usage unavailable. Boring Home will try again later.").apply()
    }

    private companion object { val mutex = Mutex() }
}
