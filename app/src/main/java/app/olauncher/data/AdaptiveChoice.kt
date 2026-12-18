package app.olauncher.data

internal enum class PauseApp(val label: String, val pkg: String) {
    INSTAGRAM("Instagram", SharedQuota.PACKAGE),
    YOUTUBE("YouTube", SharedQuota.YOUTUBE),
    MUSIC("YouTube Music", MusicQuota.PACKAGE);

    companion object {
        fun lookup(pkg: String?) = entries.firstOrNull { it.pkg == pkg }
    }
}

internal data class Advice(val tip: String, val app: PauseApp? = null, val minutes: Int = 0)

// Model output can only index an immutable menu. Never parse an app name or duration from text.
internal fun adviceMenu(choices: TipChoices, used: Set<PauseApp>): List<Advice> {
    val menu = choices.options.map { Advice(it) }.toMutableList()
    for (tip in choices.options) {
        val rule = checkRules[choices.metric]?.find { it.tip == tip } ?: continue
        for (app in used) {
            if (choices.metric != app.label && choices.metric !in setOf(SCREEN, UNLOCKS)) continue
            for (minutes in listOf(15,30,45)) {
                if (minutes <= rule.minutes) menu.add(Advice(tip,app,minutes))
            }
        }
    }
    return menu
}

internal fun selectAdvice(menu: List<Advice>, output: String): Advice? =
    output.trim().toIntOrNull()?.takeIf { it in 1..menu.size }?.let { menu[it-1] }

internal fun canStartCheck(visible: Boolean, seen: Boolean, now: Long, midnight: Long, minutes: Int) =
    visible && !seen && minutes > 0 && now + minutes * 60000L <= midnight

internal fun activePause(pkg: String?, start: Long, end: Long, now: Long): PauseApp? =
    PauseApp.lookup(pkg)?.takeIf { start > 0 && now in start until end &&
        end - start in setOf(900000L,1800000L,2700000L) }
