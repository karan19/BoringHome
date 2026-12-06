package app.olauncher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayStorePackageTest {
    @Test fun acceptsExactPackageAndSharedListing() {
        val pkg = "com.instagram.android"
        assertEquals(pkg, PlayStorePackage.parse(" $pkg "))
        assertEquals(pkg, PlayStorePackage.parse("https://play.google.com/store/apps/details?hl=en&id=$pkg&pcampaignid=share"))
    }

    @Test fun rejectsAmbiguousOrInvalidListings() {
        for (input in listOf("Instagram", "https://other.com/store/apps/details?id=com.example.app",
            "https://play.google.com/store/apps/details?id=com.one&id=com.two",
            "https://play.google.com/store/apps/details?id=bad%2Fpkg", "https://play.google.com/store/search?q=example")) {
            assertNull(input, PlayStorePackage.parse(input))
        }
    }
}
