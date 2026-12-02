package dev.zanderp.opencfmoto

import android.app.Application

class RideLinkApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        TftDiagnostics.initialize(noBackupFilesDir, resources)
        val preferences = getSharedPreferences("tft_studio", MODE_PRIVATE)
        DashboardPhotoStore.select(this, preferences.readLiveDashboardSettings().design)
    }
}
