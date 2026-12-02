package dev.zanderp.opencfmoto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class DashboardPhoto(
    val bitmap: Bitmap,
    val crop: TftPhotoCrop = TftPhotoCrop(),
    val strength: Int = 32,
    val fill: Boolean = true,
) {
    /** วาดใต้ลวดลายและข้อมูลของหน้าปัด ทั้งในพรีวิวและภาพที่ส่งไปจอรถ */
    fun draw(canvas: Canvas, width: Float, height: Float) {
        val framing = if (fill) crop else TftPhotoCrop()
        val frame = framing.frame(bitmap.width, bitmap.height, fill, width, height)
        val bounds = RectF(frame.left, frame.top, frame.left + frame.width, frame.top + frame.height)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 255 * strength / 100 }
        canvas.save()
        canvas.clipRect(0f, 0f, width, height)
        canvas.drawBitmap(bitmap, null, bounds, paint)
        canvas.restore()
    }

    companion object {
        const val MIN_STRENGTH = 5
        const val MAX_STRENGTH = 55
    }
}

/** เก็บหนึ่งรูปต่อรูปแบบ และโหลดเฉพาะรูปของหน้าปัดที่เลือกสำหรับภาพสด */
internal object DashboardPhotoStore {
    private const val FORMAT = 1
    data class Selection(val design: LiveDashboardDesign, val photo: DashboardPhoto?, val ready: Boolean)

    private val current = MutableStateFlow<Selection?>(null)
    val selection = current.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val diskLock = Any()
    private var generation = 0L

    // ใช้ชื่อเดิมสำหรับ Horizon เพื่อเก็บรูปและค่าครอปที่ผู้ใช้ตั้งไว้ในเดโมก่อนหน้า
    fun fileName(design: LiveDashboardDesign): String =
        if (design == LiveDashboardDesign.HORIZON) "horizon-background" else "dashboard-background-${design.id}"

    private fun file(context: Context, design: LiveDashboardDesign) =
        AtomicFile(File(context.noBackupFilesDir, fileName(design)))

    private fun forDesign(design: LiveDashboardDesign): Selection? =
        current.value?.takeIf { it.design == design && it.ready }

    fun photoFor(design: LiveDashboardDesign): DashboardPhoto? = forDesign(design)?.photo

    fun select(context: Context, design: LiveDashboardDesign) {
        val request = synchronized(stateLock) {
            if (current.value?.design == design) return
            current.value = Selection(design, null, ready = false)
            ++generation
        }
        val app = context.applicationContext
        scope.launch {
            synchronized(diskLock) {
                // ข้ามคำขอเก่าที่ยังไม่ได้เริ่มอ่านเมื่อผู้ใช้สลับรูปแบบเร็ว ๆ
                if (synchronized(stateLock) { generation != request }) return@synchronized
                val photo = read(app, design)
                synchronized(stateLock) {
                    if (generation == request) current.value = Selection(design, photo, ready = true)
                }
            }
        }
    }

    /** เรียกบน worker สำหรับรูปย่อ เพื่อไม่เก็บบิตแมปของทุกแบบไว้ในหน่วยความจำ */
    fun photoForPreview(context: Context, design: LiveDashboardDesign): DashboardPhoto? = synchronized(diskLock) {
        val cached = forDesign(design)
        if (cached != null) cached.photo else read(context, design)
    }

    private fun read(context: Context, design: LiveDashboardDesign): DashboardPhoto? = runCatching {
        DataInputStream(file(context, design).openRead()).use { input ->
            if (input.readInt() != FORMAT || !input.readBoolean()) return@use null
            val crop = TftPhotoCrop(input.readFloat(), input.readFloat(), input.readFloat())
            if (crop.x !in 0f..1f || crop.y !in 0f..1f || crop.zoom !in 1f..TftPhotoCrop.MAX_ZOOM) return@use null
            val strength = input.readInt().coerceIn(DashboardPhoto.MIN_STRENGTH, DashboardPhoto.MAX_STRENGTH)
            val fill = input.readBoolean()
            BitmapFactory.decodeStream(input)?.let { DashboardPhoto(it, crop, strength, fill) }
        }
    }.getOrNull()

    fun save(context: Context, design: LiveDashboardDesign, value: DashboardPhoto?): Boolean = synchronized(diskLock) {
        val target = file(context, design)
        var pending: FileOutputStream? = null
        try {
            val stream = target.startWrite().also { pending = it }
            val data = DataOutputStream(stream)
            data.writeInt(FORMAT)
            data.writeBoolean(value != null)
            if (value != null) {
                data.writeFloat(value.crop.x)
                data.writeFloat(value.crop.y)
                data.writeFloat(value.crop.zoom)
                data.writeInt(value.strength)
                data.writeBoolean(value.fill)
                check(value.bitmap.compress(Bitmap.CompressFormat.PNG, 100, data))
            }
            data.flush()
            target.finishWrite(stream)
            synchronized(stateLock) {
                if (current.value?.design == design) {
                    generation++
                    current.value = Selection(design, value, ready = true)
                }
            }
            true
        } catch (_: Exception) {
            pending?.let(target::failWrite)
            false
        }
    }
}
