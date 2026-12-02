package dev.zanderp.opencfmoto

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.min
import kotlin.math.roundToInt

@SuppressLint("ClickableViewAccessibility")
internal fun showDashboardPhotoEditor(
    activity: AppCompatActivity,
    settings: LiveDashboardSettings,
    initial: DashboardPhoto,
    onApply: (DashboardPhoto) -> Unit,
) {
    val width = SelectedDashboardLayout.WIDTH
    val height = SelectedDashboardLayout.HEIGHT
    val density = activity.resources.displayMetrics.density
    val spacing = (16 * density).roundToInt()
    val preview = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = activity.getString(R.string.tft_crop_preview, settings.design.label)
    }
    val zoomLabel = TextView(activity)
    val strengthLabel = TextView(activity)
    var draft = initial
    val zoom = SeekBar(activity).apply {
        min = 100
        max = (TftPhotoCrop.MAX_ZOOM * 100).roundToInt()
        progress = (draft.crop.zoom * 100).roundToInt()
        contentDescription = activity.getString(R.string.tft_crop_zoom)
    }
    val strength = SeekBar(activity).apply {
        min = DashboardPhoto.MIN_STRENGTH
        max = DashboardPhoto.MAX_STRENGTH
        progress = draft.strength
        contentDescription = activity.getString(R.string.tft_photo_strength)
    }
    val hint = TextView(activity).apply {
        text = activity.getString(R.string.tft_crop_hint, settings.design.label)
    }

    fun updatePreview() {
        zoom.visibility = if (draft.fill) View.VISIBLE else View.GONE
        zoomLabel.visibility = zoom.visibility
        hint.visibility = zoom.visibility
        zoomLabel.text = activity.getString(R.string.tft_crop_zoom_value, (draft.crop.zoom * 100).roundToInt())
        strengthLabel.text = activity.getString(R.string.tft_photo_strength_value, draft.strength)
        preview.setImageBitmap(SelectedDashboardRenderer.render(
            400, 184, LiveDashboardData(clockText = DashboardClock.formatNow()), settings,
            activity.getString(R.string.ridescreen_live_no_vehicle_data), standalone = true, photo = draft,
        ))
    }

    fun SeekBar.onAdjust(action: (Int) -> Unit) {
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) {
                    action(value)
                    updatePreview()
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    zoom.onAdjust { draft = draft.copy(crop = draft.crop.copy(zoom = it / 100f)) }
    strength.onAdjust { draft = draft.copy(strength = it) }

    val fill = RadioButton(activity).apply { id = View.generateViewId(); setText(R.string.tft_fill) }
    val contain = RadioButton(activity).apply { id = View.generateViewId(); setText(R.string.tft_contain) }
    val fitOptions = RadioGroup(activity).apply {
        addView(fill)
        addView(contain)
        check(if (draft.fill) fill.id else contain.id)
        setOnCheckedChangeListener { _, id ->
            draft = draft.copy(fill = id == fill.id)
            updatePreview()
        }
    }

    var lastX = 0f
    var lastY = 0f
    preview.setOnTouchListener { view, event ->
        if (!draft.fill) return@setOnTouchListener false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> view.parent.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_MOVE -> {
                val scale = min(view.width / width, view.height / height)
                if (event.pointerCount == 1 && scale > 0f) {
                    val crop = draft.crop.drag(
                        (event.x - lastX) / scale, (event.y - lastY) / scale,
                        draft.bitmap.width, draft.bitmap.height, width, height,
                    )
                    if (crop != draft.crop) {
                        draft = draft.copy(crop = crop)
                        updatePreview()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.parent.requestDisallowInterceptTouchEvent(false)
        }
        val pointer = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == 0) 1 else 0
        lastX = event.getX(pointer)
        lastY = event.getY(pointer)
        true
    }

    val content = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(spacing, spacing / 2, spacing, 0)
        addView(preview, LinearLayout.LayoutParams(-1, (165 * density).roundToInt()))
        addView(fitOptions)
        addView(hint)
        addView(zoomLabel)
        addView(zoom)
        addView(strengthLabel)
        addView(strength)
    }
    updatePreview()
    AlertDialog.Builder(activity)
        .setTitle(R.string.ridescreen_horizon_photo)
        .setView(ScrollView(activity).apply { addView(content) })
        .setNegativeButton(R.string.tft_cancel, null)
        .setPositiveButton(R.string.ridescreen_horizon_photo_apply) { _, _ -> onApply(draft) }
        .show()
}
