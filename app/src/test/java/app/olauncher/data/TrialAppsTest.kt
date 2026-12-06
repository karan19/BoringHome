package app.olauncher.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TrialAppsTest {
    @Test fun defaultsNeverSelectUninstalledOrUnrelatedApps() {
        assertEquals(setOf("com.android.vending"), TrialApps.initialTools(setOf("com.android.vending", "example.distraction")))
    }

    @Test fun toolsExcludeEssentialsDialerAndRemovedApps() {
        val selected = setOf(TrialApps.NEXUS_NOTE, TrialApps.WHATSAPP, "dialer", "camera", "removed")
        assertEquals(setOf("camera"), TrialApps.availableTools(selected, selected - "removed", "dialer"))
    }

    @Test fun anExplicitEmptySelectionStaysEmpty() {
        assertEquals(emptySet<String>(), TrialApps.availableTools(emptySet(), setOf("com.android.vending"), null))
    }
}
