package app.olauncher.ui

import app.olauncher.data.TrialApps
import org.junit.Assert.*
import org.junit.Test

class HomeGridTest {
    @Test fun nineEssentialsAndOverflowUsesFirstVacancy() {
        assertEquals(9,TrialApps.ESSENTIAL_SLOTS)
        assertEquals(1,overflowSlot(listOf("a",null,"b"),"c"))
        assertEquals(9,overflowSlot(List(9) { "app$it" } + listOf(null),"extra"))
        assertNull(overflowSlot(listOf("a",null),"a"))
        assertNull(overflowSlot(listOf("a","b"),"extra"))
    }
    @Test fun gridPreviewMatchesSavedOrderAcrossRowBoundaries() {
        for (size in listOf(8,9)) {
            val grid = List(size) { it }
            for (from in grid) for (to in grid) {
                val result = grid.moved(from,to)
                for (i in grid) assertEquals(i,result[shiftedIndex(i,from,to)])
            }
        }
    }
}
