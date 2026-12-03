package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZontesQrTest {
    @Test fun savedMacOnly350QrSelectsWifiDirect() {
        val saved = SavedBike(
            "https://example.invalid/?action=8&mac=02:11:22:33:44:55&name=ZT_TEST&modelid=21321&channel=JCDZ21",
            "Zontes 350",
        )
        val qr = checkNotNull(saved.qr)
        assertTrue(qr.requiresP2p)
        assertFalse(qr.supportsPhoneHotspot)
        assertEquals("02:11:22:33:44:55", qr.mac)
        assertEquals("", qr.pwd)
        assertEquals("ZT_TEST", qr.ssid)
        assertEquals("21321", qr.modelId)
        assertEquals("JCDZ21", qr.channel)
    }

    @Test fun macOnly350QrWithoutANameStillSelectsWifiDirect() {
        val qr = checkNotNull(QrData.parse("https://example.invalid/?action=8&mac=02:11:22:33:44:55&modelid=21313"))
        assertTrue(qr.requiresP2p)
        assertEquals("Wi-Fi Direct", qr.ssid)
        assertEquals("21313", qr.modelId)
    }

    @Test fun normalQrTransportStillFollowsItsAdvertisedCapabilities() {
        val prefix = "https://example.invalid/?ssid=TEST350&pwd=synthetic-demo&modelid=21321"
        assertTrue(checkNotNull(QrData.parse("$prefix&action=8")).requiresP2p)
        assertTrue(checkNotNull(QrData.parse("$prefix&action=9")).supportsAp)
        assertFalse(checkNotNull(QrData.parse("$prefix&action=9")).requiresP2p)
        val zontes150x = checkNotNull(QrData.parse(
            "https://example.invalid/?action=1&ssid=TEST150&pwd=synthetic-demo&modelid=48406",
        ))
        val zontes368 = checkNotNull(QrData.parse(
            "https://example.invalid/?action=9&ssid=TEST368&pwd=synthetic-demo&modelid=21334",
        ))
        val genericWifi = checkNotNull(QrData.parse(
            "https://example.invalid/?action=8&wifi=TEST-GENERIC&password=synthetic-demo&mac=02:11:22:33:44:55",
        ))
        for (qr in listOf(zontes150x, zontes368, genericWifi)) {
            assertTrue(qr.supportsAp)
            assertFalse(qr.requiresP2p)
        }

        val hotspot = checkNotNull(QrData.parse("https://example.invalid/?action=128&bm=02:11:22:33:44:55"))
        assertTrue(hotspot.supportsPhoneHotspot)
        assertFalse(hotspot.requiresP2p)
    }
}
