package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class MonkRulesTest {
    private val reply = "INSTAGRAM 15 3 20 90\nYOUTUBE 15 3 20 90\nMUSIC 30 4 20 45\nTOTAL 30 120"
    private val rules = parseMonkRules(reply)!!
    private val start = 1_000_000_000L
    private val yt = PauseApp.YOUTUBE.pkg
    private val meter = MonkMeter(start).apply {
        event(start, Signal.ON, "", "")
        event(start, Signal.UNLOCK, "", "")
    }
    private fun open(min: Int, pkg: String = yt, name: String = "player") =
        meter.event(start + min * MONK_MINUTE, Signal.RESUME, pkg, name)
    private fun hit(min: Int, used: Boolean = false, after: Long = 0): MonkTrigger? {
        meter.advance(start + min * MONK_MINUTE)
        return meter.trigger(rules, used, after)
    }

    @Test fun uninterruptedVideo() {
        open(0)
        meter.advance(start + 15 * MONK_MINUTE - 1)
        assertNull(meter.trigger(rules,false,0))
        assertEquals(MonkTrigger(MonkReason.SESSION,90),hit(15))
    }
    @Test fun screensAndPromptsAreNotReopens() {
        open(0)
        open(1,yt,"detail")
        open(2)
        open(3,HOME,"app.olauncher.ui.RealityActivity")
        open(4)
        assertNull(hit(15))
        assertEquals(MonkReason.SESSION,hit(16)?.reason)
    }
    @Test fun repeatedOpensAgeOut() {
        open(0)
        open(1,HOME)
        open(2)
        open(3,"com.whatsapp")
        open(4)
        assertEquals(MonkTrigger(MonkReason.OPENS,90),hit(4))
        assertNull(hit(4,after=start+1))
        open(5,HOME)
        open(23)
        assertNull(hit(23))
    }
    @Test fun lockedOrBackgroundTimeExcluded() {
        open(0)
        meter.event(start+10*MONK_MINUTE,Signal.OFF,"","")
        assertNull(hit(100))
        meter.event(start+100*MONK_MINUTE,Signal.ON,"","")
        meter.event(start+101*MONK_MINUTE,Signal.UNLOCK,"","")
        open(101)
        assertNull(hit(111))
        open(111,"com.whatsapp")
        assertNull(hit(180))
        open(180,PauseApp.MUSIC.pkg)
        assertNull(hit(189))
        assertEquals(MonkTrigger(MonkReason.DAILY,120),hit(190))
        assertNull(hit(190,true))
    }
    @Test fun pausesStopTime() {
        open(0)
        meter.event(start+MONK_MINUTE,Signal.PAUSE,yt,"player")
        assertNull(hit(25))
        open(25)
        assertNull(hit(39))
    }
    @Test fun rejectMalformedAndOutOfScope() {
        for (bad in listOf(reply.replace("INSTAGRAM","PHONE"),reply.replace("YOUTUBE","MUSIC"),
            reply.replace("30 120","30 361"),reply.replace("15 3","15 1"),reply+"\nMORE",
            reply.replace("15 3","0 3"),reply.replace("90","-5"))) assertNull(parseMonkRules(bad))
    }
}
