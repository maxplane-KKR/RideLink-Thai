package dev.zanderp.opencfmoto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** ตัวอย่างสำหรับทดสอบหน้าตาการ์ดบนเครื่องจริง */
class UpdatePreviewReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (context.packageName != "app.ridelink.thai.demo" || intent.action != "app.ridelink.thai.demo.PREVIEW_UPDATE") return
        val version = BuildConfig.VERSION_NAME
        val nextPatch = version.substringAfterLast('.').toInt() + 1
        ReleaseUpdates.show(context, version.substringBeforeLast('.') + "." + nextPatch, preview = true)
    }
}
