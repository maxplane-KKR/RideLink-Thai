package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardPhotoStoreTest {
    @Test
    fun eachDashboardDesignHasItsOwnPhotoFile() {
        val designs = LiveDashboardDesign.entries
        val files = designs.map(DashboardPhotoStore::fileName)
        assertEquals(designs.size, files.toSet().size)
        assertEquals("dashboard-background-sport", DashboardPhotoStore.fileName(LiveDashboardDesign.SPORT))
        assertEquals("dashboard-background-racing", DashboardPhotoStore.fileName(LiveDashboardDesign.RACING))
    }

    @Test
    fun horizonKeepsThePhotoSavedByTheOldDemo() {
        assertEquals("horizon-background", DashboardPhotoStore.fileName(LiveDashboardDesign.HORIZON))
    }
}
