package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class MonkPlanTest {
    private val all = PauseApp.entries.toSet()
    private val now = 1_800_000_000_000L
    private val rows = "INSTAGRAM 0 37\nYOUTUBE 13 119\nMUSIC 0 0"

    @Test fun independentSchedulesAndAutomaticExpiry() {
        val plan = parseMonkPlan(rows, all, now)!!
        assertEquals(2,plan.size)
        val ig = plan.getValue(PauseApp.INSTAGRAM)
        val video = plan.getValue(PauseApp.YOUTUBE)
        assertTrue(ig.active(now))
        assertFalse(video.active(now))
        assertEquals(now + 13*MONK_MINUTE, video.next(now))
        assertTrue(video.active(video.start))
        assertEquals(video.start + 119*MONK_MINUTE,video.next(video.start))
        assertTrue(video.active(video.end-1))
        assertFalse(video.active(video.end))
        assertNull(video.next(video.end))
        assertFalse(ig.active(now + 37*MONK_MINUTE))
        assertNull(plan[PauseApp.MUSIC])
    }

    @Test fun refuseUntrustedOrPartialOutput() {
        for (bad in listOf("WHATSAPP 0 10","INSTAGRAM 0 60","MUSIC -1 45","MUSIC 0 361",
            "MUSIC 361 12","MUSIC 30 0","MUSIC 0 1.5","MUSIC 0 5\nextra","MUSIC 0 5; foo","")) {
            assertNull(bad,parseMonkPlan(rows.replace("MUSIC 0 0",bad), all, now))
        }
        assertNull(parseMonkPlan(rows, setOf(PauseApp.YOUTUBE),now))
        assertTrue(parseMonkPlan("MUSIC 0 0\nINSTAGRAM 0 0\nYOUTUBE 0 0",all,now)!!.isEmpty())
    }

    @Test fun restrictEvidenceAndNeverSendUnrelatedLabels() {
        val days = dayStarts(now,1)
        val today = DailyUsage(days.first(),2,mapOf("private.label" to 8000L, SharedQuota.YOUTUBE to 94000L),
            unlockEvents=listOf(UnlockEvent(now-1000,appMillis=mapOf(SharedQuota.YOUTUBE to 94000L))))
        val prior = DailyUsage(days.last(),1,mapOf(SharedQuota.PACKAGE to 120000L))
        val request = monkRequest(listOf(today,prior),now,all,emptyMap())!!
        assertEquals(setOf(PauseApp.INSTAGRAM,PauseApp.YOUTUBE),request.eligible)
        assertFalse(request.prompt.contains("private.label"))
        assertTrue(request.prompt.contains("sessions begun last 30 min=1"))
        assertTrue(monkRequest(listOf(today),now,setOf(PauseApp.MUSIC),emptyMap())!!.eligible.isEmpty())
        assertNull(monkRequest(emptyList(),now,all,emptyMap()))
    }

    @Test fun everyAppHasBoundedTimeAndCooldown() {
        val plan = parseMonkPlan("INSTAGRAM 360 360\nYOUTUBE 0 1\nMUSIC 0 61", all, now)!!
        assertEquals(all, plan.keys)
        for (window in plan.values) {
            assertFalse(window.eligibleAgain(window.start))
            assertFalse(window.eligibleAgain(window.end + MONK_COOLDOWN-1))
            assertTrue(window.eligibleAgain(window.end + MONK_COOLDOWN))
        }
        assertFalse(MonkWindow(now, now+361*MONK_MINUTE).active(now))
        assertTrue(MonkWindow(0,0).eligibleAgain(now))
    }
}
