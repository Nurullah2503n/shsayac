package com.kmh.speedometer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.kmh.speedometer.databinding.ActivityMainBinding
import java.util.Locale

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var locationManager: LocationManager

    private var isTracking = false
    private var lastLocation: Location? = null
    private var totalDistanceMeters = 0.0
    private var maxSpeedKmh = 0f

    private var elapsedMillis = 0L
    private var lastTickTime = 0L
    private val timerHandler = Handler(Looper.getMainLooper())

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
                "Hız ölçümü için konum izni gereklidir.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Keep screen awake while driving
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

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
        binding.speedometerView.setSpeed(0f)
    }

    private fun resetTrip() {
        pauseTracking()
        totalDistanceMeters = 0.0
        maxSpeedKmh = 0f
        elapsedMillis = 0L
        lastLocation = null

        binding.speedometerView.setSpeed(0f)
        binding.tvGpsStatus.text = getString(R.string.gps_waiting)
        updateStatsUI()
    }

    override fun onLocationChanged(location: Location) {
        if (!isTracking) return

        binding.tvGpsStatus.text = getString(R.string.gps_active)

        // Filter noisy GPS jumps when stationary
        val rawSpeedKmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
        val filteredSpeedKmh = if (rawSpeedKmh < 1.2f) 0f else rawSpeedKmh

        binding.speedometerView.setSpeed(filteredSpeedKmh)

        if (filteredSpeedKmh > maxSpeedKmh) {
            maxSpeedKmh = filteredSpeedKmh
        }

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

    override fun onDestroy() {
        super.onDestroy()
        timerHandler.removeCallbacks(timerRunnable)
        locationManager.removeUpdates(this)
    }
}
