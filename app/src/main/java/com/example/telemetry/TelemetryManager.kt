package com.example.telemetry

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Looper
import com.example.data.model.TelemetryData
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.update
import kotlin.math.sqrt

class TelemetryManager(private val context: Context) : SensorEventListener {

    private val _telemetryState = MutableStateFlow(TelemetryData())
    val telemetryState: StateFlow<TelemetryData> = _telemetryState.asStateFlow()

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetometer = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    private val fusedLocationClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context)

    private var gravityValues = FloatArray(3)
    private var geomagneticValues = FloatArray(3)
    private var hasGravity = false
    private var hasGeomagnetic = false

    // Thread-confined formatters support API 24 without sharing mutable date state.
    private val isoDateFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }
    private val lastAudioUpdateMs = AtomicLong(0)

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            updateLocation(location)
        }
    }

    private var isTracking = false

    @SuppressLint("MissingPermission")
    fun startTracking() {
        if (isTracking) return
        isTracking = true
        _telemetryState.value = TelemetryData(accelerometerAvailable=accelerometer!=null, compassAvailable=accelerometer!=null && magnetometer!=null)

        // Register sensors
        accelerometer?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        magnetometer?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }

        // Request Location updates
        try {
            val locationRequest = LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY,
                1000L
            ).setMinUpdateIntervalMillis(500L).build()

            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )

            // Also request last known location immediately
            fusedLocationClient.lastLocation.addOnSuccessListener { loc: Location? ->
                loc?.let { updateLocation(it) }
            }
        } catch (_: Exception) {
            // Permission might be pending or restricted
        }
    }

    fun stopTracking() {
        if (!isTracking) return
        isTracking = false
        try {
            sensorManager?.unregisterListener(this)
            fusedLocationClient.removeLocationUpdates(locationCallback)
        } catch (_: Exception) { }
    }

    fun updateAudioLevel(amplitudeDb: Float, normalized: Float) {
        // UI telemetry needs ten updates per second; encoded audio retains every sample.
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val previous = lastAudioUpdateMs.get()
        if (elapsed - previous < 100 || !lastAudioUpdateMs.compareAndSet(previous, elapsed)) return
        val now = System.currentTimeMillis()
        _telemetryState.update { current -> current.copy(
            timestampIso = isoDateFormat.get()!!.format(Date(now)),
            timestampMs = now,
            audioAmplitudeDb = amplitudeDb,
            audioNormalizedLevel = normalized.coerceIn(0f, 1f)
        ) }
    }

    private fun updateLocation(location: Location) {
        if (!isTracking) return
        val age=android.os.SystemClock.elapsedRealtimeNanos()-location.elapsedRealtimeNanos
        if(age<0 || age>30_000_000_000L) return
        val now = System.currentTimeMillis()
        _telemetryState.update { current -> current.copy(
            timestampIso = isoDateFormat.get()!!.format(Date(now)),
            timestampMs = now,
            locationElapsedMs = location.elapsedRealtimeNanos / 1_000_000,
            locationProvider = location.provider ?: "unknown",
            locationMock = location.isFromMockProvider,
            latitude = location.latitude,
            longitude = location.longitude,
            altitudeMeters = location.altitude,
            accuracyMeters = location.accuracy,
            speedKmh = location.speed * 3.6f
        ) }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, gravityValues, 0, 3)
                hasGravity = true
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                val gForce = sqrt((ax * ax + ay * ay + az * az).toDouble()).toFloat() / 9.80665f

                val now = System.currentTimeMillis()
                _telemetryState.update { current -> current.copy(
                    timestampIso = isoDateFormat.get()!!.format(Date(now)),
                    timestampMs = now,
                    accelX = ax,
                    accelY = ay,
                    accelZ = az,
                    motionIntensityG = gForce
                ) }
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, geomagneticValues, 0, 3)
                hasGeomagnetic = true
            }
        }

        if (hasGravity && hasGeomagnetic) {
            val r = FloatArray(9)
            val i = FloatArray(9)
            if (SensorManager.getRotationMatrix(r, i, gravityValues, geomagneticValues)) {
                val orientation = FloatArray(3)
                SensorManager.getOrientation(r, orientation)
                val azimuthInDegrees = (Math.toDegrees(orientation[0].toDouble()) + 360) % 360
                val heading = azimuthInDegrees.toFloat()
                val cardinal = getCardinalDirection(heading)

                _telemetryState.update { current -> current.copy(
                    compassDegrees = heading,
                    compassDirection = cardinal
                ) }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun getCardinalDirection(degrees: Float): String {
        val directions = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val index = ((degrees + 22.5f) / 45).toInt() % 8
        return directions[index]
    }
}
