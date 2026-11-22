package com.example.data.model

data class TelemetryData(
    val locationElapsedMs: Long = 0,
    val locationProvider: String = "unavailable",
    val locationMock: Boolean = false,
    val accelerometerAvailable: Boolean = false,
    val compassAvailable: Boolean = false,
    val timestampIso: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitudeMeters: Double = 0.0,
    val accuracyMeters: Float = 0f,
    val speedKmh: Float = 0f,
    val compassDegrees: Float = 0f,
    val compassDirection: String = "N",
    val accelX: Float = 0f,
    val accelY: Float = 0f,
    val accelZ: Float = 9.8f,
    val motionIntensityG: Float = 1.0f,
    val audioAmplitudeDb: Float = -60f,
    val audioNormalizedLevel: Float = 0f // 0f..1f for VU meter
) {
    fun forEvidence(): TelemetryData {
        val age=android.os.SystemClock.elapsedRealtime()-locationElapsedMs
        return if(locationElapsedMs<=0 || age !in 0..30_000) copy(latitude=0.0,longitude=0.0,altitudeMeters=0.0,locationElapsedMs=0,locationProvider="unavailable",accuracyMeters=0f) else this
    }
    fun locationDescription(): String {
        val age = android.os.SystemClock.elapsedRealtime() - locationElapsedMs
        return if(locationElapsedMs <= 0 || age !in 0..30_000) "Location unavailable or stale"
        else "Lat: $latitude, Lon: $longitude; accuracy=${accuracyMeters}m; fixAge=${age}ms; provider=$locationProvider; mock=$locationMock"
    }
}
