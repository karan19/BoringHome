package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class UsageDigestTest {
    @Test fun noRawIdentifiersOrUnrelatedAppBreakdown() {
        val a = DailyUsage(123456789L, 8, mapOf("private.item" to 90000L, "com.instagram.android" to 60000L),
            mapOf("private.item" to 7, "com.instagram.android" to 1))
        val b = a.copy(foregroundMillis = mapOf("com.whatsapp" to 90000L, "com.instagram.android" to 60000L))
        val prompt = UsageDigest(listOf(a),0).prompt()
        assertEquals(prompt, UsageDigest(listOf(b),0).prompt())
        assertFalse(prompt.contains("private.item"))
        assertFalse(prompt.contains("123456789"))
        assertTrue(prompt.contains("apps combined = 1"))
    }

    @Test fun marksPartialHistoryAndTotals() {
        val a = DailyUsage(0, 5, mapOf("com.google.android.youtube" to 120000L), partial = true)
        val summary = UsageDigest(listOf(a, a.copy(start=1)),7).summary()
        assertTrue(summary.contains("2 of 7 days · Partial records"))
        assertTrue(summary.contains("4 min on screen · 10 unlocks"))
        assertTrue(summary.contains("YouTube 4 min"))
    }
}
