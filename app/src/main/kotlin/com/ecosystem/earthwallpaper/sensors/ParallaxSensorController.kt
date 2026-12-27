package com.ecosystem.earthwallpaper.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.ecosystem.earthwallpaper.model.CameraParallaxState
import com.ecosystem.earthwallpaper.settings.SyncMode
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WallpaperMode
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Pure JVM camera parallax motion filter with grip auto-centering, hyperbolic tangent soft-clamping,
 * exponential low-pass smoothing, gyroscope drift-decay integration, and One UI launcher swipe/zoom.
 */
class ParallaxMotionFilter {

    private var hasOrientationSample: Boolean = false
    private var hasBaseline: Boolean = false
    private var rawPitchDeg: Float = 0f
    private var rawRollDeg: Float = 0f
    private var baselinePitchDeg: Float = 0f
    private var baselineRollDeg: Float = 0f

    private var usingGyroscopeFallback: Boolean = false
    private var gyroPitchDeg: Float = 0f
    private var gyroRollDeg: Float = 0f

    private var smoothedPitchDeg: Float = 0f
    private var smoothedRollDeg: Float = 0f
    private var smoothedSkyPitchDeg: Float = 0f
    private var smoothedSkyYawDeg: Float = 0f
    private var smoothedTiltRollDeg: Float = 0f

    private var targetSwipeXOffset: Float = DEFAULT_LAUNCHER_X_OFFSET
    private var smoothedSwipeLonDeg: Float = 0f
    private var targetZoom: Float = 0f
    private var smoothedZoom: Float = 0f

    val currentTiltRollDeg: Float
        get() = smoothedTiltRollDeg

    fun resetGrip() {
        hasBaseline = false
        gyroPitchDeg = 0f
        gyroRollDeg = 0f
        smoothedTiltRollDeg = 0f
    }

    fun onOrientationSample(pitchDeg: Float, rollDeg: Float) {
        if (!pitchDeg.isFinite() || !rollDeg.isFinite()) return
        usingGyroscopeFallback = false
        hasOrientationSample = true
        rawPitchDeg = wrapDegrees(pitchDeg)
        rawRollDeg = wrapDegrees(rollDeg)
        if (!hasBaseline) {
            baselinePitchDeg = rawPitchDeg
            baselineRollDeg = rawRollDeg
            hasBaseline = true
        }
    }

    fun onGyroscopeSample(angularVelXRadPerSec: Float, angularVelYRadPerSec: Float, dtSensorSec: Float) {
        if (!angularVelXRadPerSec.isFinite() || !angularVelYRadPerSec.isFinite() || !dtSensorSec.isFinite()) {
            return
        }
        val dt = dtSensorSec.coerceIn(0f, MAX_GYRO_STEP_SEC)
        if (dt <= 0f) return
        usingGyroscopeFallback = true
        gyroPitchDeg += Math.toDegrees((angularVelXRadPerSec * dt).toDouble()).toFloat()
        gyroRollDeg += Math.toDegrees((angularVelYRadPerSec * dt).toDouble()).toFloat()
    }

    fun setLauncherOffset(xOffset: Float) {
        if (!xOffset.isFinite()) return
        targetSwipeXOffset = xOffset.coerceIn(0f, 1f)
    }

    fun setLauncherZoom(zoom: Float) {
        if (!zoom.isFinite()) return
        targetZoom = zoom.coerceIn(0f, 1f)
    }

