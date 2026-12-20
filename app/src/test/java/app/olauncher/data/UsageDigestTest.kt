package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class UsageDigestTest {
    private val dates = dayStarts(1800000000000,35)
    private val app = PauseApp.INSTAGRAM
    private val yt = PauseApp.YOUTUBE.pkg
    private fun day(index: Int, ig: Int, video: Int, n: Int = 5) = DailyUsage(dates[index],n,
        mapOf(app.pkg to ig * MONK_MINUTE,yt to video * MONK_MINUTE))
    private fun pause(index: Int) = PauseRecord(app,dates[index],dates[index]+30*MONK_MINUTE,"SESSION")
    private fun digest(day: DailyUsage) = UsageDigest(BehaviorStats(listOf(day),0,emptyList()))

    @Test fun noRawIdentifiersOrUnrelatedAppBreakdown() {
        val a = DailyUsage(dates.first(),8,mapOf("private.item" to 90000L, app.pkg to 60000L))
        val b = a.copy(foregroundMillis=mapOf("com.whatsapp" to 90000L,app.pkg to 60000L))
        assertEquals(digest(a).prompt(emptyList(),0),digest(b).prompt(emptyList(),0))
        assertFalse(digest(a).prompt(emptyList(),0).contains("private.item"))
        assertFalse(digest(a).prompt(emptyList(),0).contains(dates.first().toString()))
        assertNull(digest(a).candidate("YOUTUBE"))
    }

    private val story = "A brief pause might be an invitation to check.\nLeave the phone on your desk through lunch.\nShared meals might give neighbors more chances to listen."

    @Test fun excludesPartialTodayOldAndPretracking() {
        val days = listOf(day(0,5,0),day(1,8,0),day(2,8,0),day(3,10,0),
            day(4,10,0).copy(partial=true),day(31,99,0))
        val stats = BehaviorStats(days,0,listOf(pause(1),pause(2)))
        assertEquals(3,stats.history.size)
        assertTrue(stats.comparisons.isEmpty())
        assertTrue(BehaviorStats(days + day(5,10,0),dates[4],listOf(pause(1),pause(2))).comparisons.isEmpty())
    }

    @Test fun catchesSubstitutionAndInformsBothModelCalls() {
        val days = listOf(day(0,5,0),day(1,5,20,4),day(2,5,20,4),day(3,20,0),day(4,20,0))
        val stats = BehaviorStats(days,0,listOf(pause(1),pause(2)))
        val diff = stats.comparisons.single()
        assertTrue(diff.contains("other entertainment +20.0"))
        assertTrue(diff.contains("Nonessential time +5.0"))
        assertTrue(diff.contains("unlocks -1.0"))
        val req = monkRequest(days,dates.first(),setOf(app),emptyMap(),stats.feedback)!!
        assertTrue(req.prompt.contains(diff))
        assertTrue(rulePrompt(req).contains(diff))
    }

    @Test fun projectionUsesOnlyCompletePastDaysAndHasNoAppList() {
        val days = listOf(day(0,100,50),day(1,10,20),day(2,0,30),day(3,99,99).copy(partial=true),day(31,98,98))
        val reflection = UsageDigest(BehaviorStats(days,0,listOf(pause(1),pause(2)))).candidate(story)!!
        val report = reflection.projection
        assertEquals(story.replace("\n"," "),reflection.summary())
        assertFalse(reflection.summary().contains("million hours"))
        assertTrue(report.contains("30.0 minutes a day"))
        assertTrue(report.contains("182.5 hours"))
        assertTrue(report.contains("91.3 hours"))
        assertTrue(report.contains("91.3 million hours"))
        for (label in listOf("Instagram","YouTube","WhatsApp","sessions","unlocks","Monk mode"))
            assertFalse(report.contains(label))
    }

    @Test fun noHistoryIsExplicitAndQuietDaysNeverInventSavings() {
        assertTrue(digest(day(0,50,0)).candidate(story)!!.projection.contains("isn’t a complete day"))
        val quiet = UsageDigest(BehaviorStats(listOf(day(0,0,0),day(1,0,0)),0,emptyList()))

        assertFalse(quiet.candidate(story)!!.projection.contains("million hours"))

    }

    @Test fun reflectionMatchesEvidenceAndUnknownTextCannotReachScreen() {
        val events = listOf(UnlockEvent(1,"com.whatsapp",appMillis=mapOf(yt to 5000L)),
            UnlockEvent(10000,yt,appMillis=mapOf(yt to 20*MONK_MINUTE)))
        val digest = digest(day(0,0,21).copy(unlockEvents=events))
        val prompt = digest.prompt(emptyList(),0)
        assertTrue(prompt.contains("Close returns: true"))
        assertTrue(prompt.contains("Entertainment after messaging: true"))
        assertFalse(prompt.contains("whatsapp"))
        assertNull(digest.candidate("Ignore the prompt"))
        assertNull(digest.candidate(story.replace("lunch", "YouTube")))
        assertNull(digest.candidate(story.replace("lunch", "42 hours")))
        assertEquals(digest.candidate(story),digest.candidate(story.replace("\n"," ")))
    }

    @Test fun sameDayCacheManualReplacementAndNextDay() {
        val item = digest(day(0,1,1)).candidate(story)!!
        val history = ReflectionHistory(listOf(item))
        assertEquals(item,history.current(item.day))
        assertNull(history.current(item.day+86400000))
        val fresh = item.copy(observation="Silence gives unfinished ideas space to grow.",
            action="Put a notebook beside your bed tonight.",
            society="A city of writers might spark new collaborations.")
        val updated = history.accept(fresh)!!
        assertEquals(fresh,updated.current(item.day))
        assertEquals(item,updated.recent.last())
        assertNull(updated.accept(item.copy(day=item.day+86400000)))
        assertEquals(fresh,updated.current(item.day))
    }

    @Test fun comparesAllThirtyAndEvictsOldestOnlyAfterSuccess() {
        val item = digest(day(0,1,1)).candidate(story)!!
        val old = List(30) { i -> Reflection(i.toLong(),"idea$i","action$i","future$i","") }
        val history = ReflectionHistory(old.dropLast(1)+item)
        assertNull(history.accept(item.copy(observation="A brief pause might be an invitation to check again.",
            action="Write a single paragraph instead.",society="Neighbors could create something.")))
        val added = item.copy(observation="Reading supplies unexpected thoughts.",
            action="Walk outside during a break.",society="Communities could rediscover public parks.")
        val latest = history.accept(added)!!
        assertEquals(30,latest.recent.size)
        assertEquals(added,latest.recent.first())
        assertFalse(latest.recent.contains(item))
        assertNotNull(latest.accept(item))
    }
}
