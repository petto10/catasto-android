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
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.core.content.ContextCompat
import it.catastoitalia.app.ui.GnssAvailability
import it.catastoitalia.app.ui.GnssSnapshot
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
    private val onGnssStatus: (GnssSnapshot) -> Unit = {},
) : LocationListener, SensorEventListener {
    private val location = context.getSystemService(LocationManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val application = context.applicationContext
    private var declination = 0.0
    private var declinationUpdatedAt = -60_000L
    private var tracking = false
    private var providerEnabled = false
    private var statusRegistered = false
    private var requestedAtMillis = 0L
    private var compassEnabled = false
    private val matrix = FloatArray(9)
    private val screenMatrix = FloatArray(9)
    private val angles = FloatArray(3)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val gnssStatus = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            if (!tracking || !providerEnabled) return
            onGnssStatus(summarizeGnss(List(status.satelliteCount) { index ->
                SatelliteReading(
                    status.getConstellationType(index), status.getSvid(index), status.usedInFix(index),
                    if (status.hasCarrierFrequencyHz(index)) status.getCarrierFrequencyHz(index).toDouble() else null,
                )
            }))
        }

        override fun onStopped() {
            if (tracking && providerEnabled) onGnssStatus(GnssSnapshot(GnssAvailability.WAITING_FOR_STATUS))
        }
    }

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
            if (provider !in location.allProviders) {
                onGpsStatus(DeviceGpsStatus.UNAVAILABLE)
                onGnssStatus(GnssSnapshot(GnssAvailability.UNAVAILABLE))
                return
            }
            providerEnabled = location.isProviderEnabled(provider)
            requestedAtMillis = SystemClock.elapsedRealtime()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val request = LocationRequest.Builder(1_000L)
                    .setMinUpdateIntervalMillis(1_000L)
                    .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).build()
                location.requestLocationUpdates(provider, request, application.mainExecutor, this)
            } else {
                location.requestLocationUpdates(provider, 1_000L, 0f, this, Looper.getMainLooper())
            }
            tracking = true
            onGpsStatus(if (providerEnabled) DeviceGpsStatus.SEARCHING else DeviceGpsStatus.DISABLED)
            registerStatus()
        } catch (_: SecurityException) {
            onGpsStatus(DeviceGpsStatus.PRECISE_PERMISSION_REQUIRED)
        } catch (_: IllegalArgumentException) {
            onGpsStatus(DeviceGpsStatus.UNAVAILABLE)
        }
    }

    fun stop() {
        if (!tracking) return
        tracking = false
        providerEnabled = false
        if (statusRegistered) location.unregisterGnssStatusCallback(gnssStatus)
        statusRegistered = false
        location.removeUpdates(this)
        onGnssStatus(GnssSnapshot())
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun registerStatus() {
        statusRegistered = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                location.registerGnssStatusCallback(application.mainExecutor, gnssStatus)
            } else location.registerGnssStatusCallback(gnssStatus, mainHandler)
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        }
        postStatusAvailability()
    }

    private fun postStatusAvailability() = onGnssStatus(GnssSnapshot(
        if (providerEnabled && statusRegistered) GnssAvailability.WAITING_FOR_STATUS else GnssAvailability.UNAVAILABLE,
    ))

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
        if (!tracking || !providerEnabled || value.provider != LocationManager.GPS_PROVIDER ||
            !value.hasAccuracy() || !value.accuracy.isFinite() || value.accuracy <= 0f ||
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
            providerEnabled = true
            requestedAtMillis = SystemClock.elapsedRealtime()
            onGpsStatus(DeviceGpsStatus.SEARCHING)
            postStatusAvailability()
        }
    }

    override fun onProviderDisabled(provider: String) {
        if (tracking && provider == LocationManager.GPS_PROVIDER) {
            providerEnabled = false
            onGpsStatus(DeviceGpsStatus.DISABLED)
            postStatusAvailability()
        }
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
