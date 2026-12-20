package app.olauncher.data

/** Use the same foreground intervals as the unlock score, including launches outside Home. */
internal class FocusReplay(start: Long, session: FocusSession?, excluded: Set<String>) {
    private val events = mutableListOf<InactivityEvent>()
    private val usage = session?.let {
        UsageTimeline(listOf(start), excluded = excluded, onCountedUse = { time ->
            events.add(InactivityEvent(time, InactivityKind.NONESSENTIAL_USE))
        }).apply {
            if (it.interactive == true) event(start, Signal.ON)
            if (it.locked == false) event(start, Signal.UNLOCK)
        }
    }

    fun event(time: Long, type: Signal, pkg: String = "", activity: String = "") {
        // Credit the preceding interval before adding a lock or screen transition.
        usage?.event(time, type, pkg, activity)
        val kind = when (type) {
            Signal.ON -> InactivityKind.SCREEN_ON
            Signal.OFF -> InactivityKind.SCREEN_OFF
            Signal.LOCK -> InactivityKind.LOCKED
            Signal.UNLOCK -> InactivityKind.UNLOCKED
            Signal.RESET -> InactivityKind.SHUTDOWN
            Signal.RESUME, Signal.PAUSE -> return
        }
        events.add(InactivityEvent(time, kind))
    }

    fun finish(now: Long): List<InactivityEvent> {
        usage?.finish(now)
        return events
    }
}
