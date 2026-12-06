package app.olauncher.data

import kotlin.math.abs

enum class InactivityKind { SCREEN_ON, SCREEN_OFF, LOCKED, UNLOCKED, SHUTDOWN, STARTUP }
data class InactivityEvent(val wallMillis: Long, val kind: InactivityKind)

/** Accounts closed intervals only; using the screen never advances a session. */
data class FocusSession(
    val earnedMillis: Long = 0,
    val cursorWall: Long = 0,
    val interactive: Boolean? = null,
    val locked: Boolean? = null,
    val checkedWall: Long = 0,
    val checkedElapsed: Long = 0,
    val bootCount: Int = -1,
    val trackingAvailable: Boolean = false,
    val verificationLost: Boolean = false,
) {
    val running get() = cursorWall > 0
    val filledSquares get() = (earnedMillis / 60_000L).coerceIn(0, GRID_MINUTES.toLong()).toInt()

    fun canReplay(nowWall: Long, nowElapsed: Long, currentBoot: Int): Boolean =
        running && trackingAvailable && currentBoot == bootCount &&
            nowWall >= cursorWall && nowElapsed >= checkedElapsed &&
            abs((nowWall - checkedWall) - (nowElapsed - checkedElapsed)) <= CLOCK_TOLERANCE

    fun resume(wall: Long, elapsed: Long, boot: Int, interactiveNow: Boolean, lockedNow: Boolean): FocusSession {
        require(wall > 0 && elapsed >= 0)
        return copy(cursorWall = wall, interactive = interactiveNow, locked = lockedNow,
            checkedWall = wall, checkedElapsed = elapsed, bootCount = boot, trackingAvailable = true)
    }

    fun pause() = FocusSession()

    fun reconcile(
        events: List<InactivityEvent>,
        nowWall: Long,
        nowElapsed: Long,
        currentBoot: Int,
        available: Boolean,
        interactiveNow: Boolean,
        lockedNow: Boolean,
    ): FocusSession {
        if (!running) return this
        fun rebase() = copy(earnedMillis = 0, cursorWall = nowWall, interactive = interactiveNow, locked = lockedNow,
            checkedWall = nowWall, checkedElapsed = nowElapsed, bootCount = currentBoot,
            trackingAvailable = available, verificationLost = true)
        if (!available || !canReplay(nowWall, nowElapsed, currentBoot)) return rebase()
        // Out-of-order/future data is unverified, rather than being silently rearranged.
        if (events.zipWithNext().any { (a, b) -> a.wallMillis > b.wallMillis } ||
            events.any { it.wallMillis > nowWall }) return rebase()
        // Android can prune old events. For a long absence, use only intervals whose
        // two starting conditions can be established again from the retained history.
        val longGap = nowWall - cursorWall > MAX_HISTORY_GAP
        if (longGap && events.isEmpty()) return rebase()
        var cursor = cursorWall
        var screen = if (longGap) null else interactive
        var keyguard = if (longGap) null else locked
        var earned = if (longGap) 0L else earnedMillis
        for (event in events) {
            if (event.wallMillis < cursor) continue
            if (screen == false && keyguard == true)
                earned += event.wallMillis - cursor
            when (event.kind) {
                InactivityKind.SCREEN_ON -> screen = true
                InactivityKind.SCREEN_OFF -> screen = false
                InactivityKind.LOCKED -> keyguard = true
                InactivityKind.UNLOCKED -> { keyguard = false; earned = 0 }
                InactivityKind.SHUTDOWN, InactivityKind.STARTUP -> { screen = null; keyguard = null; earned = 0 }
            }
            cursor = event.wallMillis
        }
        // No tail extrapolation. If live state contradicts history, discard that open gap.
        val mismatch = (screen != null && screen != interactiveNow) ||
            (keyguard != null && keyguard != lockedNow)
        return copy(earnedMillis = if (lockedNow) earned else 0,
            cursorWall = if (mismatch) nowWall else cursor,
            interactive = if (mismatch) interactiveNow else screen,
            locked = if (mismatch) lockedNow else keyguard,
            checkedWall = nowWall, checkedElapsed = nowElapsed, trackingAvailable = true,
            verificationLost = verificationLost || mismatch || longGap)
    }

    companion object {
        const val GRID_MINUTES = 120
        const val MAX_HISTORY_GAP = 24 * 60 * 60_000L
        const val CLOCK_TOLERANCE = 2_000L
    }
}