    fun step(dtSec: Float, config: WallpaperConfig): CameraParallaxState {
        val safeConfig = config.sanitized()
        val dt = if (dtSec.isFinite()) dtSec.coerceIn(0f, MAX_DT_SEC) else 0f
        val maxDeg = safeConfig.parallaxStrengthDeg

        val deltaPitchDeg: Float
        val deltaRollDeg: Float

        if (usingGyroscopeFallback) {
            if (dt > 0f) {
                val decayTau = if (safeConfig.autoCenterEnabled) {
                    AUTO_CENTER_TAU_SEC
                } else {
                    GYRO_DRIFT_DECAY_TAU_SEC
                }
                val decayFactor = exp(-dt / decayTau)
                gyroPitchDeg *= decayFactor
                gyroRollDeg *= decayFactor
            }
            deltaPitchDeg = gyroPitchDeg
            deltaRollDeg = gyroRollDeg
        } else if (hasOrientationSample && hasBaseline) {
            if (safeConfig.autoCenterEnabled && dt > 0f) {
                val centerAlpha = 1f - exp(-dt / AUTO_CENTER_TAU_SEC)
                baselinePitchDeg = wrapDegrees(
                    baselinePitchDeg +
                        shortestAngleDeltaDeg(baselinePitchDeg, rawPitchDeg) * centerAlpha,
                )
                baselineRollDeg = wrapDegrees(
                    baselineRollDeg +
                        shortestAngleDeltaDeg(baselineRollDeg, rawRollDeg) * centerAlpha,
                )
            }
            deltaPitchDeg = shortestAngleDeltaDeg(baselinePitchDeg, rawPitchDeg)
            deltaRollDeg = shortestAngleDeltaDeg(baselineRollDeg, rawRollDeg)
        } else {
            deltaPitchDeg = 0f
            deltaRollDeg = 0f
        }

        val lpfAlpha = if (dt > 0f) 1f - exp(-dt / SENSOR_LPF_TAU_SEC) else 0f
        val clampedTiltRoll = deltaRollDeg.coerceIn(-MAX_TILT_ROLL_DEG, MAX_TILT_ROLL_DEG)
        smoothedTiltRollDeg += (clampedTiltRoll - smoothedTiltRollDeg) * lpfAlpha

        if (maxDeg <= 0f) {
            smoothedPitchDeg = 0f
            smoothedRollDeg = 0f
            smoothedSkyPitchDeg = 0f
            smoothedSkyYawDeg = 0f
        } else {
            val clampedPitch = softClampTanh(deltaPitchDeg, maxDeg)
            val clampedRoll = softClampTanh(deltaRollDeg, maxDeg)

            smoothedPitchDeg = (smoothedPitchDeg + (clampedPitch - smoothedPitchDeg) * lpfAlpha)
                .coerceIn(-maxDeg, maxDeg)
            smoothedRollDeg = (smoothedRollDeg + (clampedRoll - smoothedRollDeg) * lpfAlpha)
                .coerceIn(-maxDeg, maxDeg)

            val skyScale = (maxDeg / WallpaperConfig.DEFAULT_PARALLAX_DEG).coerceIn(0.35f, 1.35f)
            val targetSkyPitch = softClampTanh(deltaPitchDeg * SKY_PITCH_GAIN * skyScale, MAX_SKY_PITCH_DEG)
            val targetSkyYaw = softClampTanh(deltaRollDeg * SKY_YAW_GAIN * skyScale, MAX_SKY_YAW_DEG)

            smoothedSkyPitchDeg = (smoothedSkyPitchDeg + (targetSkyPitch - smoothedSkyPitchDeg) * lpfAlpha)
                .coerceIn(-MAX_SKY_PITCH_DEG, MAX_SKY_PITCH_DEG)
            smoothedSkyYawDeg = (smoothedSkyYawDeg + (targetSkyYaw - smoothedSkyYawDeg) * lpfAlpha)
                .coerceIn(-MAX_SKY_YAW_DEG, MAX_SKY_YAW_DEG)
        }

        val targetSwipeLon = if (safeConfig.launcherSwipeParallax) {
            (targetSwipeXOffset - DEFAULT_LAUNCHER_X_OFFSET) * 2f * MAX_SWIPE_OFFSET_DEG
        } else {
            0f
        }
        val launcherAlpha = if (dt > 0f) 1f - exp(-dt / LAUNCHER_LPF_TAU_SEC) else 0f
        smoothedSwipeLonDeg += (targetSwipeLon - smoothedSwipeLonDeg) * launcherAlpha
        smoothedZoom += (targetZoom - smoothedZoom) * launcherAlpha

        val zoomFactor = 1f + ZOOM_SCALE_RANGE * smoothedZoom
        val starParallaxX = -(smoothedRollDeg + smoothedSwipeLonDeg * 0.5f) * STAR_PARALLAX_SCALE
        val starParallaxY = -smoothedPitchDeg * STAR_PARALLAX_SCALE
        val combinedSkyYawDeg = (smoothedSkyYawDeg + smoothedSwipeLonDeg * SKY_SWIPE_MULTIPLIER)
            .coerceIn(-MAX_SKY_YAW_DEG, MAX_SKY_YAW_DEG)

        return CameraParallaxState(
            pitchDeg = smoothedPitchDeg,
            rollDeg = smoothedRollDeg,
            swipeOffsetLonDeg = smoothedSwipeLonDeg,
            zoomFactor = zoomFactor,
            starParallaxX = starParallaxX,
            starParallaxY = starParallaxY,
            skyPitchDeg = smoothedSkyPitchDeg,
            skyYawDeg = combinedSkyYawDeg,
        )
    }

