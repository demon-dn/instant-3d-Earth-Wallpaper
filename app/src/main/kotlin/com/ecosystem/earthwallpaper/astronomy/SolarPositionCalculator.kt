package com.ecosystem.earthwallpaper.astronomy

import com.ecosystem.earthwallpaper.model.SolarState
import com.ecosystem.earthwallpaper.settings.CameraAnchor
import com.ecosystem.earthwallpaper.settings.SyncMode
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure deterministic astronomical calculator for UTC solar illumination, seasonal declination,
 * camera anchoring, decorative spin (with tilt-driven velocity & reversal), and cloud drift.
 *
 * Each WallpaperService.Engine or LivePreviewSurface owns its own instance so accumulated
 * decorative yaw and cloud drift remain isolated across simultaneous engines.
 */
class SolarPositionCalculator {

    private var decorativeYawRad: Float = 0f
    private var decorativeAngularVelRadPerSec: Float = 0f
    private var cloudDriftRad: Float = 0f

    fun reset() {
        decorativeYawRad = 0f
        decorativeAngularVelRadPerSec = 0f
        cloudDriftRad = 0f
    }

    fun evaluate(
        epochMillis: Long,
        timeZoneOffsetMillis: Int,
        dtSec: Float,
        config: WallpaperConfig,
    ): SolarState = evaluate(
        epochMillis = epochMillis,
        timeZoneOffsetMillis = timeZoneOffsetMillis,
        dtSec = dtSec,
        config = config,
        tiltRollDeg = 0f,
    )

    fun evaluate(
        epochMillis: Long,
        timeZoneOffsetMillis: Int,
        dtSec: Float,
        config: WallpaperConfig,
        tiltRollDeg: Float,
    ): SolarState = evaluate(
        epochMillis = epochMillis,
        timeZoneOffsetMillis = timeZoneOffsetMillis,
        dtSec = dtSec,
        config = config,
        tiltRollDeg = tiltRollDeg,
        isBatterySaver = false,
    )

    /** Battery Saver halves the cloud drift speed; `cloudSpeedMultiplier == 0` pauses drift, keeping its phase. */
    fun evaluate(
        epochMillis: Long,
        timeZoneOffsetMillis: Int,
        dtSec: Float,
        config: WallpaperConfig,
        tiltRollDeg: Float,
        isBatterySaver: Boolean,
    ): SolarState {
        val safeConfig = config.sanitized()
        val safeDt = if (dtSec.isFinite()) dtSec.coerceIn(0f, MAX_DT_SEC) else 0f

        val utcHours = computeUtcHours(epochMillis)
        val subsolarLonDeg = computeSubsolarLonDeg(utcHours)
        val dayOfYear = computeDayOfYearUtc(epochMillis)
        val declinationDeg = computeDeclinationDeg(dayOfYear)
        val declRad = Math.toRadians(declinationDeg)

        val effectiveCloudSpeed = if (isBatterySaver) {
            safeConfig.cloudSpeedMultiplier * BATTERY_SAVER_CLOUD_SPEED_FACTOR
        } else {
            safeConfig.cloudSpeedMultiplier
        }
        cloudDriftRad = wrapTwoPi(cloudDriftRad + safeDt * CLOUD_DRIFT_RAD_PER_SEC * effectiveCloudSpeed)

        val earthYawRad: Float
        val sunRelLonRad: Double

        when (safeConfig.syncMode) {
            SyncMode.REAL_TIME_UTC -> {
                val anchorLonDeg = when (safeConfig.cameraAnchor) {
                    CameraAnchor.USER_TIMEZONE -> {
                        val tzLonDeg = (timeZoneOffsetMillis / MILLIS_PER_HOUR_DOUBLE) * DEGREES_PER_HOUR
                        (safeConfig.customLongitudeDeg?.toDouble() ?: tzLonDeg)
                    }
                    CameraAnchor.TERMINATOR_VIEW -> {
                        normalizeDegrees(subsolarLonDeg - TERMINATOR_SUN_OFFSET_DEG)
                    }
                }
                earthYawRad = wrapTwoPi((-Math.toRadians(anchorLonDeg)).toFloat())
                sunRelLonRad = Math.toRadians(normalizeDegrees(subsolarLonDeg - anchorLonDeg))
            }
            SyncMode.DECORATIVE -> {
                val baseSpeed = DECORATIVE_BASE_RAD_PER_SEC * safeConfig.decorativeSpeedMultiplier
                val angularVel = if (safeConfig.decorativeTiltSpinEnabled) {
                    val safeRoll = if (tiltRollDeg.isFinite()) tiltRollDeg else 0f
                    val absRoll = abs(safeRoll)
                    val targetVel = if (absRoll < TILT_DEADZONE_DEG) {
                        baseSpeed
                    } else {
                        val activeDeg = (absRoll - TILT_DEADZONE_DEG).coerceAtMost(MAX_TILT_SPIN_INPUT_DEG)
                        val normalized = activeDeg / MAX_TILT_SPIN_INPUT_DEG
                        val direction = if (safeRoll >= 0f) 1f else -1f
                        baseSpeed +
                            direction * normalized * TILT_SPIN_MAX_GAIN_RAD_PER_SEC *
                            safeConfig.decorativeSpeedMultiplier
                    }
                    val inertiaAlpha = if (safeDt > 0f) {
                        1f - exp(-safeDt / TILT_INERTIA_TAU_SEC)
                    } else {
                        0f
                    }
                    decorativeAngularVelRadPerSec += (targetVel - decorativeAngularVelRadPerSec) * inertiaAlpha
                    decorativeAngularVelRadPerSec
                } else {
                    decorativeAngularVelRadPerSec = baseSpeed
                    baseSpeed
                }
                decorativeYawRad = wrapTwoPi(decorativeYawRad + safeDt * angularVel)
                earthYawRad = decorativeYawRad
                sunRelLonRad = Math.toRadians(DECORATIVE_SUN_AZIMUTH_DEG)
            }
        }

        val cosDecl = cos(declRad)
        val rawX = cosDecl * sin(sunRelLonRad)
        val rawY = sin(declRad)
        val rawZ = cosDecl * cos(sunRelLonRad)
        val length = sqrt(rawX * rawX + rawY * rawY + rawZ * rawZ).coerceAtLeast(1e-9)

        return SolarState(
            subsolarLonDeg = subsolarLonDeg.toFloat(),
            declinationDeg = declinationDeg.toFloat(),
            earthYawRad = earthYawRad,
            cloudDriftRad = cloudDriftRad,
            sunDirX = (rawX / length).toFloat(),
            sunDirY = (rawY / length).toFloat(),
            sunDirZ = (rawZ / length).toFloat(),
            utcLabel = formatUtcLabel(epochMillis),
        )
    }

