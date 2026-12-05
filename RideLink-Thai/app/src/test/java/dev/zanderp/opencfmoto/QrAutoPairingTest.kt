package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class QrAutoPairingTest {
    private val official = "https://WWW.CARBIT.COM.CN/pair"
    private val legacy = "https://pairing.example.invalid/pair"
    private val wifi = "ssid=DEMO_TFT&pwd=Example42"
    private val peer = "mac=02:11:22:33:44:55"

    @Test fun officialCarbitQrKeepsSoftApAndLegacyWithoutAnAction() {
        for (query in listOf(wifi, "action=1&$wifi", "action=2&$wifi", "action=9&$wifi")) {
            val qr = checkNotNull(QrData.parseSupportedPairing("$official?$query"))
            assertTrue(qr.supportsAp)
            assertFalse(qr.requiresP2p)
        }
        assertNull(QrData.parseSupportedPairing("$official/download"))
    }

    @Test fun legacyOemQrKeepsZontes150xAndCfmotoMotoplayWhenKnownModelAndTransportArePresent() {
        val zontesRaw = "$legacy?action=1&$wifi&modelid=48406"
        val zontesQr = checkNotNull(SavedBike(zontesRaw, "Example 150X").qr)
        assertSame(ZontesProfile, BikeProfiles.selectByQr(zontesQr))

        val cfmotoRaw = "$legacy?action=8&$peer&modelid=66660742"
        val cfmoto = checkNotNull(SavedBike(cfmotoRaw, "Example MotoPlay").qr)
        assertTrue(cfmoto.requiresP2p)
        assertSame(Cfdl16MotoPlayLandscapeProfile, BikeProfiles.selectByQr(cfmoto))

        assertNull(QrData.parseSupportedPairing("$legacy?action=1&$wifi"))
        assertNull(QrData.parseSupportedPairing("$legacy?$wifi&modelid=48406"))
    }

    @Test fun softApRejectsAuthThatCannotUseWifiPersonalPsk() {
        for (auth in listOf("WEP", "open", "nopass", "SAE", "WPA3-SAE", "WPA2-EAP", "WPA2-Enterprise")) {
            assertNull(auth, QrData.parseSupportedPairing("$official?action=1&$wifi&auth=$auth"))
            assertNull(auth, QrData.parseSupportedPairing("$legacy?action=9&$wifi&modelid=48406&auth=$auth"))
        }
        for (auth in listOf("WPA2", "wpa2-psk", "WPA2_PSK", "WPA/WPA2")) {
            assertTrue(checkNotNull(QrData.parseSupportedPairing("$official?action=1&$wifi&auth=$auth")).supportsAp)
        }
    }

    @Test fun wifiDirectRequiresUsableGroupCredentialsOrARealPeer() {
        val direct350 = checkNotNull(QrData.parseSupportedPairing("$legacy?action=8&$peer&modelid=21321"))
        assertTrue(direct350.requiresP2p)
        assertEquals("Wi-Fi Direct", direct350.ssid)
        val group = "$official?action=8&ssid=DIRECT-DEMO&pwd=Example42"
        assertTrue(checkNotNull(QrData.parseSupportedPairing(group)).requiresP2p)
        val groupWithInvalidMac = checkNotNull(QrData.parseSupportedPairing("$group&mac=bad:address"))
        assertTrue(groupWithInvalidMac.requiresP2p)
        assertEquals("DIRECT-DEMO", groupWithInvalidMac.ssid)
        assertNull(groupWithInvalidMac.mac)
        assertNull(QrData.parseSupportedPairing("$group&auth=SAE"))
        assertNull(QrData.parseSupportedPairing("$official?action=8&ssid=DIRECT-A&pwd=Example42"))
        assertTrue(checkNotNull(QrData.parseSupportedPairing("$official?action=8&ssid=ZT_DEMO&$peer")).requiresP2p)
        assertNull(QrData.parseSupportedPairing("$official?action=8&$wifi"))
        assertNull(QrData.parseSupportedPairing("$official?action=8&mac=00:00:00:00:00:00"))
        assertNull(QrData.parseSupportedPairing("$official?action=8&mac=bad:address"))
        assertNull(QrData.parseSupportedPairing("$official?action=8&bm=02:11:22:33:44:55"))
    }

    @Test fun motofunIsAcceptedOnlyForTheCarbitFamily() {
        val motofun = "https://admin.motomorini.com/app.html"
        val supported = "$motofun?Wifi=MLN_TEST#Example42#021122334455&ProductID=21333"
        val knownSsid = "$motofun?Wifi=MLN_TEST#Example42#021122334455"
        for (raw in listOf(supported, knownSsid)) {
            val qr = checkNotNull(QrData.parseSupportedPairing(raw))
            assertTrue(qr.supportsAp)
            assertSame(MoriniMlSoftApProfile, BikeProfiles.selectByQr(qr))
        }
        assertNull(QrData.parseSupportedPairing("$motofun?Wifi=ML_TEST#Example42#021122334455"))
        assertNull(QrData.parseSupportedPairing("$motofun?Wifi=MLN_TEST#Example42#021122334455&ProductID=00297"))
        assertNull(QrData.parseSupportedPairing("$motofun/yunmo?Wifi=MLN_TEST#Example42#021122334455&ProductID=21333"))
    }

    @Test fun storedUnsupportedWifiAndAccessoryCodesCannotStartAProjection() {
        val rejected = listOf(
            "WIFI:T:WPA;S:DEMO;P:Example42;;",
            "$legacy?action=1&$wifi",
            "$official?action=128&bm=02:11:22:33:44:55",
            "CARBIT021122334455",
            "https://g.thinkerride.com?CQKY_DEMO&Example42&ap=1",
            "https://g.thinkerride.com/pair?action=1&$wifi&modelid=48406",
            "https://carbit.com.cn.example.invalid/pair?action=1&$wifi&modelid=48406",
            "https://carbit.com.cn@example.invalid/pair?action=1&$wifi&modelid=48406",
            "$official?action=1&action=9&$wifi",
            "$official?action=1&ssid=DEMO&pwd=no",
        )
        for (raw in rejected) {
            assertNull(QrData.parseSupportedPairing(raw))
            assertNull(SavedBike(raw, "Unsupported").qr)
        }
    }
}
