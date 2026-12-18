package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class MusicQuotaTest {
    @Test fun tenDifferentSongsThenOnlyReplaysUntilEleventh() {
        val seen = mutableSetOf<String>()
        for (i in 1..10) {
            assertEquals(MusicQuota.Decision.ADD, MusicQuota.decide(seen, "song$i", false))
            seen.add("song$i")
            repeat(5) { assertEquals(MusicQuota.Decision.REPLAY, MusicQuota.decide(seen, "song$i", false)) }
        }
        for (id in seen) assertEquals(MusicQuota.Decision.REPLAY, MusicQuota.decide(seen, id, false))
        assertEquals(MusicQuota.Decision.BLOCK, MusicQuota.decide(seen, "song11", false))
        assertEquals(MusicQuota.Decision.BLOCK, MusicQuota.decide(seen, "song1", true))
        assertEquals(MusicQuota.Decision.ADD, MusicQuota.decide(emptySet(), "song11", false))
    }

    @Test fun trackIdentityIsLocalToOneDayAndIgnoresMetadataRedraws() {
        val id = MusicQuota.fingerprint(1,"Song","Artist","a")
        assertEquals(id, MusicQuota.match(setOf(id!!), MusicQuota.fingerprint(1," song ","ARTIST","b")!!))
        assertNotEquals(id, MusicQuota.fingerprint(1,"song","cover","a"))
        assertNotEquals(id, MusicQuota.fingerprint(2,"song","artist","a"))
        assertNull(MusicQuota.fingerprint(1,null,null,null))
        assertNotNull(MusicQuota.fingerprint(1,null,null,"id"))
    }

    @Test fun partialTrackDetailsAndChangedQueueIdsDoNotDoubleCount() {
        val provisional = MusicQuota.fingerprint(7, null, null, "id1")!!
        val full = MusicQuota.fingerprint(7, "My Song", "Some Artist", "id1", 123000)!!
        val replay = MusicQuota.fingerprint(7, " My  song ", "Some Artist - Topic", "id2", 123400)!!
        val incomplete = MusicQuota.fingerprint(7, "My Song", null, null)!!
        val cover = MusicQuota.fingerprint(7, "My Song", "Another Artist", "id3", 93000)!!
        assertEquals(MusicQuota.Decision.REPLAY, MusicQuota.decide(setOf(provisional),full,false))
        val seen = setOf(MusicQuota.enrich(provisional,full))
        assertEquals(MusicQuota.Decision.REPLAY, MusicQuota.decide(seen,replay,false))
        assertEquals(MusicQuota.Decision.REPLAY, MusicQuota.decide(seen,incomplete,false))
        assertEquals(MusicQuota.Decision.ADD, MusicQuota.decide(seen,cover,false))
    }

    @Test fun transientPlaybackCannotSpendASlot() {
        val gate = StableSong()
        assertFalse(gate.ready("placeholder",0))
        assertFalse(gate.ready("real song",1000))
        assertFalse(gate.ready("real song",2499))
        assertTrue(gate.ready("real song",2500))
        assertFalse(gate.ready(null,2600))
        assertFalse(gate.ready("real song",2700))
    }

    @Test fun fiveUniqueVideosThenReplaysOnlyUntilSixth() {
        val videos = mutableSetOf<String>()
        for (i in 1..5) {
            val id = MusicQuota.fingerprint(42, "Video $i", "Channel", "v$i")!!
            assertEquals(MusicQuota.Decision.ADD, MusicQuota.decide(videos, id, false, MusicQuota.VIDEOS))
            videos.add(id)
        }
        val replay = MusicQuota.fingerprint(42, "Video 1", "Channel", "newQueue")!!
        assertEquals(MusicQuota.Decision.REPLAY, MusicQuota.decide(videos, replay, false, MusicQuota.VIDEOS))
        assertEquals(MusicQuota.Decision.BLOCK, MusicQuota.decide(videos, "sixth", false, MusicQuota.VIDEOS))
        assertEquals(MusicQuota.Decision.BLOCK, MusicQuota.decide(videos, replay, true, MusicQuota.VIDEOS))
        assertEquals(MusicQuota.Decision.ADD, MusicQuota.decide(emptySet(), replay, false, MusicQuota.VIDEOS))
        assertEquals(MusicQuota.Decision.ADD, MusicQuota.decide(videos, "sixth", false, MusicQuota.LIMIT))
    }
}
