package dev.zanderp.opencfmoto

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal object ReleaseUpdates {
    private const val REPO = "maxplane-KKR/RideLink-Thai"
    private const val DAY_MS = 86_400_000L
    private val stableTag = Regex("""v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})""")
    private var checking = false

    fun isNewer(tag: String, installed: String): Boolean {
        val remote = stableTag.matchEntire(tag)?.groupValues?.drop(1) ?: return false
        val local = stableTag.matchEntire(installed)?.groupValues?.drop(1) ?: return false
        for (index in remote.indices) {
            val difference = remote[index].toInt() - local[index].toInt()
            if (difference != 0) return difference > 0
        }
        return false
    }

    // เรียกบน main thread จากหน้าหลัก ขณะส่งแจ้งเตือนตรวจสถานะการฉายซ้ำ
    suspend fun check(context: Context, canNotify: () -> Boolean) {
        if (checking || !canNotify()) return
        val prefs = context.getSharedPreferences("github_release_updates", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("checked_at", 0L) in 0 until DAY_MS) return
        checking = true
        try {
            val release = withContext(Dispatchers.IO) {
                val connection = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 4_000
                    connection.readTimeout = 4_000
                    connection.setRequestProperty("Accept", "application/vnd.github+json")
                    connection.setRequestProperty("User-Agent", "RideLink-TH/" + BuildConfig.VERSION_NAME)
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
                    val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    if (json.getBoolean("draft") || json.getBoolean("prerelease")) null else json.getString("tag_name")
                } finally {
                    connection.disconnect()
                }
            } ?: return
            if (!canNotify()) return
            val edit = prefs.edit()
            if (isNewer(release, BuildConfig.VERSION_NAME) && prefs.getString("notified_tag", null) != release) {
                if (!show(context, release)) return
                edit.putString("notified_tag", release)
            }
            edit.putLong("checked_at", now).apply()
        } catch (_: IOException) {
            // ตรวจใหม่เมื่อผู้ใช้กลับมาเปิดแอปและมีเครือข่าย
        } catch (_: org.json.JSONException) {
            // ไม่แจ้งเตือนเมื่อ GitHub ตอบข้อมูลรุ่นไม่ครบ
        } finally {
            checking = false
        }
    }

    fun show(context: Context, tag: String, preview: Boolean = false): Boolean {
        if (!stableTag.matches(tag)) return false
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val labels = ContextCompat.getContextForLanguage(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        val channel = NotificationChannel("release_updates", labels.getString(R.string.release_channel), NotificationManager.IMPORTANCE_DEFAULT)
        manager.createNotificationChannel(channel)
        if (manager.getNotificationChannel(channel.id).importance == NotificationManager.IMPORTANCE_NONE) return false
        val page = if (preview) "https://github.com/$REPO/releases" else "https://github.com/$REPO/releases/tag/$tag"
        val tap = PendingIntent.getActivity(context, 0, Intent(Intent.ACTION_VIEW, Uri.parse(page)), PendingIntent.FLAG_IMMUTABLE)
        val body = labels.getString(if (preview) R.string.release_preview_body else R.string.release_body, tag.removePrefix("v"), BuildConfig.VERSION_NAME)
        val notification = Notification.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_ridelink_notification)
            .setLargeIcon(Icon.createWithResource(context, R.drawable.update_preview_logo))
            .setContentTitle(labels.getString(if (preview) R.string.release_preview_title else R.string.release_title))
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        manager.notify(if (preview) "ridelink-update-preview" else "ridelink-release", 1, notification)
        return true
    }
}
