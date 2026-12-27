package com.ecosystem.earthwallpaper.astronomy

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Observer-local horizontal coordinate (`altDeg` in `[-90, +90]`, `azDeg` in `[0, 360)`
 * measured clockwise from North: `0° = N`, `90° = E`, `180° = S`, `270° = W`).
 */
data class HorizontalCoord(
    val altDeg: Double,
    val azDeg: Double,
)

/**
 * Pure JVM sidereal time, Lieske J2000-to-date precession, and horizontal coordinate transformer.
 *
 * Equatorial unit vector convention matches `SphereMesh` and `SceneFrameState`:
 * `v_eq = (cos(dec) * sin(ra), sin(dec), cos(dec) * cos(ra))` where `+Y` is North Celestial Pole
 * and `+Z` is Vernal Equinox.
 *
 * Horizontal right-handed OpenGL frame convention:
 * `(+X = East, +Y = Up/Zenith, +Z = South, -Z = North)`.
 */
class SiderealTimeCalculator {

    private var cachedPrecessionMinuteBucket: Long = Long.MIN_VALUE
    private val cachedPrecessionMatrix = FloatArray(9)

    /**
     * Returns the Lieske (1977) J2000-to-mean-equinox-of-date 3x3 orthogonal precession matrix
     * (row-major, determinant `+1`) in our `(eqX, eqY, eqZ)` basis, cached per UTC minute.
     */
    fun precessionMatrixJ2000ToDate(epochMillis: Long): FloatArray {
        val minuteBucket = Math.floorDiv(epochMillis, MILLIS_PER_MINUTE)
        if (minuteBucket != cachedPrecessionMinuteBucket) {
            val t = julianCenturiesFromJ2000(minuteBucket * MILLIS_PER_MINUTE)
            computeLieskePrecessionRowMajor(t, cachedPrecessionMatrix)
            cachedPrecessionMinuteBucket = minuteBucket
        }
        return cachedPrecessionMatrix.copyOf()
    }

    /**
     * Writes the 16-element column-major OpenGL 4x4 transformation matrix [outMatrix]
     * (`J2000 equatorial` -> `observer horizontal (+X=East, +Y=Up, +Z=South)`).
     */
    fun fillEqToHorizontalMatrix(
        epochMillis: Long,
        latDeg: Float,
        lonDeg: Float,
        outMatrix: FloatArray,
        includePrecession: Boolean = true,
    ) {
        require(outMatrix.size >= 16) { "outMatrix must have at least 16 floats" }
        val minuteBucket = Math.floorDiv(epochMillis, MILLIS_PER_MINUTE)
        if (includePrecession && minuteBucket != cachedPrecessionMinuteBucket) {
            val t = julianCenturiesFromJ2000(minuteBucket * MILLIS_PER_MINUTE)
            computeLieskePrecessionRowMajor(t, cachedPrecessionMatrix)
            cachedPrecessionMinuteBucket = minuteBucket
        }

        val lmstRad = computeLmstRad(epochMillis, lonDeg.toDouble())
        val latRad = Math.toRadians(latDeg.toDouble().coerceIn(-90.0, 90.0))

        val sinL = sin(lmstRad)
        val cosL = cos(lmstRad)
        val sinPhi = sin(latRad)
        val cosPhi = cos(latRad)

        // Row-major 3x3 R_hor: maps of-date equatorial (eqX, eqY, eqZ) to (X_east, Y_up, Z_south).
        val r00 = cosL
        val r01 = 0.0
        val r02 = -sinL

        val r10 = cosPhi * sinL
        val r11 = sinPhi
        val r12 = cosPhi * cosL

        val r20 = sinPhi * sinL
        val r21 = -cosPhi
        val r22 = sinPhi * cosL

        val m00: Double
        val m01: Double
        val m02: Double
        val m10: Double
        val m11: Double
        val m12: Double
        val m20: Double
        val m21: Double
        val m22: Double

        if (includePrecession) {
            val p = cachedPrecessionMatrix
            val p00 = p[0].toDouble()
            val p01 = p[1].toDouble()
            val p02 = p[2].toDouble()
            val p10 = p[3].toDouble()
            val p11 = p[4].toDouble()
            val p12 = p[5].toDouble()
            val p20 = p[6].toDouble()
            val p21 = p[7].toDouble()
            val p22 = p[8].toDouble()

            m00 = r00 * p00 + r01 * p10 + r02 * p20
            m01 = r00 * p01 + r01 * p11 + r02 * p21
            m02 = r00 * p02 + r01 * p12 + r02 * p22

            m10 = r10 * p00 + r11 * p10 + r12 * p20
            m11 = r10 * p01 + r11 * p11 + r12 * p21
            m12 = r10 * p02 + r11 * p12 + r12 * p22

            m20 = r20 * p00 + r21 * p10 + r22 * p20
            m21 = r20 * p01 + r21 * p11 + r22 * p21
            m22 = r20 * p02 + r21 * p12 + r22 * p22
        } else {
            m00 = r00
            m01 = r01
            m02 = r02
            m10 = r10
            m11 = r11
            m12 = r12
            m20 = r20
            m21 = r21
            m22 = r22
        }

        // OpenGL column-major 4x4 layout: out[col * 4 + row]
        outMatrix[0] = m00.toFloat()
        outMatrix[1] = m10.toFloat()
        outMatrix[2] = m20.toFloat()
        outMatrix[3] = 0f

        outMatrix[4] = m01.toFloat()
        outMatrix[5] = m11.toFloat()
        outMatrix[6] = m21.toFloat()
        outMatrix[7] = 0f

        outMatrix[8] = m02.toFloat()
        outMatrix[9] = m12.toFloat()
        outMatrix[10] = m22.toFloat()
        outMatrix[11] = 0f

        outMatrix[12] = 0f
        outMatrix[13] = 0f
        outMatrix[14] = 0f
        outMatrix[15] = 1f
    }

