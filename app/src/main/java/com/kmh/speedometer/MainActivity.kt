package com.kmh.speedometer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.kmh.speedometer.databinding.ActivityMainBinding
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class MainActivity : AppCompatActivity(), LocationListener, TextToSpeech.OnInitListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var locationManager: LocationManager
    private var tts: TextToSpeech? = null
    private var isTtsReady = false

    private var isTracking = false
    private var lastLocation: Location? = null
    private var totalDistanceMeters = 0.0
    private var maxSpeedKmh = 0f
    private var speedLimitKmh = 90f
    private var voiceAlertEnabled = true
    private var lastAlertTime = 0L

    private var elapsedMillis = 0L
    private var lastTickTime = 0L
    private val timerHandler = Handler(Looper.getMainLooper())

    private val routePoints = mutableListOf<GeoPoint>()
    private lateinit var routePolyline: Polyline
    private var startMarker: Marker? = null
    private var currentMarker: Marker? = null

    private val prefs by lazy {
        getSharedPreferences("kmh_speedometer_prefs", Context.MODE_PRIVATE)
    }

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                val now = SystemClock.elapsedRealtime()
                elapsedMillis += (now - lastTickTime)
                lastTickTime = now
                updateStatsUI()
                timerHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fineGranted || coarseGranted) {
            startTracking()
        } else {
            Toast.makeText(
                this,
                "Hız ölçümü ve harita için konum izni gereklidir.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Configuration.getInstance().userAgentValue = packageName

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        tts = TextToSpeech(this, this)

        speedLimitKmh = prefs.getFloat("speed_limit_kmh", 90f)
        voiceAlertEnabled = prefs.getBoolean("voice_alert_enabled", true)

        setupMap()
        updateSpeedLimitUI()

        binding.btnHistory.setOnClickListener {
            showTripHistoryDialog()
        }

        binding.btnExportGpx.setOnClickListener {
            exportRouteToGpx()
        }

        binding.btnSetLimit.setOnClickListener {
            showSpeedLimitDialog()
        }

        binding.btnCenterMap.setOnClickListener {
            centerMapOnCurrentLocation()
        }

        binding.btnToggle.setOnClickListener {
            if (isTracking) {
                pauseTracking()
            } else {
                checkPermissionsAndStart()
            }
        }

        binding.btnReset.setOnClickListener {
            saveCurrentTripIfMeaningful()
            resetTrip()
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale("tr", "TR"))
            isTtsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
            if (!isTtsReady) {
                tts?.setLanguage(Locale.getDefault())
                isTtsReady = true
            }
        }
    }

    private fun createDotDrawable(colorHex: String, sizePx: Int): ShapeDrawable {
        return ShapeDrawable(OvalShape()).apply {
            intrinsicWidth = sizePx
            intrinsicHeight = sizePx
            paint.color = Color.parseColor(colorHex)
            paint.style = android.graphics.Paint.Style.FILL
        }
    }

    private fun setupMap() {
        binding.routeMapView.setTileSource(TileSourceFactory.MAPNIK)
        binding.routeMapView.setMultiTouchControls(true)
        binding.routeMapView.controller.setZoom(16.0)

        val defaultPoint = GeoPoint(40.7654, 29.9408)
        binding.routeMapView.controller.setCenter(defaultPoint)

        routePolyline = Polyline().apply {
            outlinePaint.color = Color.parseColor("#00F5D4")
            outlinePaint.strokeWidth = 10f
        }
        binding.routeMapView.overlays.add(routePolyline)

        startMarker = Marker(binding.routeMapView).apply {
            title = "Başlangıç"
            icon = createDotDrawable("#22C55E", 28)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        }

        currentMarker = Marker(binding.routeMapView).apply {
            title = "Güncel Konum"
            icon = createDotDrawable("#FF5400", 34)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        }
    }

    private fun centerMapOnCurrentLocation() {
        val target = routePoints.lastOrNull() ?: GeoPoint(40.7654, 29.9408)
        binding.routeMapView.controller.animateTo(target)
        binding.routeMapView.controller.setZoom(16.5)
    }

    private fun saveCurrentTripIfMeaningful() {
        val distanceKm = totalDistanceMeters / 1000.0
        if (distanceKm < 0.01 && elapsedMillis < 5000L) return

        val hours = elapsedMillis / 3_600_000.0
        val avgSpeed = if (hours > 0.0005) (distanceKm / hours).toInt() else 0
        val totalSeconds = elapsedMillis / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        val durationStr = String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        val dateStr = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date())

        val entry = JSONObject().apply {
            put("date", dateStr)
            put("distanceKm", String.format(Locale.US, "%.2f", distanceKm))
            put("maxSpeed", maxSpeedKmh.toInt())
            put("avgSpeed", avgSpeed)
            put("duration", durationStr)
        }

        val existingArray = try {
            JSONArray(prefs.getString("trip_history_json", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

        val updatedArray = JSONArray()
        updatedArray.put(entry)
        for (i in 0 until minOf(existingArray.length(), 29)) {
            updatedArray.put(existingArray.get(i))
        }

        prefs.edit().putString("trip_history_json", updatedArray.toString()).apply()
    }

    private fun showTripHistoryDialog() {
        val array = try {
            JSONArray(prefs.getString("trip_history_json", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

        if (array.length() == 0) {
            AlertDialog.Builder(this)
                .setTitle("Yolculuk Geçmişi")
                .setMessage("Henüz kaydedilmiş bir yolculuk bulunmuyor. Bir yolculuk tamamlayıp SIFIRLA dediğinde kayıt buraya eklenir.")
                .setPositiveButton("Tamam", null)
                .show()
            return
        }

        val lines = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            lines.add(
                "${item.optString("date")} • ${item.optString("distanceKm")} km • " +
                    "Maks: ${item.optInt("maxSpeed")} km/s • Ort: ${item.optInt("avgSpeed")} km/s • " +
                    "Süre: ${item.optString("duration")}"
            )
        }

        AlertDialog.Builder(this)
            .setTitle("Yolculuk Geçmişi (${array.length()})")
            .setItems(lines.toTypedArray()) { _, _ -> }
            .setPositiveButton("Kapat", null)
            .setNeutralButton("Geçmişi Temizle") { _, _ ->
                prefs.edit().remove("trip_history_json").apply()
                Toast.makeText(this, "Yolculuk geçmişi temizlendi.", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun exportRouteToGpx() {
        if (routePoints.size < 2) {
            Toast.makeText(
                this,
                "GPX dışa aktarmak için en az 2 rota noktası gereklidir.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val nowIso = isoFormat.format(Date())

        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"Kilometre Sayaci\">\n")
        sb.append("  <trk>\n")
        sb.append("    <name>Rota Kaydi $nowIso</name>\n")
        sb.append("    <trkseg>\n")
        for (pt in routePoints) {
            sb.append("      <trkpt lat=\"\${pt.latitude}\" lon=\"\${pt.longitude}\">\n")
            sb.append("        <time>$nowIso</time>\n")
            sb.append("      </trkpt>\n")
        }
        sb.append("    </trkseg>\n")
        sb.append("  </trk>\n")
        sb.append("</gpx>\n")

        try {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val outDir = File(downloadsDir, "KmhSpeedometer")
            if (!outDir.exists()) outDir.mkdirs()

            val fileName = "rota_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.gpx"
            val outFile = File(outDir, fileName)
            outFile.writeText(sb.toString(), Charsets.UTF_8)

            Toast.makeText(
                this,
                "GPX kaydedildi: Downloads/KmhSpeedometer/$fileName",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Toast.makeText(this, "GPX kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showSpeedLimitDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (18 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }

        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(speedLimitKmh.toInt().toString())
            setSelection(text.length)
        }

        val cbVoice = CheckBox(this).apply {
            text = "Sesli hız limiti uyarısı aktif"
            isChecked = voiceAlertEnabled
            val topPad = (10 * resources.displayMetrics.density).toInt()
            setPadding(0, topPad, 0, 0)
        }

        container.addView(input)
        container.addView(cbVoice)

        AlertDialog.Builder(this)
            .setTitle("Hız Limiti ve Uyarı Ayarı")
            .setMessage("Belirlenen KM/S hızı aşıldığında uyarı verilir.")
            .setView(container)
            .setPositiveButton("Kaydet") { _, _ ->
                val entered = input.text.toString().toFloatOrNull()
                if (entered != null && entered > 0f) {
                    speedLimitKmh = entered.coerceIn(10f, 300f)
                    voiceAlertEnabled = cbVoice.isChecked
                    prefs.edit()
                        .putFloat("speed_limit_kmh", speedLimitKmh)
                        .putBoolean("voice_alert_enabled", voiceAlertEnabled)
                        .apply()
                    updateSpeedLimitUI()
                } else {
                    Toast.makeText(this, "Geçerli bir hız değeri girin.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun updateSpeedLimitUI() {
        val voiceTag = if (voiceAlertEnabled) "Ses Açık" else "Ses Kapalı"
        binding.tvSpeedLimit.text = String.format(
            Locale.US,
            "%d km/s • %s",
            speedLimitKmh.toInt(),
            voiceTag
        )
    }

    private fun triggerOverSpeedAlert(currentSpeed: Float) {
        val over = currentSpeed > speedLimitKmh && speedLimitKmh > 0f
        binding.tvLimitAlert.visibility = if (over) View.VISIBLE else View.GONE

        if (over) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastAlertTime > 4500L) {
                lastAlertTime = now
                vibrateAlert()
                if (voiceAlertEnabled && isTtsReady) {
                    tts?.speak(
                        getString(R.string.voice_alert_msg),
                        TextToSpeech.QUEUE_FLUSH,
                        null,
                        "speed_limit_alert_id"
                    )
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrateAlert() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vibratorManager.defaultVibrator.vibrate(
                    VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(
                        VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                } else {
                    vibrator.vibrate(250)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun checkPermissionsAndStart() {
        val hasFine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (hasFine) {
            startTracking()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startTracking() {
        val isGpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        if (!isGpsEnabled) {
            binding.tvGpsStatus.text = getString(R.string.gps_disabled)
            Toast.makeText(this, getString(R.string.gps_disabled), Toast.LENGTH_SHORT).show()
            return
        }

        isTracking = true
        lastTickTime = SystemClock.elapsedRealtime()
        timerHandler.post(timerRunnable)

        binding.btnToggle.text = getString(R.string.btn_pause)
        binding.tvGpsStatus.text = getString(R.string.gps_waiting)

        locationManager.requestLocationUpdates(
            LocationManager.GPS_PROVIDER,
            500L,
            0f,
            this
        )
    }

    private fun pauseTracking() {
        isTracking = false
        timerHandler.removeCallbacks(timerRunnable)
        locationManager.removeUpdates(this)
        lastLocation = null

        binding.btnToggle.text = getString(R.string.btn_start)
        binding.tvLimitAlert.visibility = View.GONE
        binding.speedometerView.setSpeed(0f, overLimit = false)
    }

    private fun resetTrip() {
        pauseTracking()
        totalDistanceMeters = 0.0
        maxSpeedKmh = 0f
        elapsedMillis = 0L
        lastLocation = null
        routePoints.clear()
        routePolyline.setPoints(emptyList())
        binding.routeMapView.overlays.remove(startMarker)
        binding.routeMapView.overlays.remove(currentMarker)
        binding.routeMapView.invalidate()

        binding.speedometerView.setSpeed(0f, overLimit = false)
        binding.tvGpsStatus.text = getString(R.string.gps_waiting)
        updateStatsUI()
    }

    override fun onLocationChanged(location: Location) {
        if (!isTracking) return

        val accuracyMeters = if (location.hasAccuracy()) location.accuracy.toInt() else 0
        val altitudeMeters = if (location.hasAltitude()) location.altitude.toInt() else 0
        binding.tvGpsStatus.text = getString(R.string.gps_active, accuracyMeters, altitudeMeters)

        val rawSpeedKmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
        val filteredSpeedKmh = if (rawSpeedKmh < 1.2f) 0f else rawSpeedKmh
        val isOver = filteredSpeedKmh > speedLimitKmh

        binding.speedometerView.setSpeed(filteredSpeedKmh, overLimit = isOver)
        triggerOverSpeedAlert(filteredSpeedKmh)

        if (filteredSpeedKmh > maxSpeedKmh) {
            maxSpeedKmh = filteredSpeedKmh
        }

        val currentPoint = GeoPoint(location.latitude, location.longitude)
        if (routePoints.isEmpty()) {
            startMarker?.position = currentPoint
            if (!binding.routeMapView.overlays.contains(startMarker)) {
                binding.routeMapView.overlays.add(startMarker)
            }
        }

        routePoints.add(currentPoint)
        routePolyline.setPoints(routePoints)

        currentMarker?.position = currentPoint
        if (!binding.routeMapView.overlays.contains(currentMarker)) {
            binding.routeMapView.overlays.add(currentMarker)
        }

        binding.routeMapView.controller.animateTo(currentPoint)
        binding.routeMapView.invalidate()

        lastLocation?.let { prev ->
            if (location.accuracy <= 25f) {
                val delta = prev.distanceTo(location)
                if (delta > 1.0f && filteredSpeedKmh > 0f) {
                    totalDistanceMeters += delta
                }
            }
        }
        lastLocation = location
        updateStatsUI()
    }

    private fun updateStatsUI() {
        val distanceKm = totalDistanceMeters / 1000.0
        binding.tvDistance.text = String.format(Locale.US, "%.2f", distanceKm)
        binding.tvMaxSpeed.text = String.format(Locale.US, "%d km/s", maxSpeedKmh.toInt())

        val hours = elapsedMillis / 3_600_000.0
        val avgSpeed = if (hours > 0.0005) (distanceKm / hours).toInt() else 0
        binding.tvAvgSpeed.text = String.format(Locale.US, "%d km/s", avgSpeed)

        val totalSeconds = elapsedMillis / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        binding.tvDuration.text = String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    override fun onResume() {
        super.onResume()
        binding.routeMapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        binding.routeMapView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        timerHandler.removeCallbacks(timerRunnable)
        locationManager.removeUpdates(this)
        tts?.stop()
        tts?.shutdown()
    }
}
