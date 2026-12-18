package app.olauncher.data

/** One view on entry, then one per settled page change. Replays do not scroll. */
internal class ReelTracker {
    private var inside = false
    private var page: Int? = null
    private var item: Int? = null

    private var interrupted = false

    fun pause() {
        interrupted = inside
    }

    fun leave() {
        interrupted = false
        inside = false
        page = null
        item = null
    }

    fun visible(index: Int?, marker: Int?, moved: Boolean): Boolean {
        val changed = when {
            !inside -> true
            interrupted && marker != null && marker == item -> false
            interrupted && marker != null && item != null -> true
            !moved -> false
            index != null && page != null && index != page -> true
            marker != null && item != null -> marker != item
            index != null && page != null -> false
            else -> true
        }
        interrupted = false
        inside = true
        if (index != null) page = index
        if (marker != null) item = marker
        return changed
    }
}

internal fun reelTotal(savedDay: Int, today: Int, saved: Int) = if (savedDay == today) saved else 0
