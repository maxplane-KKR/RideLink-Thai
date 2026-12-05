package dev.zanderp.opencfmoto

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class ParkedBikeActivity : AppCompatActivity() {
    private val locationManager by lazy { getSystemService(LocationManager::class.java) }
    private val store by lazy { ParkedBikeStore(applicationContext) }
    private val handler = Handler(Looper.getMainLooper())
    private var locationListener: LocationListenerCompat? = null
    private var timeout: Runnable? = null
    private var saved: ParkedBike? = null
    private var busy = true
    private var permissionPending = false
    private var locateAfterLoad = false
    private var settingsAction: Intent? = null

    private lateinit var pointText: TextView
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var saveButton: AppCompatButton
    private lateinit var mapButton: AppCompatButton
    private lateinit var walkButton: AppCompatButton
    private lateinit var shareButton: AppCompatButton
    private lateinit var deleteButton: AppCompatButton
    private lateinit var settingsButton: AppCompatButton

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionPending = false
        if (!canCaptureLocation()) {
            showStatus(Label.INTERRUPTED)
            return@registerForActivityResult
        }
        if (hasPreciseLocation() || hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            if (busy) locateAfterLoad = true else startLocationRequest()
        } else {
            showStatus(Label.PERMISSION_DENIED, appPermissionSettingsIntent())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildContent()
        refresh()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { store.read() } }
                .onSuccess { saved = it }
                .onFailure { showStatus(Label.READ_FAILED) }
            busy = false
            refresh()
            if (locateAfterLoad) {
                locateAfterLoad = false
                startLocationRequest()
            }
        }
    }

    override fun onStop() {
        val wasLocating = locationListener != null || locateAfterLoad
        locateAfterLoad = false
        stopLocationRequest()
        if (wasLocating) showStatus(Label.INTERRUPTED)
        super.onStop()
    }

    private fun requestLocation() {
        if (busy || permissionPending || locationListener != null) return
        if (hasPreciseLocation() || hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            startLocationRequest()
        } else {
            permissionPending = true
            showStatus(null)
            locationPermission.launch(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ))
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationRequest() {
        if (!canCaptureLocation() || locationListener != null) return
        val manager = locationManager ?: run {
            showStatus(Label.NO_PROVIDER)
            return
        }
        if (!manager.isLocationEnabled) {
            showStatus(Label.LOCATION_OFF, locationSettingsIntent())
            return
        }
        val precise = hasPreciseLocation()
        val providers = buildList {
            if (precise) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { manager.isProviderEnabled(it) }
        if (providers.isEmpty()) {
            showProviderProblem(precise)
            return
        }

        val registered = mutableListOf<String>()
        var sawInaccurateFix = false
        val listener = object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) {
                if (locationListener !== this || !canCaptureLocation() || location.elapsedRealtimeNanos <= 0) return
                val age = SystemClock.elapsedRealtime() - location.elapsedRealtimeNanos / 1_000_000L
                val accuracy = location.accuracy.takeIf { location.hasAccuracy() }
                val fix = ParkedBike.assessFix(
                    location.latitude, location.longitude, accuracy, age, System.currentTimeMillis(),
                )
                when (fix) {
                    is ParkedBike.Fix.Ready -> {
                        stopLocationRequest()
                        savePoint(fix.point)
                    }
                    ParkedBike.Fix.Inaccurate -> sawInaccurateFix = true
                    ParkedBike.Fix.Unusable -> Unit
                }
            }

            override fun onProviderDisabled(provider: String) {
                if (locationListener === this && registered.none { manager.isProviderEnabled(it) }) {
                    stopLocationRequest()
                    showProviderProblem(precise)
                }
            }
        }
        locationListener = listener
        for (provider in providers) {
            try {
                manager.requestLocationUpdates(provider, 1_000L, 0f, listener, Looper.getMainLooper())
                registered.add(provider)
            } catch (_: SecurityException) {
                stopLocationRequest()
                showStatus(Label.PERMISSION_DENIED, appPermissionSettingsIntent())
                return
            } catch (_: IllegalArgumentException) {
                // Provider changed between checking availability and registering.
            }
        }
        if (registered.isEmpty()) {
            stopLocationRequest()
            showProviderProblem(precise)
            return
        }
        val expires = Runnable {
            stopLocationRequest()
            when {
                !manager.isLocationEnabled || registered.none { manager.isProviderEnabled(it) } ->
                    showProviderProblem(precise)
                !precise -> showStatus(Label.PRECISE_NEEDED, appPermissionSettingsIntent())
                sawInaccurateFix -> showStatus(Label.INACCURATE)
                else -> showStatus(Label.NO_FIX)
            }
        }
        timeout = expires
        handler.postDelayed(expires, 25_000L)
        showStatus(Label.LOCATING)
    }

    private fun stopLocationRequest() {
        timeout?.let(handler::removeCallbacks)
        timeout = null
        val listener = locationListener ?: return
        locationListener = null
        runCatching { locationManager?.removeUpdates(listener) }
    }

    private fun showProviderProblem(precise: Boolean) {
        when {
            locationManager?.isLocationEnabled == false ->
                showStatus(Label.LOCATION_OFF, locationSettingsIntent())
            !precise ->
                showStatus(Label.PRECISE_NEEDED, appPermissionSettingsIntent())
            else ->
                showStatus(Label.NO_PROVIDER, locationSettingsIntent())
        }
    }

    private fun canCaptureLocation(): Boolean =
        !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun hasPreciseLocation(): Boolean = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun appPermissionSettingsIntent() = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null),
    )

    private fun locationSettingsIntent() = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)

    private fun savePoint(point: ParkedBike) {
        busy = true
        showStatus(null)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.save(point) } }
            busy = false
            if (result.isSuccess) {
                saved = point
                showStatus(Label.SAVED)
            } else {
                showStatus(Label.WRITE_FAILED)
            }
        }
    }

    private fun confirmDelete() {
        if (saved == null || busy) return
        AlertDialog.Builder(this)
            .setTitle(text(Label.DELETE))
            .setMessage(text(Label.DELETE_MESSAGE))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(text(Label.DELETE)) { _, _ ->
                busy = true
                showStatus(null)
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { store.clear() } }
                    busy = false
                    if (result.isSuccess) saved = null
                    showStatus(if (result.isSuccess) Label.DELETED else Label.DELETE_FAILED)
                }
            }.show()
    }

    private fun openMap(walking: Boolean) {
        val point = saved ?: return
        val coordinates = point.coordinates
        val link = if (walking) "google.navigation:q=$coordinates&mode=w" else "geo:$coordinates?q=$coordinates"
        if (open(Intent(Intent.ACTION_VIEW, Uri.parse(link)))) return
        if (!open(Intent(Intent.ACTION_VIEW, Uri.parse(mapUrl(point, walking))))) {
            showStatus(Label.MAPS_UNAVAILABLE)
        }
    }

    private fun mapUrl(point: ParkedBike, walking: Boolean): String {
        val coordinates = Uri.encode(point.coordinates)
        return if (walking) "https://www.google.com/maps/dir/?api=1&destination=$coordinates&travelmode=walking"
        else "https://www.google.com/maps/search/?api=1&query=$coordinates"
    }

    private fun sharePoint() {
        val point = saved ?: return
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text(Label.SHARE_MESSAGE, mapUrl(point, walking = false)))
        }
        if (!open(Intent.createChooser(share, text(Label.SHARE)))) {
            showStatus(Label.ACTION_UNAVAILABLE)
        }
    }

    private fun open(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun showStatus(message: Label?, action: Intent? = null) {
        statusText.text = message?.let { text(it) }.orEmpty()
        settingsAction = action
        refresh()
    }

    private fun refresh() {
        pointText.text = saved?.let {
            val time = Date(it.savedAtMillis)
            text(Label.SAVED_DETAILS, DateFormat.getMediumDateFormat(this).format(time),
                DateFormat.getTimeFormat(this).format(time), it.accuracyMeters.roundToInt())
        } ?: text(if (busy) Label.LOADING else Label.EMPTY)
        val isLocating = locationListener != null
        val actionsEnabled = !busy && !isLocating && !permissionPending
        saveButton.text = text(if (saved == null) Label.SAVE else Label.REPLACE)
        saveButton.isEnabled = actionsEnabled
        saveButton.alpha = if (actionsEnabled) 1f else 0.55f
        for (button in listOf(mapButton, walkButton, shareButton, deleteButton)) {
            button.visibility = if (saved == null) View.GONE else View.VISIBLE
            button.isEnabled = actionsEnabled
            button.alpha = if (actionsEnabled) 1f else 0.55f
        }
        progress.visibility = if (isLocating || busy) View.VISIBLE else View.GONE
        statusText.visibility = if (statusText.text.isEmpty()) View.GONE else View.VISIBLE
        settingsButton.visibility = if (settingsAction == null) View.GONE else View.VISIBLE
        settingsButton.text = text(if (settingsAction?.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            Label.APP_SETTINGS else Label.LOCATION_SETTINGS)
    }

    private fun buildContent() {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }
        val back = button(Label.BACK) { finish() }
        column.addView(back, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        column.addView(label(Label.TITLE, 30f, R.color.text_primary, bold = true), layout(18))
        column.addView(label(Label.DESCRIPTION, 15f, R.color.text_secondary), layout(8))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_liquid_glass)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        card.addView(label(Label.LAST, 18f, R.color.text_primary, bold = true))
        pointText = label(Label.LOADING, 15f, R.color.text_secondary)
        card.addView(pointText, layout(8))
        walkButton = button(Label.WALK) { openMap(walking = true) }
        mapButton = button(Label.MAP) { openMap(walking = false) }
        shareButton = button(Label.SHARE) { sharePoint() }
        deleteButton = button(Label.DELETE) { confirmDelete() }.apply {
            setTextColor(ContextCompat.getColor(this@ParkedBikeActivity, R.color.ruby_bright))
        }
        for (action in listOf(walkButton, mapButton, shareButton, deleteButton)) card.addView(action, layout(8))
        column.addView(card, layout(18))

        saveButton = button(Label.SAVE) { requestLocation() }.apply {
            backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this@ParkedBikeActivity, R.color.cyan_neon))
            setTextColor(ContextCompat.getColor(this@ParkedBikeActivity, R.color.bg_deep_dark))
            setTypeface(typeface, Typeface.BOLD)
        }
        saveButton.minimumHeight = dp(52)
        column.addView(saveButton, layout(16))
        progress = ProgressBar(this)
        column.addView(progress, LinearLayout.LayoutParams(dp(24), dp(24)).apply { topMargin = dp(12) })
        statusText = label(Label.LOADING, 14f, R.color.text_primary).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            text = ""
        }
        column.addView(statusText, layout(12))
        settingsButton = button(Label.LOCATION_SETTINGS) {
            settingsAction?.let {
                if (!open(it)) Toast.makeText(this, text(Label.ACTION_UNAVAILABLE), Toast.LENGTH_SHORT).show()
            }
        }
        column.addView(settingsButton, layout(8))

        setContentView(ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@ParkedBikeActivity, R.color.bg_deep_dark))
            isFillViewport = true
            addView(column)
        })
    }

    private fun button(title: Label, action: () -> Unit) = AppCompatButton(this).apply {
        text = this@ParkedBikeActivity.text(title)
        textSize = 15f
        isAllCaps = false
        setTextColor(ContextCompat.getColor(this@ParkedBikeActivity, R.color.text_primary))
        setBackgroundResource(R.drawable.btn_liquid_pill)
        minimumHeight = dp(48)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setOnClickListener { action() }
    }

    private fun label(title: Label, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = this@ParkedBikeActivity.text(title)
        textSize = size
        setTextColor(ContextCompat.getColor(this@ParkedBikeActivity, color))
        if (bold) {
            setTypeface(typeface, Typeface.BOLD)
            ViewCompat.setAccessibilityHeading(this, true)
        }
    }

    private fun layout(top: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun text(label: Label, vararg args: Any): String {
        val locale = resources.configuration.locales[0] ?: Locale.getDefault()
        val value = if (locale.language == "en") label.english else label.thai
        return if (args.isEmpty()) value else String.format(locale, value, *args)
    }

    private enum class Label(val thai: String, val english: String) {
        TITLE("จุดจอดรถ", "Parking spot"),
        DESCRIPTION("กดบันทึกเมื่อจอดแล้วเพื่อหาทางกลับ จุดจอดเก็บไว้ในเครื่องนี้", "Save your location after parking to find your way back. Your spot is stored on this device."),
        BACK("‹ กลับ", "‹ Back"),
        LAST("จุดจอดล่าสุด", "Last parking spot"),
        LOADING("กำลังอ่านจุดจอด…", "Loading parking spot…"),
        EMPTY("ยังไม่มีจุดจอดที่บันทึกไว้", "No parking spot saved yet"),
        SAVED_DETAILS("%1\$s เวลา %2\$s · คลาดเคลื่อนประมาณ %3\$d ม.", "%1\$s at %2\$s · about %3\$d m accuracy"),
        SAVE("บันทึกตำแหน่งปัจจุบัน", "Save current location"),
        REPLACE("บันทึกจุดจอดใหม่", "Save a new parking spot"),
        LOCATING("กำลังหาตำแหน่ง…", "Finding your location…"),
        INTERRUPTED("หยุดค้นหาตำแหน่งแล้ว ลองใหม่เมื่อพร้อม", "Location search stopped. Try again when ready."),
        PERMISSION_DENIED("อนุญาตตำแหน่งขณะใช้แอปเพื่อบันทึกจุดจอด", "Allow location while using the app to save your parking spot."),
        PRECISE_NEEDED("หาตำแหน่งจุดจอดไม่ได้ ลองเปิดตำแหน่งที่แม่นยำแล้วบันทึกอีกครั้ง", "Could not find your parking spot. Turn on precise location and try again."),
        LOCATION_OFF("เปิดบริการตำแหน่งบนโทรศัพท์แล้วลองอีกครั้ง", "Turn on location on your phone and try again."),
        NO_PROVIDER("ใช้บริการหาตำแหน่งไม่ได้ในขณะนี้", "Location is currently unavailable."),
        INACCURATE("ตำแหน่งที่ได้ยังไม่แม่นพอ ลองใหม่ในที่โล่ง", "Location accuracy is too low. Try again in an open area."),
        NO_FIX("หาตำแหน่งไม่ทัน ลองใหม่ในที่โล่ง", "Could not find your location in time. Try again in an open area."),
        SAVED("บันทึกจุดจอดแล้ว", "Parking spot saved."),
        READ_FAILED("อ่านจุดจอดที่บันทึกไว้ไม่ได้", "Could not load your saved parking spot."),
        WRITE_FAILED("บันทึกจุดจอดไม่ได้ ลองอีกครั้ง", "Could not save your parking spot. Try again."),
        DELETE_FAILED("ลบจุดจอดไม่ได้ ลองอีกครั้ง", "Could not delete your parking spot. Try again."),
        DELETED("ลบจุดจอดแล้ว", "Parking spot deleted."),
        MAP("เปิดจุดจอดในแผนที่", "Open parking spot on map"),
        WALK("เส้นทางเดินกลับ", "Walking directions"),
        SHARE("แชร์จุดจอด", "Share parking spot"),
        SHARE_MESSAGE("จุดจอดรถของฉัน: %1\$s", "My parking spot: %1\$s"),
        DELETE("ลบจุดจอด", "Delete parking spot"),
        DELETE_MESSAGE("ลบตำแหน่งที่บันทึกไว้ออกจากเครื่องนี้หรือไม่", "Delete the saved parking location from this device?"),
        APP_SETTINGS("ตั้งค่าสิทธิ์ของแอป", "App permission settings"),
        LOCATION_SETTINGS("ตั้งค่าตำแหน่งโทรศัพท์", "Phone location settings"),
        ACTION_UNAVAILABLE("เปิดรายการนี้ไม่ได้", "This action is unavailable."),
        MAPS_UNAVAILABLE("ไม่พบแอปแผนที่บนมือถือ", "No maps app found on this phone."),
    }
}
