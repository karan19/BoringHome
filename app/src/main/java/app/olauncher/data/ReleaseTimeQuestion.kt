package app.olauncher.data

import java.util.Locale

/** Deliberate confirmation after authenticating with the manager's offline recovery code. */
internal class ReleaseTimeQuestion(hour: Int, minute: Int) {
    init { require(hour in 0..23 && minute in 0..59) }
    private val start = hour * 60 + minute
    val displayedTime = String.format(Locale.ROOT, "%02d:%02d", hour, minute)
    fun accepts(input: String): Boolean {
        val match = Regex("""(\d{1,2}):(\d{2})""").matchEntire(input.trim()) ?: return false
        val hours = match.groupValues[1].toInt()
        val minutes = match.groupValues[2].toInt()
        return hours in 0..23 && minutes in 0..59 &&
            (hours * 60 + minutes) == (start + 1440 - 95) % 1440
    }
}