    companion object {
        private const val MILLIS_PER_DAY = 86_400_000L
        private const val MILLIS_PER_MINUTE = 60_000L
        private const val MILLIS_PER_HOUR_DOUBLE = 3_600_000.0
        private const val DEGREES_PER_HOUR = 15.0
        private const val AXIAL_TILT_DEG = 23.44
        private const val TROPICAL_YEAR_DAYS = 365.2422
        private const val VERNAL_EQUINOX_DAY_OF_YEAR = 81
        private const val TERMINATOR_SUN_OFFSET_DEG = 68.0
        private const val DECORATIVE_SUN_AZIMUTH_DEG = 55.0
        private const val DECORATIVE_BASE_RAD_PER_SEC = 0.05f
        private const val TILT_DEADZONE_DEG = 0.6f
        private const val MAX_TILT_SPIN_INPUT_DEG = 24.4f
        private const val TILT_SPIN_MAX_GAIN_RAD_PER_SEC = 0.55f
        private const val TILT_INERTIA_TAU_SEC = 0.35f
        private const val CLOUD_DRIFT_RAD_PER_SEC = 0.008f
        private const val BATTERY_SAVER_CLOUD_SPEED_FACTOR = 0.5f
        private const val MAX_DT_SEC = 0.25f
        private const val TWO_PI = (2.0 * PI).toFloat()

        fun computeUtcHours(epochMillis: Long): Double {
            val millisInDay = Math.floorMod(epochMillis, MILLIS_PER_DAY)
            return millisInDay / MILLIS_PER_HOUR_DOUBLE
        }

        fun computeSubsolarLonDeg(utcHours: Double): Double {
            return normalizeDegrees(180.0 - DEGREES_PER_HOUR * utcHours)
        }

        fun computeDayOfYearUtc(epochMillis: Long): Int {
            return Instant.ofEpochMilli(epochMillis)
                .atOffset(ZoneOffset.UTC)
                .dayOfYear
        }

        fun computeDeclinationDeg(dayOfYear: Int): Double {
            val phase = (2.0 * PI / TROPICAL_YEAR_DAYS) * (dayOfYear - VERNAL_EQUINOX_DAY_OF_YEAR)
            return AXIAL_TILT_DEG * sin(phase)
        }

        fun formatUtcLabel(epochMillis: Long): String {
            val millisInDay = Math.floorMod(epochMillis, MILLIS_PER_DAY)
            val totalMinutes = (millisInDay / MILLIS_PER_MINUTE).toInt()
            val hours = totalMinutes / 60
            val minutes = totalMinutes % 60
            return String.format(Locale.US, "%02d:%02d UTC", hours, minutes)
        }

        fun normalizeDegrees(deg: Double): Double {
            var normalized = ((deg % 360.0) + 540.0) % 360.0 - 180.0
            if (normalized == -180.0 && deg > 0.0) {
                normalized = 180.0
            }
            return normalized
        }

        internal fun wrapTwoPi(rad: Float): Float {
            if (!rad.isFinite()) return 0f
            var wrapped = rad % TWO_PI
            if (wrapped < 0f) wrapped += TWO_PI
            return wrapped
        }
    }
}
