package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class ReleaseTimeQuestionTest {
    @Test fun matchesTheDisplayedClockIncludingAcrossMidnight() {
        assertTrue(ReleaseTimeQuestion(20, 30).accepts("18:55"))
        assertTrue(ReleaseTimeQuestion(1, 0).accepts("23:25"))
        assertTrue(ReleaseTimeQuestion(3, 0).accepts("1:25"))
        assertFalse(ReleaseTimeQuestion(20, 30).accepts("17:115"))
        assertFalse(ReleaseTimeQuestion(1, 0).accepts("00:25"))
    }
}
