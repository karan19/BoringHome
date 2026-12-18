package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class HomeFolderTest {
    @Test fun plainSlotsRetainTheirMeaning() {
        assertEquals(emptyList<String>(),HomeFolder.members(null))
        assertEquals(listOf("com.phone"),HomeFolder.members("com.phone"))
        assertNull(HomeFolder.decode("folder:a,a:Broken"))
        assertNull(HomeFolder.decode("folder:a:Broken"))
        assertNull(HomeFolder.combine("a","a"))
    }

    @Test fun combineRenameReorderAndCollapse() {
        val travel = HomeFolder.combine("com.ubercab","me.lyft.android")!!
        assertEquals("Travel",travel.title)
        val renamed = travel.copy(customName = "Travel: family, trips")
        val full = HomeFolder.combine(renamed.encode(),"com.google.android.apps.maps")!!
        assertEquals(renamed.customName,full.title)
        val reordered = full.copy(packages = full.packages.reversed())
        assertEquals(reordered,HomeFolder.decode(reordered.encode()))
        assertEquals(renamed,HomeFolder.decode(full.without("com.google.android.apps.maps")))
        assertEquals("com.ubercab",renamed.without("me.lyft.android"))
        assertNull(HomeFolder.combine(full.encode(),renamed.encode()))
        assertNull(HomeFolder.combine(full.encode(),"com.ubercab"))
        assertNull(HomeFolder.combine(HomeFolder(List(9) { "pkg$it" }).encode(),"extra"))
    }

    @Test fun fullGridExchangeKeepsEveryAppAndPreservesFolderName() {
        val folder = HomeFolder(listOf("one","two","three"),"Things")
        val swapped = folder.exchange("two","four")!!
        assertEquals(HomeFolder(listOf("one","four","three"),"Things"),swapped)
        assertNull(folder.exchange("two","one"))
        assertNull(folder.exchange("two",folder.encode()))
        assertNull(folder.exchange("absent","four"))
        assertEquals("three", HomeFolder(listOf("two","three")).without("two"))
    }

    @Test fun folderInheritsSlotButEntertainmentStillCounts() {
        val media = setOf("com.instagram.android","com.google.android.youtube","com.google.android.apps.youtube.music")
        val slots = mapOf("slot_essential_0" to "com.individual",
            "slot_essential_8" to HomeFolder(listOf("com.nexusnote.mobile") + media).encode(),
            "slot_secondary_0" to HomeFolder(listOf("com.ride","com.map")).encode())
        val packages = HomeFolder.essentialPackages(slots::get)
        assertEquals(media + setOf("com.individual","com.nexusnote.mobile"), packages)
        val excluded = excludedFromScore(null,packages)
        assertTrue("com.nexusnote.mobile" in excluded)
        assertTrue(excluded.intersect(media).isEmpty())
        assertTrue("com.ride" !in excluded)
    }
}
