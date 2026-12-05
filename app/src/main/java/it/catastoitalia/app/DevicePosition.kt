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
import android.view.Surface
import androidx.core.content.ContextCompat
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.GpsFix

internal class DevicePosition(
    context: Context,
    private val onFix: (GpsFix) -> Unit,
    private val onMessage: (String) -> Unit,
    private val onHeading: (Double) -> Unit,
    private val displayRotation: () -> Int,
) : LocationListener, SensorEventListener {
    private val location = context.getSystemService(LocationManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val application = context.applicationContext
    private var declination = 0.0

    @SuppressLint("MissingPermission")
    fun start() {
        if (ContextCompat.checkSelfPermission(application, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            onMessage("Consenti la posizione precisa per identificare la particella.")
            return
        }
        try {
            if (!location.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                onMessage("Attiva la posizione GPS nelle impostazioni del dispositivo.")
            }
            location.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, this, Looper.getMainLooper())
        } catch (_: SecurityException) {
            onMessage("Permesso di posizione revocato.")
        } catch (_: IllegalArgumentException) {
            onMessage("Ricevitore GPS non disponibile.")
        }
    }

    fun stop() = location.removeUpdates(this)

    fun setCompass(enabled: Boolean) {
        sensors.unregisterListener(this)
        if (!enabled) return
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (sensor == null) {
            onMessage("Bussola non disponibile su questo dispositivo.")
            return
        }
        sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    override fun onLocationChanged(value: Location) {
        if (!value.hasAccuracy() || value.accuracy <= 0f) return
        declination = GeomagneticField(value.latitude.toFloat(), value.longitude.toFloat(), value.altitude.toFloat(),
            value.time).declination.toDouble()
        onFix(GpsFix(Coordinate(value.longitude, value.latitude), value.accuracy.toDouble(), value.elapsedRealtimeNanos / 1_000_000))
    }

    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) {
        onMessage("Posizione GPS disattivata.")
    }
    @Deprecated("Deprecated in Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val matrix = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        val (x, y) = when (displayRotation()) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        val screenMatrix = FloatArray(9)
        SensorManager.remapCoordinateSystem(matrix, x, y, screenMatrix)
        val angles = SensorManager.getOrientation(screenMatrix, FloatArray(3))
        onHeading((Math.toDegrees(angles[0].toDouble()) + declination + 360) % 360)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
