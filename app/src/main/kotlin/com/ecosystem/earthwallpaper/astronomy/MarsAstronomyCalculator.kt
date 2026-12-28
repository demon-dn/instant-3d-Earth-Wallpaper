package com.ecosystem.earthwallpaper.astronomy

import com.ecosystem.earthwallpaper.gl.MarsCelestialState
import com.ecosystem.earthwallpaper.gl.MarsCoordinates
import com.ecosystem.earthwallpaper.gl.MarsMoonState
import com.ecosystem.earthwallpaper.settings.CameraAnchor
import com.ecosystem.earthwallpaper.settings.SyncMode
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure JVM analytical Mars astronomy calculator implementing Allison & McEwen (2000) / NASA Mars24
 * (`MSD`, `MTC`, `Ls`, subsolar latitude & longitude), reversible tilt-spin decorative rotation,
 * and areocentric Keplerian orbits for Phobos and Deimos.
 *
 * Each `WallpaperService.Engine` or preview surface should own its own instance so decorative yaw
 * and frozen battery-saver moon phases stay isolated across simultaneous engines.
 */
class MarsAstronomyCalculator {

    private var decorativeYawRad: Float = 0f
    private var decorativeAngularVelRadPerSec: Float = 0f
    private var lastMoonEpochMillis: Long? = null

    fun reset() {
        decorativeYawRad = 0f
        decorativeAngularVelRadPerSec = 0f
        lastMoonEpochMillis = null
    }