    companion object {
        const val AUTO_CENTER_TAU_SEC: Float = 4.0f
        const val MAX_SKY_PITCH_DEG: Float = 40.0f
        const val MAX_SKY_YAW_DEG: Float = 55.0f
        private const val SKY_PITCH_GAIN: Float = 1.4f
        private const val SKY_YAW_GAIN: Float = 1.6f
        private const val SKY_SWIPE_MULTIPLIER: Float = 2.5f
        private const val MAX_TILT_ROLL_DEG: Float = 35.0f
        private const val GYRO_DRIFT_DECAY_TAU_SEC: Float = 10.0f
        private const val SENSOR_LPF_TAU_SEC: Float = 0.08f
        private const val LAUNCHER_LPF_TAU_SEC: Float = 0.10f
        private const val MAX_SWIPE_OFFSET_DEG: Float = 6.0f
        private const val ZOOM_SCALE_RANGE: Float = 0.08f
        private const val STAR_PARALLAX_SCALE: Float = 0.004f
        private const val DEFAULT_LAUNCHER_X_OFFSET: Float = 0.5f
        private const val MAX_DT_SEC: Float = 0.25f
        private const val MAX_GYRO_STEP_SEC: Float = 0.1f

        internal fun softClampTanh(deltaDeg: Float, maxDeg: Float): Float {
            if (maxDeg <= 0f || !deltaDeg.isFinite()) return 0f
            val clamped = maxDeg * tanh((deltaDeg / maxDeg).toDouble()).toFloat()
            return clamped.coerceIn(-maxDeg, maxDeg)
        }

        internal fun wrapDegrees(deg: Float): Float {
            if (!deg.isFinite()) return 0f
            var wrapped = ((deg % 360f) + 540f) % 360f - 180f
            if (wrapped == -180f && deg > 0f) wrapped = 180f
            return wrapped
        }

        internal fun shortestAngleDeltaDeg(fromDeg: Float, toDeg: Float): Float {
            return wrapDegrees(toDeg - fromDeg)
        }
    }
}

/**
 * Thread-safe Android sensor wrapper implementing the MagSafe-resistant cascade:
 * 1) TYPE_GAME_ROTATION_VECTOR (no magnetometer)
 * 2) TYPE_ROTATION_VECTOR
 * 3) TYPE_GYROSCOPE (angular velocity fallback)
 */
class ParallaxSensorController(context: Context) : SensorEventListener {

    private val sensorManager: SensorManager? =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val activeSensor: Sensor? = selectSensor(sensorManager)

    private val lock = Any()
    private val registrationLock = Any()
    private val filter = ParallaxMotionFilter()
    private val rotationMatrix = FloatArray(9)
    private var lastGyroTimestampNs: Long = 0L

    @Volatile
    private var isRegistered: Boolean = false

    @Volatile
    private var currentDelay: Int = -1

    val activeSensorType: Int?
        get() = activeSensor?.type

