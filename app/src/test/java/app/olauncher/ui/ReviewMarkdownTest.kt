package app.olauncher.ui

import org.commonmark.parser.Parser
import org.commonmark.node.Heading
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.BulletList
import org.junit.Assert.*
import org.junit.Test

class ReviewMarkdownTest {
    private val parser = Parser.builder().build()
    @Test fun timerIsEmphasized() {
        val parsed = parser.parse(reviewMarkup("Check running · 2:00 – 2:45"))
        assertTrue(parsed.firstChild.firstChild is StrongEmphasis)
    }
    @Test fun sectionHeadingAndList() {
        val parsed = parser.parse(reviewMarkup("Yesterday\n- One\n- Two"))
        assertTrue(parsed.firstChild is Heading)
        assertTrue(parsed.lastChild is BulletList)
    }
    @Test fun tipRemainsFirstAndSourceIsPreserved() {
        val source = "Take a break.\n\nCheck finished · 2:45\nGemini Nano selection"
        val markup = reviewMarkup(source)
        assertTrue(markup.startsWith("Take a break."))
        assertTrue(markup.contains("**Check finished · 2:45**"))
        assertTrue(markup.endsWith("Gemini Nano selection"))
    }
}