    fun evaluate(
        epochMillis: Long,
        timeZoneOffsetMillis: Int,
        dtSec: Float,
        config: WallpaperConfig,
        tiltRollDeg: Float = 0f,
        isBatterySaver: Boolean = false,
    ): MarsCelestialState {
        val safeConfig = config.sanitized()
        val safeDt = if (dtSec.isFinite()) dtSec.coerceIn(0f, MAX_DT_SEC) else 0f

        val mars24 = computeMars24Solar(epochMillis)
        val declRad = Math.toRadians(mars24.subsolarLatDeg)

        val marsRotationRad: Float
        val sunRelLonRad: Double

        when (safeConfig.marsSyncMode) {
            SyncMode.REAL_TIME_UTC -> {
                val anchorLonDeg = when (safeConfig.marsCameraAnchor) {
                    CameraAnchor.USER_TIMEZONE -> {
                        val tzLonDeg = (timeZoneOffsetMillis / MILLIS_PER_HOUR_DOUBLE) * DEGREES_PER_HOUR
                        safeConfig.marsCustomLongitudeDeg?.toDouble() ?: tzLonDeg
                    }
                    CameraAnchor.TERMINATOR_VIEW -> {
                        normalizeSigned180(mars24.subsolarLonEastDeg - TERMINATOR_SUN_OFFSET_DEG)
                    }
                }
                marsRotationRad = SolarPositionCalculator.wrapTwoPi((-Math.toRadians(anchorLonDeg)).toFloat())
                sunRelLonRad = Math.toRadians(normalizeSigned180(mars24.subsolarLonEastDeg - anchorLonDeg))
            }
            SyncMode.DECORATIVE -> {
                val baseSpeed = DECORATIVE_BASE_RAD_PER_SEC * safeConfig.marsDecorativeSpeedMultiplier
                val angularVel = if (safeConfig.marsDecorativeTiltSpinEnabled) {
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
                            safeConfig.marsDecorativeSpeedMultiplier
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
                decorativeYawRad = SolarPositionCalculator.wrapTwoPi(decorativeYawRad + safeDt * angularVel)
                marsRotationRad = decorativeYawRad
                sunRelLonRad = Math.toRadians(DECORATIVE_SUN_AZIMUTH_DEG)
            }
        }

        val cosDecl = cos(declRad)
        val rawX = cosDecl * sin(sunRelLonRad)
        val rawY = sin(declRad)
        val rawZ = cosDecl * cos(sunRelLonRad)
        val len = sqrt(rawX * rawX + rawY * rawY + rawZ * rawZ).coerceAtLeast(1e-9)

        val moonEpoch = if (isBatterySaver) {
            lastMoonEpochMillis ?: epochMillis.also { lastMoonEpochMillis = it }
        } else {
            epochMillis.also { lastMoonEpochMillis = it }
        }

        val phobos = computeMoonOrbit(
            epochMillis = moonEpoch,
            id = "phobos",
            nameRu = "Фобос",
            nameEn = "Phobos",
            semiMajorMarsRadii = PHOBOS_SEMI_MAJOR_MARS_RADII,
            periodSec = PHOBOS_PERIOD_SEC,
            eccentricity = PHOBOS_ECCENTRICITY,
            inclinationRad = PHOBOS_INCLINATION_RAD,
            nodeRad = PHOBOS_NODE_RAD,
            meanAnomalyAtJ2000Rad = PHOBOS_M0_RAD,
            meanRadiusMarsRadii = PHOBOS_MEAN_RADIUS_MARS_RADII,
        )
        val deimos = computeMoonOrbit(
            epochMillis = moonEpoch,
            id = "deimos",
            nameRu = "Деймос",
            nameEn = "Deimos",
            semiMajorMarsRadii = DEIMOS_SEMI_MAJOR_MARS_RADII,
            periodSec = DEIMOS_PERIOD_SEC,
            eccentricity = DEIMOS_ECCENTRICITY,
            inclinationRad = DEIMOS_INCLINATION_RAD,
            nodeRad = DEIMOS_NODE_RAD,
            meanAnomalyAtJ2000Rad = DEIMOS_M0_RAD,
            meanRadiusMarsRadii = DEIMOS_MEAN_RADIUS_MARS_RADII,
        )

        return MarsCelestialState(
            sunDirX = (rawX / len).toFloat(),
            sunDirY = (rawY / len).toFloat(),
            sunDirZ = (rawZ / len).toFloat(),
            marsRotationRad = marsRotationRad,
            subsolarLonEastDeg = mars24.subsolarLonEastDeg.toFloat(),
            subsolarLatDeg = mars24.subsolarLatDeg.toFloat(),
            phobos = phobos,
            deimos = deimos,
        )
    }

    data class Mars24SolarState(
        val msd: Double,
        val mtcHours: Double,
        val lsDeg: Double,
        val subsolarLatDeg: Double,
        val subsolarLonEastDeg: Double,
    )

    companion object {
        const val MARS_EQUATORIAL_RADIUS_KM = 3_396.2
        const val MARS_SOL_SEC = 88_775.244
        const val MARS_AXIAL_TILT_DEG = 25.1919

        // Physical Phobos reference (R_Mars = 3396.2 km): a = 2.7607 R_Mars, P = 27_553.84 s, i = 1.093 deg.
        // Scenic fly-by elements below keep both moons crossing the portrait frame.
        const val PHOBOS_SEMI_MAJOR_MARS_RADII = 1.26f
        const val PHOBOS_PERIOD_SEC = 210.0
        const val PHOBOS_ECCENTRICITY = 0.0151
        const val PHOBOS_INCLINATION_DEG = 16.0
        const val PHOBOS_MEAN_RADIUS_MARS_RADII = 0.00332f
        private val PHOBOS_INCLINATION_RAD = Math.toRadians(PHOBOS_INCLINATION_DEG)
        private const val PHOBOS_NODE_RAD = 0.384
        private const val PHOBOS_M0_RAD = 0.42

        // Physical Deimos reference (R_Mars = 3396.2 km): a = 6.9086 R_Mars, P = 109_074.9 s, i = 0.93 deg.
        const val DEIMOS_SEMI_MAJOR_MARS_RADII = 1.56f
        const val DEIMOS_PERIOD_SEC = 480.0
        const val DEIMOS_ECCENTRICITY = 0.00033
        const val DEIMOS_INCLINATION_DEG = -21.0
        const val DEIMOS_MEAN_RADIUS_MARS_RADII = 0.00183f
        private val DEIMOS_INCLINATION_RAD = Math.toRadians(DEIMOS_INCLINATION_DEG)
        private const val DEIMOS_NODE_RAD = -0.489
        private const val DEIMOS_M0_RAD = 2.68

        private const val UNIX_EPOCH_JD = 2_440_587.5
        private const val J2000_JD = 2_451_545.0
        private const val TT_MINUS_UTC_SEC = 69.184
        private const val SECONDS_PER_DAY = 86_400.0
        private const val MILLIS_PER_DAY = 86_400_000.0
        private const val MILLIS_PER_HOUR_DOUBLE = 3_600_000.0
        private const val DEGREES_PER_HOUR = 15.0
        private const val TERMINATOR_SUN_OFFSET_DEG = 68.0
        private const val DECORATIVE_SUN_AZIMUTH_DEG = 55.0
        private const val DECORATIVE_BASE_RAD_PER_SEC = 0.05f
        private const val TILT_DEADZONE_DEG = 0.6f
        private const val MAX_TILT_SPIN_INPUT_DEG = 24.4f
        private const val TILT_SPIN_MAX_GAIN_RAD_PER_SEC = 0.55f
        private const val TILT_INERTIA_TAU_SEC = 0.35f
        private const val MAX_DT_SEC = 0.25f

        // Allison & McEwen (2000) Table 1 perturber terms: (amplitudeDeg, periodDeg, phaseDeg)
        private val MARS_PBS_TERMS = arrayOf(
            doubleArrayOf(0.0071, 2.2353, 49.409),
            doubleArrayOf(0.0057, 2.7543, 168.173),
            doubleArrayOf(0.0039, 1.1177, 191.837),
            doubleArrayOf(0.0037, 15.7866, 21.736),
            doubleArrayOf(0.0021, 2.1354, 15.704),
            doubleArrayOf(0.0020, 2.4694, 95.528),
            doubleArrayOf(0.0018, 32.8493, 49.095),
        )

        /**
         * Allison & McEwen (2000) / NASA Mars24 solar geometry calculation.
         */
        fun computeMars24Solar(epochMillis: Long): Mars24SolarState {
            val jdUt = UNIX_EPOCH_JD + epochMillis / MILLIS_PER_DAY
            val jdTt = jdUt + TT_MINUS_UTC_SEC / SECONDS_PER_DAY
            val deltaJ2000 = jdTt - J2000_JD

            val mDeg = normalize360(19.3871 + 0.52402073 * deltaJ2000)
            val mRad = Math.toRadians(mDeg)
            val alphaFmsDeg = normalize360(270.3871 + 0.524038496 * deltaJ2000)

            var pbs = 0.0
            for (term in MARS_PBS_TERMS) {
                pbs += term[0] * cos(Math.toRadians(0.985626 * deltaJ2000 / term[1] + term[2]))
            }

            val vMinusM = (10.691 + 3.0e-7 * deltaJ2000) * sin(mRad) +
                0.623 * sin(2.0 * mRad) +
                0.050 * sin(3.0 * mRad) +
                0.005 * sin(4.0 * mRad) +
                0.0005 * sin(5.0 * mRad) +
                pbs

            val lsDeg = normalize360(alphaFmsDeg + vMinusM)
            val lsRad = Math.toRadians(lsDeg)

            val eotDeg = 2.861 * sin(2.0 * lsRad) -
                0.071 * sin(4.0 * lsRad) +
                0.002 * sin(6.0 * lsRad) -
                vMinusM

            val msd = ((jdTt - 2_451_549.5) / 1.0274912517) + 44_796.0 - 0.0009626
            val mtcHours = positiveMod(24.0 * msd, 24.0)

            // Mars24 subsolar west longitude -> planetocentric east longitude in [-180, +180].
            val subsolarLonWestDeg = normalize360(mtcHours * 15.0 + eotDeg + 180.0)
            val subsolarLonEastDeg = normalizeSigned180(360.0 - subsolarLonWestDeg)

            val sinDecl = sin(Math.toRadians(MARS_AXIAL_TILT_DEG)) * sin(lsRad)
            val subsolarLatDeg = Math.toDegrees(asin(sinDecl.coerceIn(-1.0, 1.0)))

            return Mars24SolarState(
                msd = msd,
                mtcHours = mtcHours,
                lsDeg = lsDeg,
                subsolarLatDeg = subsolarLatDeg,
                subsolarLonEastDeg = subsolarLonEastDeg,
            )
        }

        /**
         * Delegates to [MarsCoordinates.planetocentricToUnitSphere] for exact `SphereMesh` UV match.
         */
        fun planetocentricToUnitSphere(
            latDeg: Float,
            lonEastDeg: Float,
            out: FloatArray = FloatArray(3),
        ): FloatArray = MarsCoordinates.planetocentricToUnitSphere(latDeg, lonEastDeg, out)

        private fun computeMoonOrbit(
            epochMillis: Long,
            id: String,
            nameRu: String,
            nameEn: String,
            semiMajorMarsRadii: Float,
            periodSec: Double,
            eccentricity: Double,
            inclinationRad: Double,
            nodeRad: Double,
            meanAnomalyAtJ2000Rad: Double,
            meanRadiusMarsRadii: Float,
        ): MarsMoonState {
            val secondsSinceJ2000 = (epochMillis / 1000.0) - ((J2000_JD - UNIX_EPOCH_JD) * SECONDS_PER_DAY)
            val meanMotion = (2.0 * PI) / periodSec
            val meanAnomaly = positiveMod(meanAnomalyAtJ2000Rad + meanMotion * secondsSinceJ2000, 2.0 * PI)

            var eccAnom = meanAnomaly + eccentricity * sin(meanAnomaly)
            repeat(4) {
                val delta = (eccAnom - eccentricity * sin(eccAnom) - meanAnomaly) /
                    (1.0 - eccentricity * cos(eccAnom))
                eccAnom -= delta
            }

            val a = semiMajorMarsRadii.toDouble()
            val xOrb = a * (cos(eccAnom) - eccentricity)
            val zOrb = a * sqrt(1.0 - eccentricity * eccentricity) * sin(eccAnom)

            val cosI = cos(inclinationRad)
            val sinI = sin(inclinationRad)
            val cosN = cos(nodeRad)
            val sinN = sin(nodeRad)

            // Tilt around orbital X, then rotate ascending node around Mars +Y polar axis.
            val yTilted = zOrb * sinI
            val zTilted = zOrb * cosI

            val posX = xOrb * cosN + zTilted * sinN
            val posY = yTilted
            val posZ = -xOrb * sinN + zTilted * cosN

            // Tidally locked: major axis points directly back toward Mars center.
            val spinAngleRad = atan2(-posX, -posZ).toFloat()

            return MarsMoonState(
                id = id,
                nameRu = nameRu,
                nameEn = nameEn,
                posMarsRadiiX = posX.toFloat(),
                posMarsRadiiY = posY.toFloat(),
                posMarsRadiiZ = posZ.toFloat(),
                meanRadiusMarsRadii = meanRadiusMarsRadii,
                orbitSemiMajorMarsRadii = semiMajorMarsRadii,
                orbitInclinationRad = inclinationRad.toFloat(),
                orbitNodeRad = nodeRad.toFloat(),
                spinAngleRad = spinAngleRad,
            )
        }

        private fun normalize360(deg: Double): Double = positiveMod(deg, 360.0)

        private fun normalizeSigned180(deg: Double): Double {
            var wrapped = ((deg % 360.0) + 540.0) % 360.0 - 180.0
            if (wrapped == -180.0 && deg > 0.0) wrapped = 180.0
            return wrapped
        }

        private fun positiveMod(value: Double, mod: Double): Double {
            val r = value % mod
            return if (r < 0.0) r + mod else r
        }
    }
}
