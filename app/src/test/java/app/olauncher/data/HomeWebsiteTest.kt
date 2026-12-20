package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class HomeWebsiteTest {
    @Test fun persistedLinkKeepsTheFullAddress() {
        val url = "https://example.org/a?tag=x,y&other=2#part"
        val shortcut = HomeWebsite.create("Test: site", url)!!
        val restored = HomeWebsite.decode(shortcut.encode())!!
        assertEquals(url, restored.url)
        assertEquals("Test: site", restored.title)
        assertEquals("https://example.org", HomeWebsite.create("", "example.org")!!.url)
        assertEquals("example.org", HomeWebsite.create("", "HTTPS://example.org/")!!.title)
    }

    @Test fun rejectUnsafeOrBrokenLinks() {
        for (input in listOf("", "javascript:alert(1)", "file:///tmp/x", "intent://app", "https://",
            "https://u:p@example.org", "https://example.org:99999", "a b", "//example.org"))
            assertNull(input, HomeWebsite.create("",input))
        assertNull(HomeWebsite.decode("com.android.chrome"))
        assertNull(HomeWebsite.decode("web:bad"))
    }

    @Test fun websitesNeverGrantBrowserExemptionsOrEnterPackageFolders() {
        val link = HomeWebsite.create("Site", "https://example.org/")!!.encode()
        assertTrue(HomeFolder.essentialPackages { link }.isEmpty())
        assertNull(HomeFolder.combine(link, "app.test"))
        assertNull(HomeFolder.combine("app.test", link))
        assertNull(HomeFolder(listOf("a","b")).exchange("a",link))
    }
}
