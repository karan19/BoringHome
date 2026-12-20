package app.olauncher.data

internal data class MonkRule(val session: Int, val opens: Int, val window: Int, val pause: Int)
internal data class MonkRules(val apps: Map<PauseApp, MonkRule>, val total: Int, val groupPause: Int)

internal fun rulePrompt(request: MonkRequest) = """
    You set positive limits for future use. This is NOT a decision to pause now.
    ${request.evidence}
    Even for unused or currently ineligible apps, choose valid future thresholds. Never use zero.
    Choose stricter limits for repeated distractions. Only use the following format, no explanation.
    First three rows: app, session minutes 1..60, opens 2..10, window minutes 5..120, pause minutes 1..360.
    Last row: TOTAL, daily minutes 1..180, group pause minutes 1..360.
    Write exactly four rows, with a label and space-separated positive integers.
    INSTAGRAM session opens window pause
    YOUTUBE session opens window pause
    MUSIC session opens window pause
    TOTAL daily pause
    Replace each lowercase word with a number based on usage. Only return the four rows.
""".trimIndent()

internal fun MonkRules.encode(): String = (PauseApp.entries.map { app ->
    val r = apps.getValue(app)
    "${app.name} ${r.session} ${r.opens} ${r.window} ${r.pause}"
} + "TOTAL $total $groupPause").joinToString("\n")

// Normalize presentation only. Never supply, clamp or infer any model-selected number.
private fun ruleLines(text: String): List<String> {
    val trimmed = text.trim()
    val content = if (trimmed.startsWith("```") && trimmed.endsWith("```"))
        trimmed.substringAfter('\n',"").removeSuffix("```") else trimmed
    return content.lineSequence().filter { it.isNotBlank() }.map {
        it.trim().removePrefix("- ").removePrefix("* ").replace("**","")
            .replace(Regex("""(?<=\d),\s*""")," ").uppercase(java.util.Locale.ROOT)
    }.toList()
}

internal suspend fun generateMonkRules(
    request: MonkRequest,
    diagnostic: (String) -> Unit,
    generate: suspend (String) -> String?
): MonkRules? {
    val first = generate(rulePrompt(request)) ?: run {
        diagnostic("No model response")
        return null
    }
    parseMonkRules(first)?.let { return it }
    diagnostic("Invalid full plan, requesting individual limits")
    val rows = mutableListOf<String>()
    for (key in PauseApp.entries.map { it.name } + "TOTAL") {
        val format = if (key == "TOTAL")
            "two integers: combined daily minutes (1..180), then pause minutes for all three apps (1..360)"
        else "four integers: continuous minutes (1..60), opens (2..10), rolling window minutes (5..120), pause minutes (1..360)"
        val prompt = """
            ${request.evidence}
            Choose FUTURE limits only for $key. Set positive thresholds even if currently ineligible.
            Return $format. No zero. Output one line, numbers only, separated by spaces.
        """.trimIndent()
        val reply = generate(prompt) ?: run { diagnostic("No response for $key"); return null }
        val line = if (reply.length <= 128) ruleLines(reply).singleOrNull() else null
        if (line == null) { diagnostic("Invalid response shape for $key"); return null }
        val row = if (line.substringBefore(" ").removeSuffix(":") == key) line else "$key $line"
        if (parseRuleRow(row) == null) { diagnostic("Invalid bounds or fields for $key"); return null }
        rows.add(row)
    }
    return parseMonkRules(rows.joinToString("\n"))
}

private fun parseRuleRow(line: String): Pair<String,List<Int>>? {
    val fields = line.trim().split(Regex("\\s+"))
    val key = fields.first().removeSuffix(":")
    val numbers = fields.drop(1).map {
        if (it.length !in 1..3 || it.any { c -> c !in '0'..'9' }) return null
        it.toInt()
    }
    val bounds = when {
        key == "TOTAL" -> listOf(1..180, 1..MONK_MAX)
        PauseApp.entries.any { it.name == key } -> listOf(1..60, 2..10, 5..120, 1..MONK_MAX)
        else -> return null
    }
    if (numbers.size != bounds.size || numbers.indices.any { numbers[it] !in bounds[it] }) return null
    return key to numbers
}

