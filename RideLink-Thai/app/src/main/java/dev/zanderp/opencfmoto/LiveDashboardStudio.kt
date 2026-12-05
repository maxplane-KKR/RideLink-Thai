package dev.zanderp.opencfmoto

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** ตัวเลือกหน้าปัดสดที่ใช้วาดภาพส่งไปจอรถ */
internal class LiveDashboardStudio(
    private val activity: AppCompatActivity,
    private val onFactoryRestore: () -> Unit,
    private val onToggleLiveDashboard: () -> Unit,
    private val onChooseObd: () -> Unit,
    private val onTestObd: () -> Unit,
    private val onPickDashboardPhoto: () -> Unit,
) {
    val view = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        setBackgroundResource(R.drawable.card_liquid_glass)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
    }

    private val prefs = activity.getSharedPreferences("tft_studio", Context.MODE_PRIVATE)
    private var liveSettings = prefs.readLiveDashboardSettings()
    private val labels = activity
    private val liveStyleStatus = label(R.string.ridescreen_live_style_title, 15f)
    private val livePreview = ImageView(activity).apply {
        contentDescription = labels.getString(R.string.ridescreen_live_style_preview)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    private val factoryCopyStatus = label(R.string.tft_backup_preparing, 13f).apply { text = "" }
    private val liveStatus = label(R.string.ridescreen_live_status_off, 13f)
    private val obdStatus = label(R.string.ridescreen_obd_idle, 13f)
    private val obdInventory = label(R.string.ridescreen_obd_inventory_none, 13f)
    private val toggleLiveButton = button(R.string.ridescreen_live_open, R.id.btnTftLiveToggle, onToggleLiveDashboard)
    private val photoButton = button(R.string.ridescreen_horizon_photo, R.id.btnTftDashboardPhoto, ::chooseDashboardPhotoAction)
    private var photoBusy = false
    private var expandedGroup: ActionGroup? = null

    init {
        val customize = ActionGroup(R.string.ridescreen_live_customize_group, R.id.btnTftCustomizeGroup) {
            addButtonRow(
                button(R.string.ridescreen_live_choose_style, R.id.btnTftLiveStyle, ::chooseLiveDesign),
                button(R.string.ridescreen_live_choose_theme, R.id.btnTftLiveTheme, ::chooseLiveTheme),
            )
            addView(photoButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addButtonRow(
                button(R.string.ridescreen_live_choose_fields, R.id.btnTftLiveFields, ::chooseLiveFields),
                button(R.string.ridescreen_live_choose_scale, R.id.btnTftLiveScale, ::chooseLiveScale),
            )
        }
        val vehicle = ActionGroup(R.string.ridescreen_live_vehicle_group, R.id.btnTftVehicleGroup) {
            addButtonRow(
                button(R.string.ridescreen_obd_choose, R.id.btnTftObdChoose, onChooseObd),
                button(R.string.ridescreen_obd_test, R.id.btnTftObdTest, onTestObd),
            )
        }
        val returnToBike = button(R.string.ridescreen_return_to_vehicle, R.id.btnTftLiveReturn, onFactoryRestore).apply {
            setCompactBackground(R.drawable.rl_native_red)
        }

        view.addView(label(R.string.ridescreen_live_style_title, 20f))
        view.addButtonRow(toggleLiveButton, returnToBike)
        view.addView(liveStatus)
        view.addView(factoryCopyStatus)
        view.addView(obdStatus)
        view.addView(obdInventory)
        view.addView(label(R.string.ridescreen_live_style_hint, 13f).apply { setPadding(0, dp(8), 0, 0) })
        view.addView(liveStyleStatus)
        view.addView(livePreview, LinearLayout.LayoutParams(-1, dp(165)))
        view.addButtonRow(customize.header, vehicle.header)
        view.addView(customize.panel)
        view.addView(vehicle.panel)
        view.addView(label(R.string.ridescreen_live_explanation, 13f))
        view.addView(label(R.string.ridescreen_live_unknown, 13f))
        view.addView(label(R.string.ridescreen_return_to_vehicle_hint, 13f))
        setLiveActive(RideScreenLiveDashboard.active)
        setObdStatus(LiveObd.status.value)
        setObdInventory(LiveObd.inventory.value)
        DashboardPhotoStore.select(activity, liveSettings.design)
        refreshLivePreview()
        activity.lifecycleScope.launch {
            DashboardPhotoStore.selection.collect { refreshLivePreview() }
        }
    }

    fun setFactoryCopyStatus(resource: Int) = factoryCopyStatus.setText(resource)

    fun setObdInventory(inventory: ObdInventory?) {
        obdInventory.visibility = if (inventory == null) View.GONE else View.VISIBLE
        if (inventory == null) return
        if (inventory.missingRange == 0) {
            obdInventory.setText(R.string.ridescreen_obd_inventory_none)
            return
        }
        val ids = inventory.pids.joinToString(" ") { it.obdHex() }.ifEmpty { "—" }
        val listed = labels.getString(R.string.ridescreen_obd_inventory, inventory.pids.size, ids)
        obdInventory.text = inventory.missingRange?.let {
            "$listed\n${labels.getString(R.string.ridescreen_obd_inventory_partial, it.obdHex())}"
        } ?: listed
    }

    fun setObdStatus(status: LiveObd.Status) {
        obdStatus.text = when (status.phase) {
            LiveObd.Phase.IDLE -> labels.getString(R.string.ridescreen_obd_idle)
            LiveObd.Phase.CONNECTING -> labels.getString(R.string.ridescreen_obd_connecting)
            LiveObd.Phase.WAITING_FOR_ECU -> labels.getString(R.string.ridescreen_obd_waiting)
            LiveObd.Phase.NO_DATA -> labels.getString(R.string.ridescreen_obd_no_data)
            LiveObd.Phase.UNAVAILABLE -> labels.getString(R.string.ridescreen_obd_unavailable)
            LiveObd.Phase.FAILED -> labels.getString(R.string.ridescreen_obd_failed)
            LiveObd.Phase.LIVE -> {
                val sample = status.sample
                val base = labels.getString(
                    R.string.ridescreen_obd_sample,
                    sample.rpm?.roundToInt()?.toString() ?: "—",
                    sample.coolant?.roundToInt()?.toString() ?: "—",
                    sample.volt?.let { String.format("%.2f", it) } ?: "—",
                )
                val extra = labels.getString(
                    R.string.ridescreen_obd_extra_sample,
                    sample.load?.roundToInt()?.toString() ?: "—",
                    sample.intake?.roundToInt()?.toString() ?: "—",
                    sample.manifoldPressureKpa?.roundToInt()?.toString() ?: "—",
                    sample.relativeThrottle?.roundToInt()?.toString() ?: "—",
                )
                "$base\n$extra"
            }
        }
    }

    fun setLiveActive(active: Boolean) {
        val state = LiveDashboardButtonState.forActive(active)
        toggleLiveButton.setText(state.action)
        toggleLiveButton.setCompactBackground(state.background)
        liveStatus.setText(state.status)
        liveStatus.setTextColor(ContextCompat.getColor(labels, state.statusColor))
    }

    private fun updatePhotoButton() {
        val selection = DashboardPhotoStore.selection.value
        photoButton.isEnabled = !photoBusy && selection?.let { it.design == liveSettings.design && it.ready } == true
    }

    private fun refreshLivePreview() {
        updatePhotoButton()
        val theme = if (liveSettings.light) R.string.ridescreen_live_light else R.string.ridescreen_live_dark
        liveStyleStatus.text = labels.getString(R.string.ridescreen_live_style_selected,
            liveSettings.design.label, labels.getString(theme))
        val image = SelectedDashboardRenderer.render(
            400, 184, LiveDashboardData(clockText = DashboardClock.formatNow()), liveSettings,
            labels.getString(R.string.ridescreen_live_no_vehicle_data), standalone = true,
            photo = DashboardPhotoStore.photoFor(liveSettings.design),
        )
        livePreview.setImageBitmap(image)
    }

    private fun setLiveSettings(value: LiveDashboardSettings) {
        liveSettings = value
        prefs.writeLiveDashboardSettings(value)
        RideScreenLiveDashboard.updateSettings(activity, value)
        refreshLivePreview()
    }

    fun onDashboardPhotoSelected(uri: Uri) {
        val settings = liveSettings
        activity.lifecycleScope.launch {
            photoBusy = true
            updatePhotoButton()
            try {
                val bitmap = withContext(Dispatchers.IO) { decodeTftPhoto(activity, uri) }
                if (bitmap == null) {
                    Toast.makeText(activity, R.string.tft_photo_error, Toast.LENGTH_SHORT).show()
                } else {
                    editDashboardPhoto(settings, DashboardPhoto(bitmap))
                }
            } finally {
                photoBusy = false
                updatePhotoButton()
            }
        }
    }

    private fun chooseDashboardPhotoAction() {
        val settings = liveSettings
        val photo = DashboardPhotoStore.photoFor(settings.design)
        if (photo == null) {
            onPickDashboardPhoto()
            return
        }
        val options = intArrayOf(
            R.string.ridescreen_horizon_photo_pick, R.string.ridescreen_horizon_photo_edit, R.string.tft_remove_photo,
        )
        AlertDialog.Builder(activity)
            .setTitle(R.string.ridescreen_horizon_photo)
            .setItems(options.map(labels::getString).toTypedArray()) { _, option ->
                when (option) {
                    0 -> onPickDashboardPhoto()
                    1 -> editDashboardPhoto(settings, photo)
                    2 -> saveDashboardPhoto(settings.design, null)
                }
            }
            .setNegativeButton(R.string.tft_cancel, null).show()
    }

    private fun editDashboardPhoto(settings: LiveDashboardSettings, photo: DashboardPhoto) {
        showDashboardPhotoEditor(activity, settings, photo) { saveDashboardPhoto(settings.design, it) }
    }

    private fun saveDashboardPhoto(design: LiveDashboardDesign, photo: DashboardPhoto?) {
        activity.lifecycleScope.launch {
            photoBusy = true
            updatePhotoButton()
            try {
                val saved = withContext(Dispatchers.IO) { DashboardPhotoStore.save(activity, design, photo) }
                if (!saved) Toast.makeText(activity, R.string.ridescreen_horizon_photo_save_error, Toast.LENGTH_SHORT).show()
            } finally {
                photoBusy = false
                updatePhotoButton()
            }
        }
    }

    private fun chooseLiveDesign() {
        val designs = LiveDashboardDesign.entries
        val settings = liveSettings
        val thumbnails = mutableListOf<ImageView>()
        val gallery = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val scroll = ScrollView(activity).apply { addView(gallery) }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.ridescreen_live_choose_style)
            .setView(scroll)
            .setNegativeButton(R.string.tft_cancel, null)
            .create()
        val worker = Executors.newSingleThreadExecutor()

        designs.chunked(2).forEach { pair ->
            val row = LinearLayout(activity)
            pair.forEachIndexed { column, design ->
                val selected = design == settings.design
                val thumbnail = ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                thumbnails.add(thumbnail)
                val title = TextView(activity).apply {
                    text = design.label
                    textSize = 13f
                    setTextColor(if (selected) 0xff70ebc2.toInt() else Color.WHITE)
                    setPadding(0, dp(5), 0, 0)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(6), dp(6), dp(6), dp(8))
                    background = GradientDrawable().apply {
                        setColor(0xff101d2a.toInt())
                        cornerRadius = dp(10).toFloat()
                        setStroke(dp(if (selected) 2 else 1), if (selected) 0xff35d99f.toInt() else 0xff34495b.toInt())
                    }
                    isSelected = selected
                    isFocusable = true
                    contentDescription = title.text
                    addView(thumbnail, LinearLayout.LayoutParams(-1, dp(80)))
                    addView(title)
                    setOnClickListener {
                        setLiveSettings(liveSettings.copy(design = design))
                        dialog.dismiss()
                    }
                }
                row.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (column > 0) marginStart = dp(8)
                })
            }
            if (pair.size == 1) row.addView(View(activity), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = dp(8) })
            gallery.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        dialog.setOnDismissListener {
            worker.shutdownNow()
            thumbnails.forEach { it.setImageDrawable(null) }
        }
        dialog.show()
        designs.forEachIndexed { index, design ->
            worker.execute {
                if (Thread.currentThread().isInterrupted) return@execute
                val photo = DashboardPhotoStore.photoForPreview(activity.applicationContext, design)
                val image = SelectedDashboardRenderer.render(
                    320, 147, LiveDashboardData(clockText = DashboardClock.formatNow()), settings.copy(design = design),
                    labels.getString(R.string.ridescreen_live_no_vehicle_data), standalone = true, photo = photo,
                )
                activity.runOnUiThread {
                    if (dialog.isShowing) thumbnails[index].setImageBitmap(image) else image.recycle()
                }
            }
        }
    }

    private fun chooseLiveTheme() {
        val themes = arrayOf(labels.getString(R.string.ridescreen_live_light), labels.getString(R.string.ridescreen_live_dark))
        AlertDialog.Builder(activity).setTitle(R.string.ridescreen_live_choose_theme)
            .setSingleChoiceItems(themes, if (liveSettings.light) 0 else 1) { dialog, index ->
                setLiveSettings(liveSettings.copy(light = index == 0))
                dialog.dismiss()
            }
            .setNegativeButton(R.string.tft_cancel, null).show()
    }

    private fun chooseLiveFields() {
        val names = listOf(
            R.string.ridescreen_live_metric_speed, R.string.ridescreen_live_metric_rpm,
            R.string.ridescreen_live_metric_coolant, R.string.ridescreen_live_metric_volt,
            R.string.ridescreen_live_metric_load, R.string.ridescreen_live_metric_intake,
            R.string.ridescreen_live_metric_baro, R.string.ridescreen_live_metric_throttle,
        ).map(labels::getString).toTypedArray()
        val fields = LiveDashboardSpec.fields
        val checked = BooleanArray(fields.size) { fields[it] in liveSettings.visibleFields }
        AlertDialog.Builder(activity).setTitle(R.string.ridescreen_live_choose_fields)
            .setMultiChoiceItems(names, checked) { _, index, selected -> checked[index] = selected }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                setLiveSettings(liveSettings.copy(visibleFields = fields.filterIndexed { index, _ -> checked[index] }.toSet()))
            }
            .setNegativeButton(R.string.tft_cancel, null).show()
    }

    private fun chooseLiveScale() {
        if (!liveSettings.design.hasRpmScale) {
            chooseScale(isSpeed = true)
            return
        }
        val labelsForScale = arrayOf(labels.getString(R.string.ridescreen_live_scale_speed),
            labels.getString(R.string.ridescreen_live_scale_rpm))
        AlertDialog.Builder(activity).setTitle(R.string.ridescreen_live_choose_scale)
            .setItems(labelsForScale) { _, selected -> chooseScale(isSpeed = selected == 0) }
            .setNegativeButton(R.string.tft_cancel, null).show()
    }

    private fun chooseScale(isSpeed: Boolean) {
        val values = if (isSpeed) LiveDashboardSpec.speedOptions else LiveDashboardSpec.rpmOptions
        val current = if (isSpeed) liveSettings.speedMax else liveSettings.rpmMax
        val title = if (isSpeed) R.string.ridescreen_live_scale_speed else R.string.ridescreen_live_scale_rpm
        AlertDialog.Builder(activity).setTitle(title)
            .setSingleChoiceItems(values.map(Int::toString).toTypedArray(), values.indexOf(current)) { dialog, index ->
                val next = if (isSpeed) liveSettings.copy(speedMax = values[index]) else liveSettings.copy(rpmMax = values[index])
                setLiveSettings(next)
                dialog.dismiss()
            }
            .setNegativeButton(R.string.tft_cancel, null).show()
    }

    private fun label(resource: Int, size: Float) = TextView(labels).apply {
        setText(resource)
        textSize = size
        setTextColor(if (size >= 20) Color.WHITE else 0xffb3c4d5.toInt())
    }

    private fun button(resource: Int, @IdRes viewId: Int, action: () -> Unit) = AppCompatButton(labels).apply {
        id = viewId
        setText(resource)
        setTextColor(ContextCompat.getColor(labels, R.color.text_primary))
        textSize = 13f
        isAllCaps = false
        setSingleLine(false)
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setMinWidth(0)
        minimumWidth = 0
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        stateListAnimator = null
        elevation = 0f
        backgroundTintList = null
        setCompactBackground(R.drawable.rl_native_neutral)
        setOnClickListener { action() }
    }

    private fun AppCompatButton.setCompactBackground(@DrawableRes background: Int) {
        setBackgroundResource(background)
        setPaddingRelative(dp(12), dp(4), dp(12), dp(4))
    }

    private inner class ActionGroup(title: Int, @IdRes headerId: Int, addActions: LinearLayout.() -> Unit) {
        private val name = labels.getString(title)
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(8), 0, dp(8), 0)
            addActions()
        }
        val header = button(title, headerId, ::toggle).apply { contentDescription = name }

        init {
            setExpanded(false)
        }

        private fun toggle() {
            val wasExpanded = expandedGroup === this
            expandedGroup?.setExpanded(false)
            expandedGroup = if (wasExpanded) null else this
            if (!wasExpanded) setExpanded(true)
        }

        private fun setExpanded(expanded: Boolean) {
            panel.visibility = if (expanded) View.VISIBLE else View.GONE
            val arrow = if (expanded) "▴" else "▾"
            header.text = labels.getString(R.string.ridescreen_live_group_label, name, arrow)
            header.setCompactBackground(if (expanded) R.drawable.rl_native_teal else R.drawable.rl_native_neutral)
            val state = if (expanded) R.string.ridescreen_live_group_expanded else R.string.ridescreen_live_group_collapsed
            ViewCompat.setStateDescription(header, labels.getString(state))
        }
    }

    private fun LinearLayout.addButtonRow(left: AppCompatButton, right: AppCompatButton) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(8)
            })
        }
        addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()
}