    fun start(fps: Int) {
        val manager = sensorManager ?: return
        val sensor = activeSensor ?: return
        val desiredDelay = if (fps >= 60) {
            SensorManager.SENSOR_DELAY_GAME
        } else {
            SensorManager.SENSOR_DELAY_UI
        }

        synchronized(registrationLock) {
            if (isRegistered && currentDelay == desiredDelay) {
                return
            }
            if (isRegistered) {
                manager.unregisterListener(this)
                isRegistered = false
                currentDelay = -1
            }
            synchronized(lock) {
                lastGyroTimestampNs = 0L
            }
            val registered = manager.registerListener(this, sensor, desiredDelay)
            if (registered) {
                isRegistered = true
                currentDelay = desiredDelay
            }
        }
    }

    fun stop() {
        val manager = sensorManager
        synchronized(registrationLock) {
            if (isRegistered && manager != null) {
                manager.unregisterListener(this)
            }
            isRegistered = false
            currentDelay = -1
            synchronized(lock) {
                lastGyroTimestampNs = 0L
            }
        }
    }

    val currentTiltRollDeg: Float
        get() = synchronized(lock) { filter.currentTiltRollDeg }

    fun syncSensorState(visible: Boolean, config: WallpaperConfig, effectiveFps: Int) {
        if (!shouldKeepSensorsActive(visible, config)) {
            stop()
        } else {
            start(effectiveFps)
        }
    }

    fun resetGrip() {
        synchronized(lock) {
            lastGyroTimestampNs = 0L
            filter.resetGrip()
        }
    }

    fun setLauncherOffset(xOffset: Float) {
        synchronized(lock) {
            filter.setLauncherOffset(xOffset)
        }
    }

    fun setLauncherZoom(zoom: Float) {
        synchronized(lock) {
            filter.setLauncherZoom(zoom)
        }
    }

    fun sampleState(dtSec: Float, config: WallpaperConfig): CameraParallaxState {
        return synchronized(lock) {
            filter.step(dtSec, config)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val sensorEvent = event ?: return
        synchronized(lock) {
            when (sensorEvent.sensor.type) {
                Sensor.TYPE_GAME_ROTATION_VECTOR,
                Sensor.TYPE_ROTATION_VECTOR,
                -> {
                    if (sensorEvent.values.size >= 3) {
                        SensorManager.getRotationMatrixFromVector(rotationMatrix, sensorEvent.values)
                        // Project world Zenith (row 2 of R) onto device axes to avoid ±90° pitch gimbal lock.
                        val pitchDeg = Math.toDegrees(
                            atan2(rotationMatrix[7].toDouble(), rotationMatrix[8].toDouble()),
                        ).toFloat()
                        val rollDeg = Math.toDegrees(
                            asin(rotationMatrix[6].toDouble().coerceIn(-1.0, 1.0)),
                        ).toFloat()
                        filter.onOrientationSample(pitchDeg, rollDeg)
                    }
                }
                Sensor.TYPE_GYROSCOPE -> {
                    if (sensorEvent.values.size >= 2) {
                        val dtSec = if (lastGyroTimestampNs != 0L) {
                            ((sensorEvent.timestamp - lastGyroTimestampNs) * 1e-9f)
                        } else {
                            0f
                        }
                        lastGyroTimestampNs = sensorEvent.timestamp
                        if (dtSec > 0f) {
                            filter.onGyroscopeSample(
                                angularVelXRadPerSec = sensorEvent.values[0],
                                angularVelYRadPerSec = sensorEvent.values[1],
                                dtSensorSec = dtSec,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No action required for relative parallax smoothing.
    }

    companion object {
        internal fun shouldKeepSensorsActive(visible: Boolean, config: WallpaperConfig): Boolean {
            if (!visible) return false
            val safeConfig = config.sanitized()
            return safeConfig.parallaxStrengthDeg > 0f ||
                (
                    safeConfig.wallpaperMode != WallpaperMode.STARRY_SKY &&
                        safeConfig.syncMode == SyncMode.DECORATIVE &&
                        safeConfig.decorativeTiltSpinEnabled
                    )
        }

        private fun selectSensor(manager: SensorManager?): Sensor? {
            if (manager == null) return null
            return manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
                ?: manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                ?: manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        }
    }
}
