package app.olauncher.data

import org.junit.Assert.*
import org.junit.Test

class WebTargetTest {
    @Test fun onlyMatchSecureSameOrigin() {
        val root = "https://example.org/"
        assertTrue(WebTarget.matches(root,"https://EXAMPLE.org:443/app?start=pwa"))
        for (url in listOf("https://example.org.evil.com","https://example.org@evil.com",
            "https://evil@example.org","http://example.org","https://example.org:444","bad"))
            assertFalse(WebTarget.matches(root,url))
        assertFalse(WebTarget.matches(root+"article",root))
        assertTrue(WebTarget.matches(root+"article",root+"article"))
    }
    @Test fun requireTrustedInstallerAndBrowser() {
        val name = "org.chromium.webapk.a123"
        val chrome = HomeWebsite.CHROME
        assertTrue(WebTarget.trustedShell(name,chrome,chrome))
        assertTrue(WebTarget.trustedShell(name,"com.android.vending",chrome))
        assertFalse(WebTarget.trustedShell(name,"other",chrome))
        assertFalse(WebTarget.trustedShell(name,chrome,"other"))
        assertFalse(WebTarget.trustedShell("other",chrome,chrome))
    }
}