internal fun parseMonkRules(text: String): MonkRules? {
    if (text.length > 512) return null
    val lines = ruleLines(text)
    if (lines.size != PauseApp.entries.size + 1) return null
    val rows = lines.map { parseRuleRow(it) ?: return null }.toMap()
    if (rows.size != lines.size) return null
    val apps = PauseApp.entries.associateWith { app ->
        val (session,opens,window,pause) = rows.getValue(app.name)
        MonkRule(session,opens,window,pause)
    }
    val (total,pause) = rows.getValue("TOTAL")
    return MonkRules(apps,total,pause)
}

internal enum class MonkReason { SESSION, OPENS, DAILY }
internal data class MonkTrigger(val reason: MonkReason, val minutes: Int)

/** Replay Android foreground transitions. Only the three package identities survive a sample. */
internal class MonkMeter(val start: Long) {
    private var cursor = start - 3 * 3600_000L
    private var screen = false
    private var unlocked = false
    private var previous: PauseApp? = null
    private var interrupted = false
    private var pausedAt: Long? = null
    private val visits = mutableMapOf<PauseApp, MutableList<Long>>()
    private var sessionMillis = 0L
    private var totalMillis = 0L
    private var activity = ""
    var active: PauseApp? = null
        private set

    private fun endSession() {
        active = null
        previous = null
        interrupted = false
        pausedAt = null
        sessionMillis = 0
        activity = ""
    }

    private fun activate(app: PauseApp, at: Long) {
        if (previous != app || (!interrupted && pausedAt?.let { at - it > 2000L } == true)) {
            sessionMillis = 0L
            if (at >= start) visits.getOrPut(app) { mutableListOf() }.add(at)
        }
        previous = app
        active = app
        interrupted = false
        pausedAt = null
    }

    fun advance(at: Long) {
        if (at <= cursor) return
        if (active != null && screen && unlocked) {
            val delta = (at - maxOf(start,cursor)).coerceAtLeast(0L)
            sessionMillis += delta
            totalMillis += delta
        }
        cursor = at
    }

    fun event(at: Long, signal: Signal, pkg: String, name: String) {
        if (at < cursor) return
        advance(at)
        when (signal) {
            Signal.OFF, Signal.RESET -> { screen = false; unlocked = false; endSession() }
            Signal.LOCK -> { unlocked = false; endSession() }
            Signal.ON -> screen = true
            Signal.UNLOCK -> unlocked = true
            Signal.RESUME -> {
                val app = PauseApp.lookup(pkg)
                when {
                    app != null -> { activate(app, at); activity = name }
                    pkg == HOME && name.endsWith(".RealityActivity") -> { active = null; interrupted = true }
                    pkg == "com.android.systemui" || pkg == "android" -> {
                        active = null
                        if (pausedAt == null) pausedAt = at
                    }
                    else -> endSession()
                }
            }
            Signal.PAUSE -> if (active?.pkg == pkg && name == activity) {
                active = null
                pausedAt = at
            }
        }
    }

    fun trigger(rules: MonkRules, dailyUsed: Boolean, after: Long): MonkTrigger? {
        val app = active ?: return null
        if (!screen || !unlocked || cursor < after) return null
        val rule = rules.apps.getValue(app)
        val opens = visits[app].orEmpty().count { it >= after && it > cursor - rule.window * MONK_MINUTE }
        return when {
            !dailyUsed && totalMillis >= rules.total * MONK_MINUTE -> MonkTrigger(MonkReason.DAILY, rules.groupPause)
            sessionMillis >= rule.session * MONK_MINUTE -> MonkTrigger(MonkReason.SESSION, rule.pause)
            opens >= rule.opens -> MonkTrigger(MonkReason.OPENS, rule.pause)
            else -> null
        }
    }
}
