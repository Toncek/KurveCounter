package com.motogeek.telemetry.ui.components

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.motogeek.telemetry.domain.dsp.DeviceHeadingMath
import com.motogeek.telemetry.domain.telemetry.GpxTelemetryCodec
import kotlin.math.abs

/**
 * Tracks live device compass heading in degrees `[0, 360)` relative to true north (when
 * coordinates are available for magnetic declination) or magnetic north otherwise.
 * Lifecycle-aware: registers sensors only between `ON_START` and `ON_STOP`.
 */
@Composable
fun rememberDeviceHeadingDegrees(
    latitude: Double?,
    longitude: Double?,
    altitudeMeters: Double = 0.0
): Double? {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentLat by rememberUpdatedState(latitude)
    val currentLon by rememberUpdatedState(longitude)
    val currentAlt by rememberUpdatedState(altitudeMeters)
    val headingState = remember { mutableStateOf<Double?>(null) }

    DisposableEffect(context, lifecycleOwner) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

        val rotationVectorSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accelerometerSensor = if (rotationVectorSensor == null) {
            sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        } else {
            null
        }
        val magnetometerSensor = if (rotationVectorSensor == null) {
            sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        } else {
            null
        }
        val hasFallbackPair = accelerometerSensor != null && magnetometerSensor != null

        if (sensorManager == null || (rotationVectorSensor == null && !hasFallbackPair)) {
            headingState.value = null
            return@DisposableEffect onDispose { }
        }

        val rawMatrix = FloatArray(9)
        val remappedMatrix = FloatArray(9)
        val accelValues = FloatArray(3)
        val magValues = FloatArray(3)
        var hasAccel = false
        var hasMag = false

        var smoothedHeading: Double? = null
        var lastPublishedHeading: Double? = null
        var lastPublishedMs = 0L

        var cachedDeclinationDeg = 0f
        var cachedDeclLat = Double.NaN
        var cachedDeclLon = Double.NaN
        var isRegistered = false

        fun resetHeading() {
            hasAccel = false
            hasMag = false
            smoothedHeading = null
            lastPublishedHeading = null
            lastPublishedMs = 0L
            headingState.value = null
        }

        fun resolveDeclinationDeg(): Float {
            val lat = currentLat
            val lon = currentLon
            if (lat == null || lon == null || !GpxTelemetryCodec.isValidCoordinate(lat, lon)) {
                return cachedDeclinationDeg
            }
            val needsRefresh = !cachedDeclLat.isFinite() ||
                !cachedDeclLon.isFinite() ||
                abs(lat - cachedDeclLat) >= 0.5 ||
                abs(lon - cachedDeclLon) >= 0.5
            if (needsRefresh) {
                val alt = currentAlt.takeIf { it.isFinite() } ?: 0.0
                cachedDeclinationDeg = try {
                    GeomagneticField(
                        lat.toFloat(),
                        lon.toFloat(),
                        alt.toFloat(),
                        System.currentTimeMillis()
                    ).declination
                } catch (_: Throwable) {
                    cachedDeclinationDeg
                }
                cachedDeclLat = lat
                cachedDeclLon = lon
            }
            return cachedDeclinationDeg
        }

        fun processRawRotationMatrix() {
            val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
                ?: Surface.ROTATION_0
            val (axisX, axisY) = when (rotation) {
                Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
            }
            if (!SensorManager.remapCoordinateSystem(rawMatrix, axisX, axisY, remappedMatrix)) {
                return
            }
            val magneticHeading = DeviceHeadingMath.computeAzimuthFromRotationMatrix(remappedMatrix)
                ?: return
            val trueHeading = DeviceHeadingMath.applyDeclination(
                magneticHeadingDeg = magneticHeading,
                declinationDeg = resolveDeclinationDeg()
            )
            val nextSmoothed = DeviceHeadingMath.smoothHeading(
                previousDeg = smoothedHeading,
                targetDeg = trueHeading,
                alpha = 0.22
            )
            if (!nextSmoothed.isFinite()) return
            smoothedHeading = nextSmoothed

            val nowMs = SystemClock.elapsedRealtime()
            if (DeviceHeadingMath.shouldPublishHeading(lastPublishedHeading, nextSmoothed, minDeltaDeg = 1.5) &&
                (lastPublishedHeading == null || nowMs - lastPublishedMs >= 50L)
            ) {
                lastPublishedHeading = nextSmoothed
                lastPublishedMs = nowMs
                headingState.value = nextSmoothed
            }
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.accuracy == SensorManager.SENSOR_STATUS_NO_CONTACT) {
                    resetHeading()
                    return
                }
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        try {
                            SensorManager.getRotationMatrixFromVector(rawMatrix, event.values)
                            processRawRotationMatrix()
                        } catch (_: Throwable) {
                        }
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        if (event.values.size >= 3) {
                            System.arraycopy(event.values, 0, accelValues, 0, 3)
                            hasAccel = true
                            if (hasMag && SensorManager.getRotationMatrix(rawMatrix, null, accelValues, magValues)) {
                                processRawRotationMatrix()
                            }
                        }
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        if (event.values.size >= 3) {
                            System.arraycopy(event.values, 0, magValues, 0, 3)
                            hasMag = true
                            if (hasAccel && SensorManager.getRotationMatrix(rawMatrix, null, accelValues, magValues)) {
                                processRawRotationMatrix()
                            }
                        }
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                if (accuracy == SensorManager.SENSOR_STATUS_NO_CONTACT) {
                    resetHeading()
                }
            }
        }

        fun registerSensors() {
            if (isRegistered) return
            isRegistered = true
            if (rotationVectorSensor != null) {
                sensorManager.registerListener(
                    listener,
                    rotationVectorSensor,
                    SensorManager.SENSOR_DELAY_UI
                )
            } else if (accelerometerSensor != null && magnetometerSensor != null) {
                sensorManager.registerListener(
                    listener,
                    accelerometerSensor,
                    SensorManager.SENSOR_DELAY_UI
                )
                sensorManager.registerListener(
                    listener,
                    magnetometerSensor,
                    SensorManager.SENSOR_DELAY_UI
                )
            }
        }

        fun unregisterSensors() {
            if (!isRegistered) return
            isRegistered = false
            sensorManager.unregisterListener(listener)
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> registerSensors()
                Lifecycle.Event.ON_STOP -> unregisterSensors()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unregisterSensors()
        }
    }

    return headingState.value
}
