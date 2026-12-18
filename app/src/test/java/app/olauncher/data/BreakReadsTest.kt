package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class BreakReadsTest {
    private val now = 1800000000000L
    private val news = BreakRead("A science headline", "Science", now, "A short excerpt.")
    @Test fun oneCardPerBlockIncludingAcrossNewSessions() {
        val deck = ReadingDeck(0,false,listOf(news))
        assertFalse(deck.next().news)
        val resumed = ReadingDeck(deck.factIndex, deck.newsNext, listOf(news, news.copy(title="Other")))
        assertEquals(listOf(true,false,true,false), List(4) { resumed.next().news })
        assertEquals(3, resumed.factIndex)
    }
    @Test fun offlineFallbackKeepsNewsNext() {
        val deck = ReadingDeck(0,true,emptyList())
        assertFalse(deck.next().news)
        assertTrue(deck.newsNext)
        assertEquals(breakFacts.size, breakFacts.distinct().size)
    }
    @Test fun noStaleFutureSeenOrDuplicateStories() {
        val stories = listOf(news, news, news.copy(title="Old",published=now-49*3600000L),
            news.copy(title="Future",published=now+1), news.copy(title="Seen"))
        assertEquals(listOf(news),freshStories(stories,now,setOf("Seen")))
    }
    @Test fun examplesRotateWithoutRepeatsAndStaySeparateFromNews() {
        val deck = ReadingDeck(0,false,emptyList())
        val cycle = List(36) { deck.fact() }
        assertEquals(36, cycle.map { it.title }.distinct().size)
        assertEquals(6, cycle.map { it.credit() }.distinct().size)
        assertTrue(cycle.all { !it.news && it.detail.isNotBlank() && it.title.length <= 110 })
        assertFalse(deck.hasFact())
    }
    @Test fun restartAndSkippedCardsCannotConsumeAnInsight() {
        for (initial in breakFacts.indices) {
            val seen = mutableSetOf<String>()
            var cursor = initial
            repeat(36) {
                val deck = ReadingDeck(cursor, false, emptyList(), seen)
                val card = deck.fact()
                if (deck.hasFact()) deck.fact() // preloaded but never visible
                cursor = deck.factIndex
                assertTrue(seen.add(card.title))
            }
            assertFalse(ReadingDeck(cursor, false, emptyList(), seen).hasFact())
        }
    }
    @Test fun nearEndOfCycleOnlyShowUnseenOrNews() {
        val deck = ReadingDeck(0,false,listOf(news),breakFacts.dropLast(1).map { it.title }.toSet())
        assertEquals(breakFacts.last(), deck.next())
        assertEquals(news, deck.next())
        assertFalse(deck.hasFact())
        assertFalse(deck.hasStory())
    }
    @Test fun remainingSquaresResetOnTheNextPass() {
        for ((minutes, remaining) in listOf(3 to 47, 30 to 20, 49 to 1, 50 to 0,
            51 to 49, 100 to 0, 150 to 0)) {
            assertEquals(remaining, FocusGrid(minutes * 60_000L).remainingSquares)
        }
    }
    @Test fun storedReadsRoundTrip() {
        for (item in breakFacts + news)
            assertEquals(item,BreakRead.decode(item.encode()))
    }
    @Test fun feedUsesOnlyPlainDatedTitlesAndDescriptions() {
        val xml = """<rss><channel><title>Ignore</title>
            <item><title>No timestamp</title></item>
            <item><title><![CDATA[Science & space today]]></title>
            <description><![CDATA[<p>News
            here</p>]]></description><pubDate>Fri, 18 Dec 2026 07:06:04 GMT</pubDate></item>
            </channel></rss>"""
        val item = parseNews(xml,"BBC").single()
        assertEquals("Science & space today",item.title)
        assertEquals("News here",item.detail)
        assertTrue(runCatching { parseNews("<!DOCTYPE rss>$xml","X") }.isFailure)
    }
}
