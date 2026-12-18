package app.olauncher.data

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

class SharedQuotaTest {
    @Test fun successiveHomeRowsCountOnceEvenWhenTheListRecyclesRows() {
        val tracker = FeedTracker()
        val rows = listOf(10036738, 10094398, 9984844, 10036738)
        rows.forEachIndexed { index, row ->
            val time = index * 1000L
            assertFalse(tracker.observe(row, time))
            assertTrue(tracker.observe(row, time + 260))
            assertFalse(tracker.observe(row, time + 600))
        }
    }

    @Test fun selectPostAcrossCaptionsAndMixedMedia() {
        assertNull(activePost(emptyList(), 1000))
        val video = FeedRow(1, 95, 906)
        val carousel = FeedRow(2, 1416, 2023)
        assertEquals(1, activePost(listOf(video, carousel), 1000))
        assertEquals(2, activePost(listOf(video, carousel.copy(top = 940)), 1000))
    }

    @Test fun counterDisconnectBlocksBeforeLimitAndAcrossMidnight() {
        for (count in listOf(0, 12, 24, 25, 26)) {
            assertTrue(SharedQuota.mustSuspend(count, 25, false))
            assertEquals(count >= 25, SharedQuota.mustSuspend(count, 25, true))
        }
        val nextDay = reelTotal(2026350, 2026351, 25)
        assertTrue(SharedQuota.mustSuspend(nextDay, 25, false))
        assertFalse(SharedQuota.mustSuspend(nextDay, 25, true))
    }

    @Test fun changingLimitPreservesViewsAndAppliesImmediately() {
        assertTrue(SharedQuota.mustSuspend(22, 20, true))
        assertEquals(22, SharedQuota.next(22, 20))
        assertFalse(SharedQuota.mustSuspend(22, 30, true))
        assertTrue(SharedQuota.mustSuspend(22, 30, false))
        assertTrue(SharedQuota.mustSuspend(SharedQuota.next(29, 30), 30, true))
        assertFalse(0 in SharedQuota.validLimits)
        assertFalse(1000 in SharedQuota.validLimits)
    }

    @Test fun shortsHaveAnIndependentAllowanceAndBlockAllYouTubeAt25() {
        val instagram = SharedQuota.PACKAGE
        val youtube = SharedQuota.YOUTUBE
        for (field in listOf("day", "count", "maximum")) {
            assertEquals(field, SharedQuota.key(instagram, field))
            assertNotEquals(field, SharedQuota.key(youtube, field))
        }
        val saved = mutableMapOf("count" to 25)
        val key = SharedQuota.key(youtube, "count")
        val shorts = FeedTracker()
        for (i in 1..25) {
            assertFalse(shorts.observe(i, i * 1000L))
            if (shorts.observe(i, i * 1000L + 260)) saved[key] = SharedQuota.next(saved[key] ?: 0)
            assertFalse(shorts.observe(i, i * 1000L + 800))
            assertEquals(i, saved.getValue(key))
            assertEquals(i == 25, SharedQuota.mustSuspend(saved.getValue(key), 25, true))
            assertEquals(25, saved.getValue(SharedQuota.key(instagram, "count")))
        }
        assertFalse(SharedQuota.mustSuspend(reelTotal(1, 2, saved.getValue(key)), 25, true))
    }

    @Test fun disablingOneLimitPreservesItsCountAndLeavesOtherProtectionActive() {
        for (connected in listOf(true, false)) {
            assertFalse(SharedQuota.mustSuspend(25, 25, connected, enabled = false))
            assertTrue(SharedQuota.mustSuspend(25, 25, connected, enabled = true))
            assertEquals(!connected, SharedQuota.mustSuspend(0, 25, connected))
        }
        assertNotEquals(SharedQuota.key(SharedQuota.PACKAGE, "enabled"),
            SharedQuota.key(SharedQuota.YOUTUBE, "enabled"))
    }

    @Test fun mixedQuotaAndRedraws() {
        val feed = FeedTracker()
        val reels = ReelTracker()
        var count = 0
        repeat(12) { index ->
            assertFalse(feed.observe(index, 0))
            if (feed.observe(index, 260)) count = SharedQuota.next(count)
            assertFalse(feed.observe(index, 500))
        }
        assertEquals(12, count)
        repeat(13) { index ->
            assertFalse(SharedQuota.blocked(count))
            if (reels.visible(index, index, true)) count = SharedQuota.next(count)
        }
        assertTrue(SharedQuota.blocked(count))
        assertEquals(25, SharedQuota.next(count))
    }

    @Test fun briefScrollAndReturningToSamePostDoNotCountTwice() {
        val feed = FeedTracker()
        assertFalse(feed.observe(7, 0))
        assertFalse(feed.observe(8, 100))
        assertFalse(feed.observe(8, 300))
        assertTrue(feed.observe(8, 350))
        assertFalse(feed.observe(null, 500))
        assertFalse(feed.observe(8, 550))
        assertFalse(feed.observe(8, 999))
    }

    @Test fun midnightIsLocalEvenOnDstTransitionsAndNewYear() {
        for ((month, day) in listOf(2 to 8, 10 to 1, 11 to 31)) {
            val now = Calendar.getInstance(TimeZone.getTimeZone("America/Los_Angeles")).apply {
                set(2026, month, day, 0, 1, 0)
            }
            val midnight = SharedQuota.midnight(now)
            val next = (now.clone() as Calendar).apply { timeInMillis = midnight }
            assertEquals(0, next.get(Calendar.HOUR_OF_DAY))
            assertEquals(0, next.get(Calendar.MINUTE))
            assertEquals(0, reelTotal(SharedQuota.day(now), SharedQuota.day(next), 25))
            next.timeInMillis--
            assertEquals(SharedQuota.day(now), SharedQuota.day(next))
        }
    }
}
