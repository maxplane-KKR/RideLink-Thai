package dev.zanderp.opencfmoto

import dev.zanderp.opencfmoto.ParkedBike.Fix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParkedBikeTest {
    @Test fun returnsAReplacementOnlyForFreshAndAccurateFixes() {
        val savedAt = 1_800_000_000_000
        val existing = ParkedBike(12.0, 101.0, 8f, savedAt - 1)
        val accurate = ParkedBike.assessFix(13.0, 100.0, 50f, 15_000, savedAt)
        assertEquals(Fix.Ready(ParkedBike(13.0, 100.0, 50f, savedAt)), accurate)

        val stale = ParkedBike.assessFix(13.0, 100.0, 8f, 15_001, savedAt)
        val inaccurate = ParkedBike.assessFix(13.0, 100.0, 51f, 1_000, savedAt)
        assertEquals(Fix.Unusable, stale)
        assertEquals(Fix.Inaccurate, inaccurate)
        for (fix in listOf(stale, inaccurate)) {
            assertEquals(existing, (fix as? Fix.Ready)?.point ?: existing)
        }
    }

    @Test fun rejectsUnknownAccuracyAndInvalidCoordinates() {
        val savedAt = 1_800_000_000_000
        assertEquals(Fix.Ready(ParkedBike(-90.0, 180.0, 8f, savedAt)),
            ParkedBike.assessFix(-90.0, 180.0, 8f, 0, savedAt))
        assertEquals(Fix.Inaccurate, ParkedBike.assessFix(13.0, 100.0, null, 1_000, savedAt))
        assertEquals(Fix.Inaccurate, ParkedBike.assessFix(13.0, 100.0, 0f, 1_000, savedAt))
        assertEquals(Fix.Inaccurate, ParkedBike.assessFix(13.0, 100.0, Float.NaN, 1_000, savedAt))
        assertEquals(Fix.Unusable, ParkedBike.assessFix(13.0, 100.0, 8f, -1, savedAt))
        assertEquals(Fix.Unusable, ParkedBike.assessFix(91.0, 100.0, 8f, 0, savedAt))
        assertEquals(Fix.Unusable, ParkedBike.assessFix(13.0, 181.0, 8f, 0, savedAt))
        assertEquals(Fix.Unusable, ParkedBike.assessFix(Double.NaN, 100.0, 8f, 0, savedAt))
    }

    @Test fun roundTripsCoordinatesAccuracyAndSavedTime() {
        val point = ParkedBike(13.754, 100.501, 8.5f, 1_800_000_000_000)
        assertEquals(point, ParkedBike.decode(point.encode()))
        assertEquals("13.754,100.501", point.coordinates)
    }

    @Test fun rejectsCorruptOrUnrecognizedRecords() {
        assertNull(ParkedBike.decode("2|13.754|100.501|8.5|1800000000000"))
        assertNull(ParkedBike.decode("1|13.754|100.501|8.5"))
        assertNull(ParkedBike.decode("1|13.754|100.501|8.5|0"))
        assertNull(ParkedBike.decode("1|13.754|100.501|Infinity|1800000000000"))
    }
}
