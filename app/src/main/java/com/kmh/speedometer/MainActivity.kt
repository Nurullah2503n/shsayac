package com.kmh.speedometer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.kmh.speedometer.databinding.ActivityMainBinding
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Polyline
import java.util.Locale

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var locationManager: LocationManager

    private var isTracking = false
    private var lastLocation: Location? = null
    private var totalDistanceMeters = 0.0
    private var maxSpeedKmh = 0f
    private var speedLimitKmh = 90f
    private var lastAlertTime = 0L

    private var elapsedMillis = 0L
    private var lastTickTime = 0L
    private val timerHandler = Handler(Looper.getMainLooper())

    private val routePoints = mutableListOf<GeoPoint>()
    private lateinit var routePolyline: Polyline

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

        // Configure osmdroid user agent
        Configuration.getInstance().userAgentValue = packageName

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        setupMap()
        updateSpeedLimitUI()

        binding.btnSetLimit.setOnClickListener {
            showSpeedLimitDialog()
        }

        binding.btnToggle.setOnClickListener {
            if (isTracking) {
                pauseTracking()
            } else {
                checkPermissionsAndStart()
            }
        }

        binding.btnReset.setOnClickListener {
            resetTrip()
        }
    }

    private fun setupMap() {
        binding.routeMapView.setTileSource(TileSourceFactory.MAPNIK)
        binding.routeMapView.setMultiTouchControls(true)
        binding.routeMapView.controller.setZoom(16.0)

        // Default center (Kocaeli) until first GPS fix arrives
        val defaultPoint = GeoPoint(40.7654, 29.9408)
        binding.routeMapView.controller.setCenter(defaultPoint)

        routePolyline = Polyline().apply {
            outlinePaint.color = Color.parseColor("#00F5D4")
            outlinePaint.strokeWidth = 10f
        }
        binding.routeMapView.overlays.add(routePolyline)
    }

    private fun showSpeedLimitDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(speedLimitKmh.toInt().toString())
            setSelection(text.length)
        }

        AlertDialog.Builder(this)
            .setTitle("Hız Limitini Ayarla (KM/S)")
            .setMessage("Bu hızın üzerine çıkıldığında uyarı verilir.")
            .setView(input)
            .setPositiveButton("Kaydet") { _, _ ->
                val entered = input.text.toString().toFloatOrNull()
                if (entered != null && entered > 0f) {
                    speedLimitKmh = entered.coerceIn(10f, 300f)
                    updateSpeedLimitUI()
                } else {
                    Toast.makeText(this, "Geçerli bir hız değeri girin.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun updateSpeedLimitUI() {
        binding.tvSpeedLimit.text = String.format(Locale.US, "%d km/s", speedLimitKmh.toInt())
    }

    private fun triggerOverSpeedAlert(currentSpeed: Float) {
        val over = currentSpeed > speedLimitKmh && speedLimitKmh > 0f
        binding.tvLimitAlert.visibility = if (over) View.VISIBLE else View.GONE

        if (over) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastAlertTime > 3000L) {
                lastAlertTime = now
                vibrateAlert()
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
        binding.routeMapView.invalidate()

        binding.speedometerView.setSpeed(0f, overLimit = false)
        binding.tvGpsStatus.text = getString(R.string.gps_waiting)
        updateStatsUI()
    }

    override fun onLocationChanged(location: Location) {
        if (!isTracking) return

        binding.tvGpsStatus.text = getString(R.string.gps_active)

        val rawSpeedKmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
        val filteredSpeedKmh = if (rawSpeedKmh < 1.2f) 0f else rawSpeedKmh
        val isOver = filteredSpeedKmh > speedLimitKmh

        binding.speedometerView.setSpeed(filteredSpeedKmh, overLimit = isOver)
        triggerOverSpeedAlert(filteredSpeedKmh)

        if (filteredSpeedKmh > maxSpeedKmh) {
            maxSpeedKmh = filteredSpeedKmh
        }

        // Update route on map
        val currentPoint = GeoPoint(location.latitude, location.longitude)
        routePoints.add(currentPoint)
        routePolyline.setPoints(routePoints)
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
    }
}
