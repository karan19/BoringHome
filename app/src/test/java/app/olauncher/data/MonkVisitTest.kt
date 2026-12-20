package app.olauncher.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MonkVisitTest {
    private val now = 1_800_000_000_000L
    private val ig = PauseApp.INSTAGRAM
    private val all = PauseApp.entries.toSet()
    private val start = dayStarts(now,0).first()
    private val visits = listOf(
        AppVisit(TrialApps.WHATSAPP,start,21000,true),
        AppVisit(ig.pkg,start+21000,9750,false),
        AppVisit("private.one",start+30750,1250,true),
        AppVisit("private.two",start+32000,1000,true),
        AppVisit("private.one",start+33000,1000,true),
        AppVisit(ig.pkg,start+34000,20000,false))
    private val unlock = UnlockEvent(start,appMillis=mapOf(ig.pkg to 29750L),visits=visits)

    @Test fun bothPromptsSeeExactOrderAndDurationWithoutExpandingAuthorization() = runBlocking {
        val events = listOf(unlock, UnlockEvent(start+60000))
        val days = listOf(DailyUsage(start,1,mapOf(ig.pkg to 29750L),unlockEvents=events))
        val evidence = visitEvidence(monkVisitChunks(events),true) { error("small day fits") }!!
        val req = monkRequest(days,now,all,emptyMap(),visits=evidence)!!
        assertEquals(setOf(ig),req.eligible)
        for (prompt in listOf(req.prompt,rulePrompt(req))) {
            assertTrue(prompt.contains(evidence))
            assertTrue(prompt.contains("WhatsApp essential 21s"))
            assertTrue(prompt.contains("#2 A2 INSTAGRAM counted 9750ms"))
            assertTrue(prompt.contains("#6 A2 INSTAGRAM counted 20s"))
            assertTrue(prompt.contains("#3 A3 other essential 1250ms"))
            assertTrue(prompt.contains("#4 A4 other essential 1s"))
            assertTrue(prompt.contains("#5 A3 other essential 1s"))
            assertTrue(prompt.contains("no recorded visit"))
            assertFalse(prompt.contains("private."))
        }
        assertNull(parseMonkPlan("WHATSAPP 0 30\nYOUTUBE 0 0\nMUSIC 0 0",all,now))
    }

    @Test fun allChunksInOrderAndNoPartialEvidenceOnFailure() = runBlocking {
        val chunks = monkVisitChunks(List(40) { unlock.copy(at=start+it*60000L) })
        assertTrue(chunks.size>1)
        var n = 0
        val evidence = visitEvidence(chunks,true) { prompt ->
            assertTrue(prompt.contains(chunks[n]))
            assertTrue(prompt.contains("Do not decide restrictions"))
            if (n>0) assertTrue(prompt.contains("part $n"))
            "part ${++n}"
        }
        assertEquals(chunks.size,n)
        assertTrue(evidence!!.endsWith("part $n"))
        assertNull(visitEvidence(chunks,true) { if (it.contains(chunks[1])) null else "ok" })
    }

    @Test fun essentialOnlyCannotCreateEligibility() = runBlocking {
        val events = listOf(UnlockEvent(start, visits=listOf(visits.first())))
        val day = DailyUsage(start,0,mapOf(TrialApps.WHATSAPP to 21000L),unlockEvents=events)
        val evidence = visitEvidence(monkVisitChunks(events),true) { null }!!
        assertTrue(monkRequest(listOf(day),now,all,emptyMap(),visits=evidence)!!.eligible.isEmpty())
    }
}
