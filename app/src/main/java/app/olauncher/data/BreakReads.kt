package app.olauncher.data

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class BreakRead(val title: String, val source: String = "", val published: Long = 0,
                              val detail: String = "") {
    val generated get() = source.startsWith("Gemini Nano · ") && published == 0L
    val news get() = published > 0
    fun credit(): String {
        if (!news) return source.ifEmpty { "Fact" }
        val date = DateTimeFormatter.ofPattern("MMM d · HH:mm", Locale.ENGLISH)
            .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(published))
        return "$source · $date"
    }
    fun encode() = listOf(title,source,published.toString(),detail).joinToString("\t")
    companion object {
        fun decode(line: String): BreakRead? {
            val fields = line.split('\t')
            if (fields.size != 4 || fields.first().isBlank()) return null
            return BreakRead(fields[0], fields[1], fields[2].toLongOrNull() ?: return null, fields[3])
        }
    }
}

internal fun freshStories(feed: List<BreakRead>, now: Long, seen: Set<String>) =
    feed.filter { it.news && it.title !in seen && it.published in (now - 48 * 3600000L)..now }
        .distinctBy { it.title }

internal class ReadingDeck(var factIndex: Int, var newsNext: Boolean, stories: List<BreakRead>,
                           excluded: Set<String> = emptySet(), generated: List<BreakRead> = emptyList()) {
    val queued = ArrayDeque(generated.filter { it.generated && it.title !in excluded })
    private val pending = breakFacts.indices.map { breakFacts[(factIndex + it) % breakFacts.size] }
        .filterNot { it.title in excluded }.iterator()
    private val available = stories.iterator()
    fun hasFact() = queued.isNotEmpty() || pending.hasNext()
    fun hasStory() = available.hasNext()
    fun fact(): BreakRead {
        if (queued.isNotEmpty()) return queued.removeFirst()
        val next = pending.next()
        factIndex = (breakFacts.indexOf(next) + 1) % breakFacts.size
        return next
    }
    fun next(): BreakRead {
        if ((newsNext || !hasFact()) && available.hasNext()) {
            newsNext = false
            return available.next()
        }
        newsNext = true
        return fact()
    }
}

internal object BreakReads {
    private fun prefs(context: Context) = context.getSharedPreferences("break_reads", 0)

    private fun queue(context: Context) = prefs(context).getString("nano_queue","").orEmpty()
        .lines().mapNotNull(BreakRead::decode).filter { it.generated }

    @Synchronized fun ready(context: Context) = queue(context).size

    @Synchronized fun enqueue(context: Context, idea: BreakRead) {
        require(idea.generated)
        prefs(context).edit().putString("nano_queue", (queue(context) + idea).distinctBy { it.title }
            .joinToString("\n") { it.encode() }).apply()
    }

    fun update(context: Context, stories: List<BreakRead>) {
        prefs(context).edit().putString("feed", stories.joinToString("\n") { it.encode() }).apply()
    }

    // Prepared cards can be offscreen. Only visible titles spend a slot in the cycle.
    @Synchronized fun displayed(context: Context, card: BreakRead) {
        if (card.news || card !in breakFacts) return
        val p = prefs(context)
        val shown = p.getStringSet("shown_facts", emptySet()).orEmpty()
        if (card.title !in shown) p.edit().putStringSet("shown_facts", shown + card.title)
            .putString("last_fact", card.title).apply()
    }

    // Keep draws stable across glances, process restarts and Keep streak.
    @Synchronized fun cards(context: Context, seed: Long, earned: Long): List<BreakRead> {
        val count = (earned / FocusSession.BLOCK_MILLIS).toInt()
        val p = prefs(context)
        val key = if (count == 0) "preview" else "cards"
        val saved = if (p.getLong("seed_$key", -1) == seed) p.getString(key, "").orEmpty()
            .lines().mapNotNull(BreakRead::decode) else emptyList()
        if (saved.all { it.news || it.generated || it in breakFacts } && saved.size >= count.coerceAtLeast(1)) return saved.take(count.coerceAtLeast(1))
        val seen = p.getString("seen", "").orEmpty().lines().filter { it.isNotBlank() }
        val feed = p.getString("feed", "").orEmpty().lines().mapNotNull(BreakRead::decode)
        val shown = p.getStringSet("shown_facts", emptySet()).orEmpty()
        val reserved = saved.filterNot { it.news }.map { it.title }.toSet()
        val complete = breakFacts.all { it.title in shown }
        var cursor = p.getInt("fact", 0)
        if (complete && breakFacts[cursor % breakFacts.size].title == p.getString("last_fact", null)) cursor++
        val deck = ReadingDeck(cursor, p.getBoolean("newsNext", false),
            freshStories(feed, System.currentTimeMillis(), seen.toSet()),
            if (complete) reserved else shown + reserved, queue(context))
        val cards = saved.mapNotNull {
            if (it.news || it.generated || it in breakFacts) it else if (deck.hasFact()) deck.fact() else null
        }.toMutableList()
        if (count == 0 && cards.isEmpty()) cards.add(deck.fact())
        // If only a few ideas remain, show those before starting the next cycle.
        while (cards.size < count && (deck.hasFact() || deck.hasStory())) cards.add(deck.next())
        if (complete && cards.any { it in breakFacts && it.title !in reserved }) {
            p.edit().putStringSet("shown_facts",reserved).apply()
        }
        p.edit().putLong("seed_$key", seed).putString(key, cards.joinToString("\n") { it.encode() })
            .putString("nano_queue", deck.queued.joinToString("\n") { it.encode() })
            .putInt("fact", deck.factIndex).putBoolean("newsNext", deck.newsNext)
            .putString("seen", (seen + cards.filter { it.news }.map { it.title }).distinct().takeLast(512).joinToString("\n"))
            .apply()
        return cards
    }
}
