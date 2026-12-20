package app.olauncher.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MonkGenerationTest {
    private val request = MonkRequest("",emptySet(),"ordered evidence")
    private val valid = "INSTAGRAM 9 3 20 25\nYOUTUBE 14 2 45 55\nMUSIC 18 4 10 30\nTOTAL 35 120"

    @Test fun wrappedRowsAreStoredAsValidatedPlainNumbers() = runBlocking {
        val raw = "```text\n" + valid.lowercase().replace("9 3 20 25","9, 3, 20, 25") + "\n```"
        val result = generateMonkRules(request,{ fail(it) }) { raw }!!
        assertEquals(valid,result.encode())
        assertEquals(result,parseMonkRules(result.encode()))
    }

    @Test fun malformedPlanRequiresAllFourModelReplies() = runBlocking {
        assertFalse(rulePrompt(request).lines().any { it.trim().matches(Regex("[A-Z]+ [0-9 ]+")) })
        for (bad in listOf("MUSIC 0 0",valid.replace("9 3","0 3"))) {
            var calls = 0
            val rows = valid.lines()
            val rules = generateMonkRules(request,{}) { prompt ->
                assertTrue(prompt.contains(request.evidence))
                val index = calls++
                if (index == 0) bad else rows[index-1].substringAfter(" ")
            }
            assertEquals(5,calls)
            assertEquals(valid,rules!!.encode())
        }
    }

    @Test fun noPartialCommitOrInventedDefaults() = runBlocking {
        for (bad in listOf(null,"0 4 20 5","PHONE 5 3 15 30","2 3 20 361","4 3 20 10\nTOTAL 30 120")) {
            var step = 0
            val result = generateMonkRules(request,{}) {
                when(step++) { 0 -> "bad"; 1 -> "9 3 20 25"; else -> bad }
            }
            assertNull(result)
        }
        assertNull(generateMonkRules(request,{}) { null })
    }

    @Test fun validatedPlanDrivesMeter() {
        val rules = parseMonkRules(valid)!!
        for ((app,rule) in rules.apps) {
            val meter = MonkMeter(1)
            meter.event(1,Signal.ON,"","")
            meter.event(1,Signal.UNLOCK,"","")
            meter.event(1,Signal.RESUME,app.pkg,"")
            meter.advance(rule.session*MONK_MINUTE)
            assertNull(meter.trigger(rules,false,0))
            meter.advance(rule.session*MONK_MINUTE+1)
            assertEquals(MonkTrigger(MonkReason.SESSION,rule.pause),meter.trigger(rules,false,0))
        }
    }
}
