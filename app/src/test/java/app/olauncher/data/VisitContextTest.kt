package app.olauncher.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VisitContextTest {
    private fun timeline() = UsageTimeline(listOf(0L), excluded = setOf("maps", "messages",HOME),
        includeVisits = true).apply {
        event(0, Signal.ON)
        event(1, Signal.UNLOCK)
        event(1, Signal.RESUME, HOME)
    }

    @Test fun retainsRepeatedVisitsAndEssentialOnlyUnlockWithoutChangingScore() {
        val t = timeline()
        t.event(5,Signal.RESUME,"maps","private.title")
        t.event(10,Signal.RESUME,"maps","next")
        t.event(12,Signal.PAUSE,"maps","private.title")
        t.event(15,Signal.RESUME,"messages")
        t.event(30,Signal.RESUME,"maps")
        t.event(40,Signal.LOCK)
        t.event(45,Signal.UNLOCK)
        t.event(45,Signal.RESUME,HOME)
        t.event(50,Signal.RESUME,"video")
        t.event(5050,Signal.OFF)
        val day = t.finish(6000).single()
        assertEquals(1,day.unlocks)
        assertEquals(2,day.rawUnlocks)
        assertEquals(5000L,day.screenMillis)
        val first = day.unlockEvents.first()
        assertTrue(first.appMillis.isEmpty())
        assertEquals(listOf("maps","messages","maps"),first.visits.map { it.pkg })
        assertEquals(listOf(10L,15L,10L),first.visits.map { it.duration })
        val context = visitChunks(day.unlockEvents) { it }.single()
        assertTrue(context.contains("#3 A1 maps essential 10ms"))
        assertTrue(context.contains("video counted 5s"))
        assertFalse(context.contains("private.title"))
        assertFalse(context.contains(HOME))
    }

    @Test fun noGhostVisitFromBehindLockOrAfterNewUnlock() {
        val t = UsageTimeline(listOf(0L),includeVisits=true)
        t.event(1,Signal.ON)
        t.event(2,Signal.RESUME,"stale")
        t.event(3,Signal.UNLOCK)
        t.event(4,Signal.RESUME,HOME)
        t.event(5,Signal.PAUSE,HOME)
        t.event(7,Signal.LOCK)
        t.event(8,Signal.UNLOCK)
        val events = t.finish(10).single().unlockEvents
        assertTrue(events.all { it.visits.isEmpty() })
        assertEquals(2,visitChunks(events) { null }.single().lines().size)
    }

    @Test fun longDayFeedsAllVisitsIncludingSplitUnlockInOrder() = runBlocking {
        val rows = (1..36).map { index ->
            UnlockEvent(index*10000L, visits=(1..5).map { AppVisit("private.name",it*100L,99,false) })
        }
        val chunks = visitChunks(rows,200) { "Example\nApp" }
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 200 && !it.contains("private.name") })
        assertEquals(180,chunks.sumOf { it.lines().size })
        assertTrue(chunks.last().contains("U36 "))
        val fed = mutableListOf<String>()
        val evidence = visitEvidence(chunks) { fed.add(it); "note${fed.size}" }
        assertEquals(chunks.size,fed.size)
        assertTrue(fed.indices.all { fed[it].contains(chunks[it]) })
        assertTrue(evidence!!.contains("note${chunks.size}"))
        assertNull(visitEvidence(chunks) { null })
    }

    @Test fun variableLengthProseAndFormat() {
        val opening = "Could a pause give you room to think? Leave the phone behind at lunch."
        val short = parseReflection(opening,1,"separate math")!!
        assertEquals(opening,short.summary())
        val longer = "$opening Look around the table. Someone might have a story to tell."
        assertEquals(longer,parseReflection(longer,1,"")!!.summary())
        val stats = BehaviorStats(listOf(DailyUsage(1,0,emptyMap())),0,emptyList())
        val digest = UsageDigest(stats)
        val prompt = digest.prompt(emptyList(),0,"visit data")
        assertTrue(prompt.contains("visit data"))
        assertFalse(prompt.contains("Line one:"))
        assertNotEquals(prompt,digest.prompt(listOf(short),0,"visit data"))
    }
}
