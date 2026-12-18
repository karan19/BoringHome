package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class NanoInsightsTest {
    private val title = "A faster checkout can increase warehouse delays."
    private val example = "Watch the queue at the packing station when incoming orders speed up."
    private val idea = parseInsight("$title\n$example", "Engineering",emptyList())!!

    @Test fun generatedTitleAndExampleSurviveStorage() {
        assertTrue(idea.generated)
        assertFalse(idea.news)
        assertEquals(title, idea.title)
        assertEquals(example, idea.detail)
        assertEquals(idea, BreakRead.decode(idea.encode()))
        assertEquals(idea, parseInsight("**Insight:** $title\n\nExample: $example", "Engineering", emptyList()))
    }
    @Test fun rejectDuplicatesUnsafeFormattingAndBadTopics() {
        assertNull(parseInsight("$title\n$example", "Engineering", listOf(title)))
        assertNull(parseInsight("$title\n$example", "Engineering", listOf("Faster checkout increases warehouse delays!")))
        assertNull(parseInsight("$title\n$example", "Other", emptyList()))
        assertNull(parseInsight("$title\n$example https://example.org", "Psychology", emptyList()))
        assertNull(parseInsight(title, "Finance", emptyList()))
    }
    @Test fun queuedIdeasPrecedeFallbackAndAlternateWithNews() {
        val news = BreakRead("News","Source",1)
        val next = idea.copy(title = "A new headline")
        val deck = ReadingDeck(8,false,listOf(news),generated=listOf(idea,next))
        assertEquals(idea, deck.next())
        assertEquals(listOf(next),deck.queued.toList())
        assertEquals(news,deck.next())
        assertEquals(next,deck.next())
        assertEquals(8, deck.factIndex)
        assertEquals(breakFacts[8],deck.next())
    }
    @Test fun promptDoesNotSupplyAHandwrittenIdea() {
        for (topic in insightTopics) {
            val prompt = insightPrompt(topic, emptyList(),"a tradeoff")
            assertTrue(topic in prompt)
            assertFalse(breakFacts.any { it.title in prompt || it.detail in prompt })
        }
    }
}
