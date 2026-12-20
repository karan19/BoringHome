package app.olauncher.data

import kotlin.math.abs

enum class InactivityKind { SCREEN_ON, SCREEN_OFF, LOCKED, UNLOCKED, NONESSENTIAL_USE, SHUTDOWN, STARTUP }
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
    val gridSeed: Long = 0,
    val blockStart: Long? = null,
) {
    val running get() = cursorWall > 0
    internal val grid get() = FocusGrid(earnedMillis, gridSeed)
    val filledSquares get() = grid.filledSquares
    // On a shorter goal, credit a still-active break only if the old goal had not been met.
    fun newlyQualifiedAt(previousMinutes: Int): Long? = cursorWall.takeIf {
        running && locked == true && trackingAvailable &&
            earnedMillis in GRID_MINUTES * 60_000L until previousMinutes * 60_000L
    }

    fun warningForLaunch(): Long? = earnedMillis.takeIf {
        shouldWarn(it) && locked == false && interactive == true
    }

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
        onCompleted: (Long) -> Unit = {},
    ): FocusSession = reconcileRanges(events, nowWall, nowElapsed, currentBoot, available,
        interactiveNow, lockedNow) { _, end -> onCompleted(end) }

    internal fun reconcileRanges(
        events: List<InactivityEvent>, nowWall: Long, nowElapsed: Long, currentBoot: Int,
        available: Boolean, interactiveNow: Boolean, lockedNow: Boolean,
        onRange: (Long?, Long) -> Unit,
    ): FocusSession {
        if (!running) return this
        fun rebase() = copy(earnedMillis = 0, blockStart = null,
            cursorWall = nowWall, interactive = interactiveNow, locked = lockedNow,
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
        var seed = gridSeed
        var began = if (longGap) null else blockStart
        for (event in events) {
            if (event.wallMillis < cursor) continue
            if (screen == false && keyguard == true) {
                // Credit the day the grid filled, even if the next wake is after midnight.
                var remaining = BLOCK_MILLIS - earned % BLOCK_MILLIS
                val interval = event.wallMillis - cursor
                if (interval > 0 && earned % BLOCK_MILLIS == 0L) began = cursor
                while (remaining <= interval) {
                    val end = cursor + remaining
                    onRange(began, end)
                    began = end.takeIf { remaining < interval }
                    remaining += BLOCK_MILLIS
                }
                earned += interval
            }
            when (event.kind) {
                InactivityKind.SCREEN_ON -> screen = true
                InactivityKind.SCREEN_OFF -> screen = false
                InactivityKind.LOCKED -> {
                    if (keyguard != true && earned == 0L) seed = event.wallMillis
                    keyguard = true
                }
                InactivityKind.UNLOCKED -> keyguard = false
                // An unlock pauses the break. Only actual scored use forfeits progress.
                InactivityKind.NONESSENTIAL_USE -> { earned = 0; began = null }
                InactivityKind.SHUTDOWN, InactivityKind.STARTUP -> {
                    screen = null; keyguard = null; earned = 0; began = null
                }
            }
            cursor = event.wallMillis
        }
        // No tail extrapolation. If live state contradicts history, discard that open gap.
        val mismatch = (screen != null && screen != interactiveNow) ||
            (keyguard != null && keyguard != lockedNow)
        if (lockedNow && keyguard != true && earned == 0L) seed = nowWall
        return copy(earnedMillis = earned, gridSeed = seed, blockStart = began,
            cursorWall = if (mismatch) nowWall else cursor,
            interactive = if (mismatch) interactiveNow else screen,
            locked = if (mismatch) lockedNow else keyguard,
            checkedWall = nowWall, checkedElapsed = nowElapsed, trackingAvailable = true,
            verificationLost = verificationLost || mismatch || longGap)
    }

    companion object {
        // Preserve already credited passes and carry only their remainder into the new pass.
        fun migrateProgress(millis: Long, previousMinutes: Int): Long {
            if (previousMinutes !in 1 until GRID_MINUTES) return millis
            val previous = previousMinutes * 60_000L
            return millis / previous * BLOCK_MILLIS + millis % previous
        }

        const val GRID_MINUTES = 50
        const val BLOCK_MILLIS = GRID_MINUTES * 60_000L
        // Give short breaks a grace period before prompting on a nonessential launch.
        const val GRACE_MINUTES = 3
        fun shouldWarn(earnedMillis: Long) =
            earnedMillis % BLOCK_MILLIS >= GRACE_MINUTES * 60_000L

        const val MAX_HISTORY_GAP = 24 * 60 * 60_000L
        const val CLOCK_TOLERANCE = 2_000L
    }
}

/** Each pass paints over the previous grid, leaving a full grid at exact boundaries. */
internal class FocusGrid(earnedMillis: Long, seed: Long = 0) {
    private val minutes = earnedMillis.coerceAtLeast(0L) / 60_000L
    val filledSquares = minutes.coerceAtMost(FocusSession.GRID_MINUTES.toLong()).toInt()
    val currentMinute = if (minutes == 0L) 0 else ((minutes - 1) % FocusSession.GRID_MINUTES).toInt() + 1
    val remainingSquares get() = FocusSession.GRID_MINUTES - currentMinute
    private val previousPasses = (minutes - currentMinute) / FocusSession.GRID_MINUTES

    // Shuffle minute labels in place. Reserve the bottom-right goal marker for the final minute.
    private val minuteByCell = IntArray(FocusSession.GRID_MINUTES) { it + 1 }.apply {
        val random = java.util.Random(seed + previousPasses)
        for (index in lastIndex - 1 downTo 1) {
            val other = random.nextInt(index + 1)
            val saved = this[index]
            this[index] = this[other]
            this[other] = saved
        }
    }

    fun labelAt(index: Int): Int? = minuteByCell[index].takeIf {
        it == currentMinute || it == FocusSession.GRID_MINUTES
    }

    fun shadeAt(index: Int): Int {
        val passes = previousPasses + if (minuteByCell[index] <= currentMinute) 1 else 0
        return passes.coerceAtMost(4L).toInt()
    }
}
