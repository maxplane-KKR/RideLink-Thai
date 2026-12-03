package dev.zanderp.opencfmoto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseUpdatesTest {
    @Test fun comparesStableReleasesNumerically() {
        assertTrue(ReleaseUpdates.isNewer("v0.2.16", "0.2.15"))
        assertFalse(ReleaseUpdates.isNewer("v0.2.16", "0.2.16"))
        assertTrue(ReleaseUpdates.isNewer("v0.2.15", "0.2.14"))
        assertTrue(ReleaseUpdates.isNewer("v0.10.0", "0.9.99"))
        assertFalse(ReleaseUpdates.isNewer("v0.2.15", "0.2.15"))
        assertFalse(ReleaseUpdates.isNewer("v0.2.14", "0.2.15"))
        assertFalse(ReleaseUpdates.isNewer("v0.2.16-beta", "0.2.15"))
    }
}
