package app.olauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoRotationTest {
    @Test fun eachShuffleUsesBothPhotosAndDrawsOnlyOnce() {
        for (first in 0..1) {
            val (photo, pending) = nextPhoto(-1) { first }
            val (other, reset) = nextPhoto(pending) { error("Already shuffled") }
            assertEquals(first, photo)
            assertEquals(1 - first, other)
            assertEquals(-1, reset)
        }
    }
}
