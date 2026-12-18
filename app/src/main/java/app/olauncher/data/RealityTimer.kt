package app.olauncher.data

import kotlin.random.Random

/** Monotonic session clock. No app history or timer is written to disk. */
internal class RealityTimer(private val random: Random = Random.Default) {
    private fun interval() = random.nextInt(60, 181) * 1000L
    var remaining = interval()
        private set
    private val spent = mutableMapOf<String, Long>()

    fun reset() {
        spent.clear()
        remaining = interval()
    }

    fun advance(pkg: String?, millis: Long) {
        if (pkg == null || millis <= 0) return
        spent[pkg] = (spent[pkg] ?: 0L) + millis
        remaining = (remaining - millis).coerceAtLeast(0L)
    }

    fun prompt(pkg: String): Long? {
        if (remaining > 0) return null
        remaining = interval()
        return (spent[pkg] ?: 0L) / 60_000
    }
}

internal fun isRealityTarget(pkg: String, home: String, dialer: String?, slots: Set<String>) =
    pkg != home && pkg != dialer && pkg !in slots && pkg !in TrialApps.essentials &&
        pkg !in setOf("android", "com.android.systemui", "com.android.settings",
            "com.android.phone", "com.android.incallui", "com.samsung.android.incallui",
            "com.android.emergency", "com.google.android.permissioncontroller",
            "com.android.permissioncontroller", "com.android.packageinstaller",
            "com.google.android.packageinstaller", "com.samsung.android.packageinstaller")