    fun buildEqToHorizontalMatrix(
        epochMillis: Long,
        latDeg: Float,
        lonDeg: Float,
        includePrecession: Boolean = true,
    ): FloatArray {
        val matrix = FloatArray(16)
        fillEqToHorizontalMatrix(epochMillis, latDeg, lonDeg, matrix, includePrecession)
        return matrix
    }

    companion object {
        private const val UNIX_EPOCH_JD = 2_440_587.5
        private const val J2000_JD = 2_451_545.0
        private const val DAYS_PER_JULIAN_CENTURY = 36_525.0
        private const val MILLIS_PER_DAY = 86_400_000.0
        private const val MILLIS_PER_MINUTE = 60_000L
        private const val ARCSEC_TO_RAD = Math.PI / (180.0 * 3600.0)

        fun julianDateUtc(epochMillis: Long): Double =
            UNIX_EPOCH_JD + epochMillis.toDouble() / MILLIS_PER_DAY

        fun julianCenturiesFromJ2000(epochMillis: Long): Double =
            (julianDateUtc(epochMillis) - J2000_JD) / DAYS_PER_JULIAN_CENTURY

        /**
         * Computes Greenwich Mean Sidereal Time in degrees `[0, 360)` using the IAU 2006
         * Earth Rotation Angle + precession-in-RA polynomial (Capitaine et al., 2003).
         */
        fun computeGmstDeg(epochMillis: Long): Double {
            val jd = julianDateUtc(epochMillis)
            val d = jd - J2000_JD
            val t = d / DAYS_PER_JULIAN_CENTURY

            val eraDeg = normalizeDegrees360(
                360.0 * (0.7790572732640 + 1.00273781191135448 * d),
            )
            val precessionInRaArcsec = 0.014506 +
                4612.156534 * t +
                1.3915817 * t * t -
                0.00000044 * t * t * t -
                0.000029956 * t * t * t * t -
                0.0000000368 * t * t * t * t * t
            return normalizeDegrees360(eraDeg + precessionInRaArcsec / 3600.0)
        }

        fun computeGmstRad(epochMillis: Long): Double =
            Math.toRadians(computeGmstDeg(epochMillis))

        fun computeLmstDeg(epochMillis: Long, lonDeg: Double): Double =
            normalizeDegrees360(computeGmstDeg(epochMillis) + lonDeg)

        fun computeLmstRad(epochMillis: Long, lonDeg: Double): Double =
            Math.toRadians(computeLmstDeg(epochMillis, lonDeg))

        /**
         * Converts J2000 `(raHours, decDeg)` to unit equatorial coordinates
         * `(eqX = cos(dec)*sin(ra), eqY = sin(dec), eqZ = cos(dec)*cos(ra))`.
         */
        fun raDecToEquatorialUnit(raHours: Double, decDeg: Double): FloatArray {
            val raRad = Math.toRadians(raHours * 15.0)
            val decRad = Math.toRadians(decDeg)
            val cosDec = cos(decRad)
            val rawX = cosDec * sin(raRad)
            val rawY = sin(decRad)
            val rawZ = cosDec * cos(raRad)
            val len = sqrt(rawX * rawX + rawY * rawY + rawZ * rawZ).coerceAtLeast(1e-12)
            return floatArrayOf(
                (rawX / len).toFloat(),
                (rawY / len).toFloat(),
                (rawZ / len).toFloat(),
            )
        }

        /**
         * Pure JVM conversion from J2000 `(raHours, decDeg)` to observer horizontal
         * `HorizontalCoord(altDeg, azDeg)` using Lieske precession and IAU 2006 GMST/LMST.
         */
        fun equatorialToHorizontal(
            raHours: Double,
            decDeg: Double,
            latDeg: Double,
            lonDeg: Double,
            epochMillis: Long,
        ): HorizontalCoord {
            val t = julianCenturiesFromJ2000(epochMillis)
            val p = FloatArray(9)
            computeLieskePrecessionRowMajor(t, p)

            val eqJ2000 = raDecToEquatorialUnit(raHours, decDeg)
            val ex = p[0] * eqJ2000[0].toDouble() + p[1] * eqJ2000[1].toDouble() + p[2] * eqJ2000[2].toDouble()
            val ey = p[3] * eqJ2000[0].toDouble() + p[4] * eqJ2000[1].toDouble() + p[5] * eqJ2000[2].toDouble()
            val ez = p[6] * eqJ2000[0].toDouble() + p[7] * eqJ2000[1].toDouble() + p[8] * eqJ2000[2].toDouble()

            val lmstRad = computeLmstRad(epochMillis, lonDeg)
            val latRad = Math.toRadians(latDeg.coerceIn(-90.0, 90.0))

            val sinL = sin(lmstRad)
            val cosL = cos(lmstRad)
            val sinPhi = sin(latRad)
            val cosPhi = cos(latRad)

            val xEast = ex * cosL - ez * sinL
            val yUp = ey * sinPhi + (ex * sinL + ez * cosL) * cosPhi
            val zSouth = -ey * cosPhi + (ex * sinL + ez * cosL) * sinPhi

            val altDeg = Math.toDegrees(asin(yUp.coerceIn(-1.0, 1.0)))
            val azDeg = normalizeDegrees360(Math.toDegrees(atan2(xEast, -zSouth)))
            return HorizontalCoord(altDeg = altDeg, azDeg = azDeg)
        }

        internal fun computeLieskePrecessionRowMajor(t: Double, out3x3: FloatArray) {
            val t2 = t * t
            val t3 = t2 * t
            val zeta = (2306.2181 * t + 0.30188 * t2 + 0.017998 * t3) * ARCSEC_TO_RAD
            val z = (2306.2181 * t + 1.09468 * t2 + 0.018203 * t3) * ARCSEC_TO_RAD
            val theta = (2004.3109 * t - 0.42665 * t2 - 0.041833 * t3) * ARCSEC_TO_RAD

            val sinZeta = sin(zeta)
            val cosZeta = cos(zeta)
            val sinZ = sin(z)
            val cosZ = cos(z)
            val sinTheta = sin(theta)
            val cosTheta = cos(theta)

            // Standard astronomy (X=eqZ, Y=eqX, Z=eqY) Lieske matrix P_astro = R_z(-z) * R_y(theta) * R_z(-zeta)
            val p00 = cosZeta * cosTheta * cosZ - sinZeta * sinZ
            val p01 = -sinZeta * cosTheta * cosZ - cosZeta * sinZ
            val p02 = -sinTheta * cosZ

            val p10 = cosZeta * cosTheta * sinZ + sinZeta * cosZ
            val p11 = -sinZeta * cosTheta * sinZ + cosZeta * cosZ
            val p12 = -sinTheta * sinZ

            val p20 = cosZeta * sinTheta
            val p21 = -sinZeta * sinTheta
            val p22 = cosTheta

            // Permute from (X_astro, Y_astro, Z_astro) -> (eqX=Y_astro, eqY=Z_astro, eqZ=X_astro)
            out3x3[0] = p11.toFloat()
            out3x3[1] = p12.toFloat()
            out3x3[2] = p10.toFloat()

            out3x3[3] = p21.toFloat()
            out3x3[4] = p22.toFloat()
            out3x3[5] = p20.toFloat()

            out3x3[6] = p01.toFloat()
            out3x3[7] = p02.toFloat()
            out3x3[8] = p00.toFloat()
        }

        internal fun normalizeDegrees360(deg: Double): Double {
            var wrapped = deg % 360.0
            if (wrapped < 0.0) wrapped += 360.0
            return if (wrapped >= 360.0) wrapped - 360.0 else wrapped
        }
    }
}
