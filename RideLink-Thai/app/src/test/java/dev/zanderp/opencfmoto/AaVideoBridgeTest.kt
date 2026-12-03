package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AaVideoBridgeTest {
    @Test fun resettingTheSessionClearsTheConnectedHeadunitStatus() {
        try {
            AaVideoBridge.headunitSessionLive = true
            AaVideoBridge.headunitStatus = ProjectionHarness.HeadunitLinkStatus.CONNECTED

            AaVideoBridge.resetSessionState()

            assertFalse(AaVideoBridge.headunitSessionLive)
            assertEquals(ProjectionHarness.HeadunitLinkStatus.UNKNOWN, AaVideoBridge.headunitStatus)
        } finally {
            AaVideoBridge.headunitStatus = ProjectionHarness.HeadunitLinkStatus.UNKNOWN
            AaVideoBridge.headunitSessionLive = false
        }
    }
}
