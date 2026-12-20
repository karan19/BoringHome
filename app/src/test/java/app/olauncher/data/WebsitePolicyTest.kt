package app.olauncher.data

import app.olauncher.data.WebsitePolicy.Navigation.*
import org.junit.Assert.*
import org.junit.Test

class WebsitePolicyTest {
    private val root = "https://example.org"

    @Test fun viewerIsLimitedToTheSavedHttpsOrigin() {
        assertEquals(VIEW, WebsitePolicy.navigate(root,"https://EXAMPLE.org:443/p?q=1#x"))
        for (external in listOf("http://example.org","$root:444/","$root.evil.org","https://other.com"))
            assertEquals(CHROME,WebsitePolicy.navigate(root,external))
        for (bad in listOf("javascript:abc","intent://app","file:///a","content://a","$root@evil.org","//example.org","data:text/plain,a"))
            assertEquals(DENY,WebsitePolicy.navigate(root,bad))
        assertNull(WebsitePolicy.origin("http://example.org"))
    }

    @Test fun discoverOnlySameOriginIconsWithoutPageOrQuery() {
        val origin = WebsitePolicy.origin("$root/private?token=x#frag")!!
        assertEquals(root,origin)
        val html = """<LINK href="assets/logo.png?v=2" rel="shortcut icon">
            <link rel='icon' href='//evil.org/img.png'><link rel='icon' href='data:image/png,a'>
            <link rel='apple-touch-icon' href='/touch.png'><link href='/other' rel='preload'>"""
        assertEquals(listOf("$root/assets/logo.png","$root/touch.png"),WebsitePolicy.iconUrls(origin,html))
    }

    @Test fun existingTilesStillWorkAndChromeChoicePersists() {
        val old = "web:Example\n$root/"
        assertEquals(old,HomeWebsite.decode(old)!!.encode())
        assertFalse(HomeWebsite.decode(old)!!.chromeOnly)
        val link = HomeWebsite.create("Example",root,true)!!.encode()
        assertTrue(HomeWebsite.decode(link)!!.chromeOnly)
        assertTrue(HomeFolder.members(link).isEmpty())
    }

    @Test fun onlyViewerEventsCountAsChrome() {
        val viewer = "app.olauncher.ui.WebsiteActivity"
        assertEquals(HomeWebsite.CHROME,WebsitePolicy.usagePackage("home",viewer,"home"))
        assertEquals("other",WebsitePolicy.usagePackage("other",viewer,"home"))
        assertEquals("home",WebsitePolicy.usagePackage("home","MainActivity","home"))
    }

    @Test fun transparentDarkMarksGetContrastOnBlack() {
        val black = 0xff000000.toInt()
        assertEquals(WebsitePolicy.Backdrop.LIGHT,WebsitePolicy.backdrop(intArrayOf(0,black,black)))
        assertEquals(WebsitePolicy.Backdrop.NONE,WebsitePolicy.backdrop(intArrayOf(0,-1,-1)))
        assertEquals(WebsitePolicy.Backdrop.NONE,WebsitePolicy.backdrop(intArrayOf(black,-1)))
        assertEquals(WebsitePolicy.Backdrop.EMPTY,WebsitePolicy.backdrop(intArrayOf(0,0)))
    }
}
