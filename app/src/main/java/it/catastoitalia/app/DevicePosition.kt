package it.catastoitalia.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.core.content.ContextCompat
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.GpsFix

internal enum class DeviceGpsStatus { SEARCHING, PRECISE_PERMISSION_REQUIRED, DISABLED, UNAVAILABLE }

internal class DevicePosition(
    context: Context,
    private val onFix: (GpsFix) -> Unit,
    private val onGpsStatus: (DeviceGpsStatus) -> Unit,
    private val onCompassUnavailable: () -> Unit,
    private val onHeading: (Double) -> Unit,
    private val displayRotation: () -> Int,
) : LocationListener, SensorEventListener {
    private val location = context.getSystemService(LocationManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val application = context.applicationContext
    private var declination = 0.0
    private var declinationUpdatedAt = -60_000L
    private var tracking = false
    private var requestedAtMillis = 0L
    private var compassEnabled = false
    private val matrix = FloatArray(9)
    private val screenMatrix = FloatArray(9)
    private val angles = FloatArray(3)

    @SuppressLint("MissingPermission")
    fun start() {
        if (tracking) return
        if (ContextCompat.checkSelfPermission(application, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            onGpsStatus(DeviceGpsStatus.PRECISE_PERMISSION_REQUIRED)
            return
        }
        try {
            val provider = LocationManager.GPS_PROVIDER
            val enabled = location.isProviderEnabled(provider)
            requestedAtMillis = SystemClock.elapsedRealtime()
            location.requestLocationUpdates(provider, 1_000L, 0f, this, Looper.getMainLooper())
            tracking = true
            onGpsStatus(if (enabled) DeviceGpsStatus.SEARCHING else DeviceGpsStatus.DISABLED)
        } catch (_: SecurityException) {
            onGpsStatus(DeviceGpsStatus.PRECISE_PERMISSION_REQUIRED)
        } catch (_: IllegalArgumentException) {
            onGpsStatus(DeviceGpsStatus.UNAVAILABLE)
        }
    }

    fun stop() {
        if (!tracking) return
        tracking = false
        location.removeUpdates(this)
    }

    fun setCompass(enabled: Boolean) {
        sensors.unregisterListener(this)
        compassEnabled = false
        if (!enabled) return
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (sensor == null) {
            onCompassUnavailable()
            return
        }
        compassEnabled = sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
        if (!compassEnabled) onCompassUnavailable()
    }

    override fun onLocationChanged(value: Location) {
        if (!tracking || !value.hasAccuracy() || !value.accuracy.isFinite() || value.accuracy <= 0f ||
            value.longitude !in -180.0..180.0 || value.latitude !in -90.0..90.0 || value.elapsedRealtimeNanos < 0L
        ) return
        val now = SystemClock.elapsedRealtime()
        val fix = GpsFix(Coordinate(value.longitude, value.latitude), value.accuracy.toDouble(), value.elapsedRealtimeNanos / 1_000_000L)
        if (fix.elapsedMillis < requestedAtMillis || !fix.isFreshAt(now)) return
        if (compassEnabled && now - declinationUpdatedAt >= 60_000L) {
            val altitude = value.altitude.toFloat().takeIf { value.hasAltitude() && it.isFinite() } ?: 0f
            val estimate = GeomagneticField(value.latitude.toFloat(), value.longitude.toFloat(), altitude,
                value.time).declination.toDouble()
            if (estimate.isFinite()) declination = estimate
            declinationUpdatedAt = now
        }
        onFix(fix)
    }

    override fun onProviderEnabled(provider: String) {
        if (tracking && provider == LocationManager.GPS_PROVIDER) {
            requestedAtMillis = SystemClock.elapsedRealtime()
            onGpsStatus(DeviceGpsStatus.SEARCHING)
        }
    }

    override fun onProviderDisabled(provider: String) {
        if (tracking && provider == LocationManager.GPS_PROVIDER) onGpsStatus(DeviceGpsStatus.DISABLED)
    }
    @Deprecated("Deprecated in Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        if (!compassEnabled) return
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        val (x, y) = when (displayRotation()) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        if (!SensorManager.remapCoordinateSystem(matrix, x, y, screenMatrix)) return
        SensorManager.getOrientation(screenMatrix, angles)
        onHeading((Math.toDegrees(angles[0].toDouble()) + declination + 360) % 360)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
