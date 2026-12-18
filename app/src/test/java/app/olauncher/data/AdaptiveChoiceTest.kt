package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class AdaptiveChoiceTest {
    private val now = 10000L
    private val all = PauseApp.entries.toSet()
    private val menu = adviceMenu(chooseTips(SCREEN,emptyList()),all)

    @Test fun onlyThreeExactPackagesAreEligible() {
        assertEquals(setOf("com.instagram.android","com.google.android.youtube","com.google.android.apps.youtube.music"),
            menu.mapNotNull { it.app?.pkg }.toSet())
        for (pkg in listOf("com.whatsapp","com.sec.android.app.camera","com.samsung.android.dialer",
            "com.instagram.lite","com.instagram.android.fake",TrialApps.NEXUS_NOTE,HOME)) {
            assertNull(activePause(pkg,now,now+900000,now))
            assertNull(selectAdvice(menu,pkg))
        }
    }

    @Test fun noImplicitPauseForInvalidOutputOrDisabledFeature() {
        for (bad in listOf("0","-1","9999","1;2","pause","2.0","")) assertNull(selectAdvice(menu,bad))
        assertNull(selectAdvice(menu,"1")!!.app)
        assertTrue(adviceMenu(chooseTips(UNLOCKS,emptyList()),emptySet()).all { it.app == null })
    }

    @Test fun pausesMatchAppAndFitInsideCheck() {
        val appMenu = adviceMenu(chooseTips("Instagram",emptyList()),all)
        assertTrue(appMenu.any { it.app != null })
        for (item in appMenu.filter { it.app != null }) {
            assertEquals(PauseApp.INSTAGRAM,item.app)
            assertTrue(item.minutes in setOf(15,30,45))
            assertTrue(item.minutes <= checkRules.getValue("Instagram").first { it.tip == item.tip }.minutes)
        }
    }

    @Test fun onlyFirstVisibleDisplayStartsAndNoOvernightWindow() {
        val midnight = now + 3600000
        assertFalse(canStartCheck(false,false,now,midnight,45))
        assertTrue(canStartCheck(true,false,now,midnight,45))
        assertFalse(canStartCheck(true,true,now+1,midnight,45))
        assertFalse(canStartCheck(true,false,now+1,midnight,60))
    }

    @Test fun expiryIsExclusiveAndCorruptDurationIsRejected() {
        val app = PauseApp.MUSIC
        assertEquals(app,activePause(app.pkg,now,now+900000,now+899999))
        assertNull(activePause(app.pkg,now,now+900000,now+900000))
        assertNull(activePause(app.pkg,now,now+900001,now))
        assertNull(activePause(app.pkg,now,now+900000,now-1))
    }
}
