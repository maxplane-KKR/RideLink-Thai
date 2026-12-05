package dev.zanderp.opencfmoto

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class BikeProfileSelectionTest {
    @Test fun savedOverridesResolveToExistingConnectionProfiles() {
        assertSame(MoriniMlSoftApProfile, ProfileOverride.byId("morini_soft_ap").resolve())
        assertSame(LegacyCfdl16Profile, ProfileOverride.byId("legacy").resolve())
        assertSame(Nk800Profile, ProfileOverride.byId("nk800").resolve())
        assertSame(Cfdl26NkTouchProfile, ProfileOverride.byId("nk_adv").resolve())
        assertSame(ClC450Profile, ProfileOverride.byId("clc450").resolve())
        assertSame(ProfileOverride.ZONTES_5INCH, ProfileOverride.byId("zontes"))
        assertSame(ProfileOverride.AUTO, ProfileOverride.byId("auto"))
        assertSame(ProfileOverride.AUTO, ProfileOverride.byId(null))
        assertNull(ProfileOverride.AUTO.resolve())
    }

    @Test fun genericWifiCannotBeTurnedIntoAnAlternateBrandProfile() {
        val unsupported = SavedBike("WIFI:T:WPA;S:DEMO;P:Example42;;", "Example")
        assertNull(unsupported.qr)
        assertSame(LegacyCfdl16Profile, BikeProfiles.selectByQr(unsupported.qr))
    }

    @Test fun recognizedMoriniAndCfmotoEvidenceWinsOverNumberInSsid() {
        assertSame(MoriniMlSoftApProfile, BikeProfiles.selectByQr(qr("MLN_TEST368")))
        assertSame(MoriniMlSoftApProfile, BikeProfiles.selectByQr(qr("EXAMPLE_703", "21333")))
        assertSame(Cfdl26LandscapeProfile, BikeProfiles.selectByQr(qr("CFMOTO_TEST368", "37426")))
        assertSame(Cfdl26PortraitProfile, BikeProfiles.selectByQr(qr("DIRECT-TEST368", "37426", action = 8)))
        assertSame(LegacyCfdl16Profile, BikeProfiles.selectByQr(qr("CFMOTO_TEST703")))
    }

    @Test fun hexadecimalCarbitSsidUsesKnownBrandBeforeTheZontesFallback() {
        val hexSsid = "A123456789ABCDEF"
        assertSame(MoriniMlSoftApProfile, BikeProfiles.selectByQr(qr(hexSsid, "21322")))
        assertSame(Cfdl26LandscapeProfile, BikeProfiles.selectByQr(qr(hexSsid, "37426")))
        assertSame(Cfdl16MotoPlayLandscapeProfile, BikeProfiles.selectByQr(qr(hexSsid, "66660742")))
        assertSame(ZontesProfile, BikeProfiles.selectByQr(qr(hexSsid, "48406")))
        assertSame(ZontesProfile, BikeProfiles.selectByQr(qr(hexSsid)))
    }

    @Test fun autoKeepsZontes150xAndHdDetection() {
        assertSame(ZontesProfile, BikeProfiles.selectByQr(qr("ZT_TEST_368", "48406")))
        assertSame(ZontesHdProfile, BikeProfiles.selectByQr(qr("ZT_TEST_703")))
        assertSame(ZontesHdProfile, BikeProfiles.selectByQr(qr("EXAMPLE_350E")))
        assertSame(Cfdl16MotoPlayLandscapeProfile, BikeProfiles.selectByQr(qr("ZT_TEST_368", "21334")))
    }

    private fun qr(ssid: String, modelId: String? = null, action: Int = 1) =
        QrData(ssid, "", null, null, null, action, modelId, null, null)
}
