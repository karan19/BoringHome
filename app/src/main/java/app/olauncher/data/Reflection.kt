package app.olauncher.data

import java.util.Locale

internal data class Reflection(val day: Long, val observation: String, val action: String,
                               val society: String, val projection: String) {
    fun summary() = listOf(observation, action, society).filter { it.isNotBlank() }.joinToString(" ")

    // The projection intentionally repeats. Only compare original prose.
    fun overlaps(other: Reflection): Boolean {
        fun words(text: String) = Regex("[\\p{L}]+").findAll(text.lowercase(Locale.ROOT))
            .map { it.value }.filter { it.length > 2 }.toSet()
        fun similar(a: String, b: String): Boolean {
            val x = words(a)
            val y = words(b)
            return x.isNotEmpty() && y.isNotEmpty() && 2.0 * x.intersect(y).size >= 0.72 * (x.size + y.size)
        }
        val previous = listOf(other.observation, other.action, other.society)
        return similar(summary(),other.summary()) || listOf(observation,action,society).any { part ->
            previous.any { similar(part,it) }
        }
    }
}

internal fun parseReflection(raw: String, day: Long, projection: String): Reflection? {
    if (raw.length > 1800) return null
    val lines = raw.lines().map {
        it.replace("*","").trim().replace(Regex("""^(?:[-•]|[123][.)])\s*"""), "")
            .replace(Regex("""(?i)^(?:observation|action|society|reflection|projection|line (?:one|two|three))\s*:\s*"""), "")
            .replace(Regex("""\s+"""), " ").trim()
    }.filter { it.isNotBlank() }
    val parts = lines.flatMap { it.split(Regex("""(?<=[.!?])\s+""")) }
    if (parts.size !in 2..6 || parts.toSet().size != parts.size || raw.length < 45) return null
    val prohibited = Regex("""(?i)\d|[<>#\[\]`|]|https?:|instagram|youtube|whatsapp|dopamine|brain damage|diagnos""")
    if (parts.any { it.length !in 5..450 || prohibited.containsMatchIn(it) || it.count(Char::isLetter) < 3 }) return null
    return Reflection(day,parts[0],parts[1],parts.drop(2).joinToString(" "),projection)
}

internal class ReflectionHistory(val recent: List<Reflection>) {
    fun current(day: Long) = recent.firstOrNull { it.day == day }
    fun accept(item: Reflection): ReflectionHistory? {
        if (recent.any { it.overlaps(item) }) return null
        return ReflectionHistory(listOf(item) + recent.take(29))
    }
}
