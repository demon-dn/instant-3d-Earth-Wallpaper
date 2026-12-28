package com.ecosystem.earthwallpaper.satellites

import com.ecosystem.earthwallpaper.astronomy.SiderealTimeCalculator
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** State vector in the True Equator, Mean Equinox (TEME) inertial frame (`km`, `km/s`). */
data class TemeStateVector(
    val rXKm: Double,
    val rYKm: Double,
    val rZKm: Double,
    val vXKmPerSec: Double,
    val vYKmPerSec: Double,
    val vZKmPerSec: Double,
)

/** Geodetic WGS-84 coordinates (`latRad`, `lonEastRad` in `[-pi, +pi]`, `altKm`). */
data class GeodeticCoord(
    val latRad: Double,
    val lonEastRad: Double,
    val altKm: Double,
)

/**
 * Precomputed near-Earth Vallado 2006 SGP4 initialization state (AIAA 2006-6753, WGS-72).
 */
class Sgp4Elements private constructor(
    val stationId: StationId,
    val noradId: Int,
    val epochUtcMillis: Long,
    val bstar: Double,
    val inclinationRad: Double,
    val raanRad: Double,
    val eccentricity: Double,
    val argPerigeeRad: Double,
    val meanAnomalyRad: Double,
    val meanMotionRadPerMin: Double,
    internal val n0dp: Double,
    internal val a0dp: Double,
    internal val isSimpleDrag: Boolean,
    internal val cosio: Double,
    internal val sinio: Double,
    internal val con41: Double,
    internal val x1mth2: Double,
    internal val x7thm1: Double,
    internal val aycof: Double,
    internal val xlcof: Double,
    internal val c1: Double,
    internal val c4: Double,
    internal val c5: Double,
    internal val d2: Double,
    internal val d3: Double,
    internal val d4: Double,
    internal val delmo: Double,
    internal val eta: Double,
    internal val omgcof: Double,
    internal val sinmao: Double,
    internal val t2cof: Double,
    internal val t3cof: Double,
    internal val t4cof: Double,
    internal val t5cof: Double,
    internal val xmcof: Double,
    internal val mdot: Double,
    internal val argpdot: Double,
    internal val nodedot: Double,
    internal val nodcf: Double,
) {
    companion object {
        fun fromTle(record: TleRecord): Sgp4Elements? {
            val l1 = record.line1
            val l2 = record.line2
            if (l1.length < TleParser.TLE_LINE_LENGTH || l2.length < TleParser.TLE_LINE_LENGTH) {
                return null
            }

            val bstar = parseAssumedDecimalExp(l1.substring(53, 61)) ?: return null
            val inclDeg = l2.substring(8, 16).trim().toDoubleOrNull() ?: return null
            val raanDeg = l2.substring(17, 25).trim().toDoubleOrNull() ?: return null
            val eccStr = l2.substring(26, 33).trim()
            val ecco = ("0.$eccStr").toDoubleOrNull() ?: return null
            val argpDeg = l2.substring(34, 42).trim().toDoubleOrNull() ?: return null
            val maDeg = l2.substring(43, 51).trim().toDoubleOrNull() ?: return null
            val revPerDay = l2.substring(52, 63).trim().toDoubleOrNull() ?: return null

            if (!bstar.isFinite() || !ecco.isFinite() || ecco < 0.0 || ecco >= 0.999 || revPerDay <= 0.0) {
                return null
            }

            val inclo = Math.toRadians(inclDeg)
            val nodeo = Math.toRadians(raanDeg)
            val argpo = Math.toRadians(argpDeg)
            val mo = Math.toRadians(maDeg)
            val noKozai = revPerDay * TWO_PI / MINUTES_PER_DAY

            // Recover original (un-Kozai) mean motion and semi-major axis (Vallado 2006 initl).
            val a1 = (Sgp4Propagator.WGS72_XKE / noKozai).pow(TWO_THIRDS)
            val cosio = cos(inclo)
            val cosio2 = cosio * cosio
            val eccsq = ecco * ecco
            val omeosq = 1.0 - eccsq
            val rteosq = sqrt(omeosq)
            val d1 = 0.75 * Sgp4Propagator.WGS72_J2 * (3.0 * cosio2 - 1.0) / (rteosq * omeosq)
            var del = d1 / (a1 * a1)
            val adel = a1 * (1.0 - del * del - del * (1.0 / 3.0 + 134.0 * del * del / 81.0))
            del = d1 / (adel * adel)
            val n0dp = noKozai / (1.0 + del)
            val a0dp = (Sgp4Propagator.WGS72_XKE / n0dp).pow(TWO_THIRDS)
            if (!a0dp.isFinite() || a0dp <= 0.95) return null

            val sinio = sin(inclo)
            val po = a0dp * omeosq
            val con42 = 1.0 - 5.0 * cosio2
            val con41 = -con42 - cosio2 - cosio2
            val pinvsq = 1.0 / (po * po)

            val temp1 = 1.5 * Sgp4Propagator.WGS72_J2 * pinvsq * n0dp
            val temp2 = 0.5 * temp1 * Sgp4Propagator.WGS72_J2 * pinvsq
            val temp3 = -0.46875 * Sgp4Propagator.WGS72_J4 * pinvsq * pinvsq * n0dp

            val cosio4 = cosio2 * cosio2
            val mdot = n0dp +
                0.5 * temp1 * rteosq * con41 +
                0.0625 * temp2 * rteosq * (13.0 - 78.0 * cosio2 + 137.0 * cosio4)
            val argpdot = -0.5 * temp1 * con42 +
                0.0625 * temp2 * (7.0 - 114.0 * cosio2 + 395.0 * cosio4) +
                temp3 * (3.0 - 36.0 * cosio2 + 49.0 * cosio4)
            val xhdot1 = -temp1 * cosio
            val nodedot = xhdot1 +
                (0.5 * temp2 * (4.0 - 19.0 * cosio2) + 2.0 * temp3 * (3.0 - 7.0 * cosio2)) * cosio

            // Perigee height check for atmospheric density fit parameters (s, q0 - s).
            val rp = a0dp * (1.0 - ecco)
            if (rp < 1.0) return null
            val perigeKm = (rp - 1.0) * Sgp4Propagator.WGS72_RADIUS_EARTH_KM
            var sFour = S_DEFAULT
            var qzms24 = QZMS24_DEFAULT
            if (perigeKm < 156.0) {
                val sStarKm = if (perigeKm <= 98.0) 20.0 else perigeKm - 78.0
                val qzms2t = (120.0 - sStarKm) / Sgp4Propagator.WGS72_RADIUS_EARTH_KM
                qzms24 = qzms2t * qzms2t * qzms2t * qzms2t
                sFour = sStarKm / Sgp4Propagator.WGS72_RADIUS_EARTH_KM + 1.0
            }

            val tsi = 1.0 / (a0dp - sFour)
            val eta = a0dp * ecco * tsi
            val etasq = eta * eta
            val eeta = ecco * eta
            val psisq = abs(1.0 - etasq)
            val tsi2 = tsi * tsi
            val coef = qzms24 * tsi2 * tsi2
            val coef1 = coef / psisq.pow(3.5)

            val cc2 = coef1 * n0dp * (
                a0dp * (1.0 + 1.5 * etasq + eeta * (4.0 + etasq)) +
                    0.375 * Sgp4Propagator.WGS72_J2 * tsi / psisq * con41 *
                    (8.0 + 3.0 * etasq * (8.0 + etasq))
                )
            val c1 = bstar * cc2
            val cc3 = if (ecco > 1.0e-4) {
                -2.0 * coef * tsi * J3_OVER_J2 * n0dp * sinio / ecco
            } else {
                0.0
            }
            val x1mth2 = 1.0 - cosio2
            val c4 = 2.0 * n0dp * coef1 * a0dp * omeosq * (
                eta * (2.0 + 0.5 * etasq) +
                    ecco * (0.5 + 2.0 * etasq) -
                    Sgp4Propagator.WGS72_J2 * tsi / (a0dp * psisq) * (
                        -3.0 * con41 * (1.0 - 2.0 * eeta + etasq * (1.5 - 0.5 * eeta)) +
                            0.75 * x1mth2 * (2.0 * etasq - eeta * (1.0 + etasq)) * cos(2.0 * argpo)
                        )
                )
            val c5 = 2.0 * coef1 * a0dp * omeosq * (1.0 + 2.75 * (etasq + eeta) + eeta * etasq)

            val omgcof = bstar * cc3 * cos(argpo)
            val xmcof = if (ecco > 1.0e-4) -TWO_THIRDS * coef * bstar / eeta else 0.0
            val nodcf = 3.5 * omeosq * xhdot1 * c1
            val t2cof = 1.5 * c1
            val xlcof = if (abs(cosio + 1.0) > 1.5e-12) {
                -0.25 * J3_OVER_J2 * sinio * (3.0 + 5.0 * cosio) / (1.0 + cosio)
            } else {
                -0.25 * J3_OVER_J2 * sinio * (3.0 + 5.0 * cosio) / 1.5e-12
            }
            val aycof = -0.5 * J3_OVER_J2 * sinio
            val delmotemp = 1.0 + eta * cos(mo)
            val delmo = delmotemp * delmotemp * delmotemp
            val sinmao = sin(mo)
            val x7thm1 = 7.0 * cosio2 - 1.0

            val isSimple = rp < (220.0 / Sgp4Propagator.WGS72_RADIUS_EARTH_KM + 1.0)
            var d2 = 0.0
            var d3 = 0.0
            var d4 = 0.0
            var t3cof = 0.0
            var t4cof = 0.0
            var t5cof = 0.0
            if (!isSimple) {
                val c1sq = c1 * c1
                d2 = 4.0 * a0dp * tsi * c1sq
                val temp = d2 * tsi * c1 / 3.0
                d3 = (17.0 * a0dp + sFour) * temp
                d4 = 0.5 * temp * a0dp * tsi * (221.0 * a0dp + 31.0 * sFour) * c1
                t3cof = d2 + 2.0 * c1sq
                t4cof = 0.25 * (3.0 * d3 + c1 * (12.0 * d2 + 10.0 * c1sq))
                t5cof = 0.2 * (3.0 * d4 + 12.0 * c1 * d3 + 6.0 * d2 * d2 + 15.0 * c1sq * (2.0 * d2 + c1sq))
            }

            return Sgp4Elements(
                stationId = record.stationId,
                noradId = record.noradId,
                epochUtcMillis = record.epochUtcMillis,
                bstar = bstar,
                inclinationRad = inclo,
                raanRad = nodeo,
                eccentricity = ecco,
                argPerigeeRad = argpo,
                meanAnomalyRad = mo,
                meanMotionRadPerMin = noKozai,
                n0dp = n0dp,
                a0dp = a0dp,
                isSimpleDrag = isSimple,
                cosio = cosio,
                sinio = sinio,
                con41 = con41,
                x1mth2 = x1mth2,
                x7thm1 = x7thm1,
                aycof = aycof,
                xlcof = xlcof,
                c1 = c1,
                c4 = c4,
                c5 = c5,
                d2 = d2,
                d3 = d3,
                d4 = d4,
                delmo = delmo,
                eta = eta,
                omgcof = omgcof,
                sinmao = sinmao,
                t2cof = t2cof,
                t3cof = t3cof,
                t4cof = t4cof,
                t5cof = t5cof,
                xmcof = xmcof,
                mdot = mdot,
                argpdot = argpdot,
                nodedot = nodedot,
                nodcf = nodcf,
            )
        }

        internal fun parseAssumedDecimalExp(field: String): Double? {
            val trimmed = field.trim()
            if (trimmed.isEmpty()) return 0.0
            val sign: Double
            val rest: String
            when (trimmed[0]) {
                '-' -> {
                    sign = -1.0
                    rest = trimmed.substring(1).trim()
                }
                '+' -> {
                    sign = 1.0
                    rest = trimmed.substring(1).trim()
                }
                else -> {
                    sign = 1.0
                    rest = trimmed
                }
            }
            if (rest.isEmpty()) return 0.0
            var expIdx = -1
            for (i in rest.length - 1 downTo 1) {
                val c = rest[i]
                if (c == '+' || c == '-') {
                    expIdx = i
                    break
                }
            }
            return if (expIdx > 0) {
                val mantissa = ("0." + rest.substring(0, expIdx).trim()).toDoubleOrNull() ?: return null
                val exp = rest.substring(expIdx).trim().toIntOrNull() ?: return null
                sign * mantissa * 10.0.pow(exp.toDouble())
            } else {
                val mantissa = ("0.$rest").toDoubleOrNull() ?: return null
                sign * mantissa
            }
        }

        private const val TWO_PI = Math.PI * 2.0
        private const val TWO_THIRDS = 2.0 / 3.0
        private const val MINUTES_PER_DAY = 1440.0
        private const val J3_OVER_J2 = Sgp4Propagator.WGS72_J3 / Sgp4Propagator.WGS72_J2
        private const val S_DEFAULT = 78.0 / Sgp4Propagator.WGS72_RADIUS_EARTH_KM + 1.0
        private val QZMS24_DEFAULT =
            ((120.0 - 78.0) / Sgp4Propagator.WGS72_RADIUS_EARTH_KM).pow(4.0)
    }
}

/**
 * Pure Kotlin near-Earth SGP4 propagator (Vallado, Crawford, Hujsak & Kelso, AIAA 2006-6753),
 * TEME -> IAU GMST -> ECEF -> WGS-84 Bowring geodetic -> Earth `SphereMesh` local frame.
 */
object Sgp4Propagator {

    // WGS-72 gravity model constants (Vallado 2006 standard SGP4)
    const val WGS72_MU_KM3_S2: Double = 398600.8
    const val WGS72_RADIUS_EARTH_KM: Double = 6378.135
    const val WGS72_XKE: Double = 0.07436691613317342
    const val WGS72_J2: Double = 0.001082616
    const val WGS72_J3: Double = -0.00000253881
    const val WGS72_J4: Double = -0.00000165597
    private const val VKMPERSEC: Double = WGS72_RADIUS_EARTH_KM * WGS72_XKE / 60.0

    // WGS-84 ellipsoid & Earth rotation constants
    const val EARTH_EQUATORIAL_RADIUS_KM: Double = 6378.137
    private const val WGS84_FLATTENING: Double = 1.0 / 298.257223563
    private const val WGS84_POLAR_RADIUS_KM: Double = EARTH_EQUATORIAL_RADIUS_KM * (1.0 - WGS84_FLATTENING)
    private const val WGS84_E2: Double = WGS84_FLATTENING * (2.0 - WGS84_FLATTENING)
    private const val WGS84_EP2: Double = WGS84_E2 / (1.0 - WGS84_E2)
    private const val EARTH_OMEGA_RAD_S: Double = 7.2921150e-5

    // Protective clamps
    const val MAX_DRAG_WINDOW_MINUTES: Double = 60.0 * 1440.0 // 60 days
    private const val MIN_LEO_ALT_KM: Double = 120.0
    private const val MAX_LEO_ALT_KM: Double = 2000.0
    private const val SHADOW_UMBRA_EDGE: Float = 0.985f
    private const val SHADOW_PENUMBRA_EDGE: Float = 1.020f
    private const val TWO_PI: Double = Math.PI * 2.0
    private const val TWO_THIRDS: Double = 2.0 / 3.0

    /**
     * Propagates [elements] by [tMinutes] from TLE epoch in the TEME inertial frame (`km`, `km/s`).
     * Returns `null` safely if the orbit decays or becomes non-finite.
     */
    fun propagateTeme(elements: Sgp4Elements, tMinutes: Double): TemeStateVector? {
        if (!tMinutes.isFinite() || elements.n0dp <= 0.0) return null

        // Clamp secular drag growth beyond +-60 days so long-offline bundled TLEs remain stable.
        val tDrag = tMinutes.coerceIn(-MAX_DRAG_WINDOW_MINUTES, MAX_DRAG_WINDOW_MINUTES)

        val xmdf = elements.meanAnomalyRad + elements.mdot * tMinutes
        val argpdf = elements.argPerigeeRad + elements.argpdot * tMinutes
        val nodedf = elements.raanRad + elements.nodedot * tMinutes
        var argpm = argpdf
        var mm = xmdf
        val tDrag2 = tDrag * tDrag
        var nodem = nodedf + elements.nodcf * tDrag2
        var tempa = 1.0 - elements.c1 * tDrag
        var tempe = elements.bstar * elements.c4 * tDrag
        var templ = elements.t2cof * tDrag2

        if (!elements.isSimpleDrag) {
            val delomg = elements.omgcof * tDrag
            val delmtemp = 1.0 + elements.eta * cos(xmdf)
            val delm = elements.xmcof * (delmtemp * delmtemp * delmtemp - elements.delmo)
            val temp = delomg + delm
            mm = xmdf + temp
            argpm = argpdf - temp
            val tDrag3 = tDrag2 * tDrag
            val tDrag4 = tDrag3 * tDrag
            tempa = tempa - elements.d2 * tDrag2 - elements.d3 * tDrag3 - elements.d4 * tDrag4
            tempe += elements.bstar * elements.c5 * (sin(mm) - elements.sinmao)
            templ += elements.t3cof * tDrag3 + tDrag4 * (elements.t4cof + tDrag * elements.t5cof)
        }

        if (tempa <= 0.0) return null
        val am = (WGS72_XKE / elements.n0dp).pow(TWO_THIRDS) * tempa * tempa
        if (!am.isFinite() || am < 0.95) return null
        val nm = WGS72_XKE / am.pow(1.5)
        var em = elements.eccentricity - tempe
        if (!em.isFinite() || em >= 1.0 || em < -0.001) return null
        if (em < 1.0e-6) em = 1.0e-6

        mm += elements.n0dp * templ
        var xlm = mm + argpm + nodem
        nodem = fmod2p(nodem)
        argpm = fmod2p(argpm)
        xlm = fmod2p(xlm)
        mm = fmod2p(xlm - argpm - nodem)

        // Long-period periodics
        val axnl = em * cos(argpm)
        val invP = 1.0 / (am * (1.0 - em * em))
        val aynl = em * sin(argpm) + invP * elements.aycof
        val xl = mm + argpm + nodem + invP * elements.xlcof * axnl

        // Solve Kepler's equation for E + omega
        val u = fmod2p(xl - nodem)
        var eo1 = u
        var ktr = 0
        while (ktr < 10) {
            val sineo1 = sin(eo1)
            val coseo1 = cos(eo1)
            val denom = 1.0 - coseo1 * axnl - sineo1 * aynl
            if (abs(denom) < 1.0e-12) break
            val rawDelta = (u - aynl * coseo1 + axnl * sineo1 - eo1) / denom
            val delta = rawDelta.coerceIn(-0.95, 0.95)
            eo1 += delta
            if (abs(delta) < 1.0e-12) break
            ktr++
        }

        val sineo1 = sin(eo1)
        val coseo1 = cos(eo1)
        val ecose = axnl * coseo1 + aynl * sineo1
        val esine = axnl * sineo1 - aynl * coseo1
        val el2 = axnl * axnl + aynl * aynl
        val pl = am * (1.0 - el2)
        if (pl <= 0.0) return null

        val rl = am * (1.0 - ecose)
        if (rl <= 0.0) return null
        val rdotl = sqrt(am) * esine / rl
        val rvdotl = sqrt(pl) / rl
        val betal = sqrt(1.0 - el2)
        val temp = esine / (1.0 + betal)
        val sinu = am / rl * (sineo1 - aynl - axnl * temp)
        val cosu = am / rl * (coseo1 - axnl + aynl * temp)
        var su = atan2(sinu, cosu)
        val sin2u = (cosu + cosu) * sinu
        val cos2u = 1.0 - 2.0 * sinu * sinu
        val invPl = 1.0 / pl
        val temp1 = 0.5 * WGS72_J2 * invPl
        val temp2 = temp1 * invPl

        // Short-period periodics
        val mrt = rl * (1.0 - 1.5 * temp2 * betal * elements.con41) +
            0.5 * temp1 * elements.x1mth2 * cos2u
        if (!mrt.isFinite() || mrt < 1.0) return null

        su -= 0.25 * temp2 * elements.x7thm1 * sin2u
        val xnode = nodem + 1.5 * temp2 * elements.cosio * sin2u
        val xinc = elements.inclinationRad + 1.5 * temp2 * elements.cosio * elements.sinio * cos2u
        val mvt = rdotl - nm * temp1 * elements.x1mth2 * sin2u / WGS72_XKE
        val rvdot = rvdotl + nm * temp1 * (elements.x1mth2 * cos2u + 1.5 * elements.con41) / WGS72_XKE

        val sinsu = sin(su)
        val cossu = cos(su)
        val snod = sin(xnode)
        val cnod = cos(xnode)
        val sini = sin(xinc)
        val cosi = cos(xinc)
        val xmx = -snod * cosi
        val xmy = cnod * cosi

        val ux = xmx * sinsu + cnod * cossu
        val uy = xmy * sinsu + snod * cossu
        val uz = sini * sinsu
        val vx = xmx * cossu - cnod * sinsu
        val vy = xmy * cossu - snod * sinsu
        val vz = sini * cossu

        val rKm = mrt * WGS72_RADIUS_EARTH_KM
        val rx = rKm * ux
        val ry = rKm * uy
        val rz = rKm * uz
        val vrx = VKMPERSEC * (mvt * ux + rvdot * vx)
        val vry = VKMPERSEC * (mvt * uy + rvdot * vy)
        val vrz = VKMPERSEC * (mvt * uz + rvdot * vz)

        if (!rx.isFinite() || !ry.isFinite() || !rz.isFinite() ||
            !vrx.isFinite() || !vry.isFinite() || !vrz.isFinite()
        ) {
            return null
        }
        return TemeStateVector(rx, ry, rz, vrx, vry, vrz)
    }

    /** WGS-84 Bowring 2-step iteration (`< 1 mm` precision, pole-safe). */
    fun ecefToGeodeticWgs84(xKm: Double, yKm: Double, zKm: Double): GeodeticCoord {
        val lonEastRad = atan2(yKm, xKm)
        val p = sqrt(xKm * xKm + yKm * yKm)
        var beta = atan2(EARTH_EQUATORIAL_RADIUS_KM * zKm, WGS84_POLAR_RADIUS_KM * p)
        var latRad = 0.0
        repeat(2) {
            val sinB = sin(beta)
            val cosB = cos(beta)
            latRad = atan2(
                zKm + WGS84_EP2 * WGS84_POLAR_RADIUS_KM * sinB * sinB * sinB,
                p - WGS84_E2 * EARTH_EQUATORIAL_RADIUS_KM * cosB * cosB * cosB,
            )
            beta = atan2((1.0 - WGS84_FLATTENING) * sin(latRad), cos(latRad))
        }
        val sinLat = sin(latRad)
        val cosLat = cos(latRad)
        val n = EARTH_EQUATORIAL_RADIUS_KM / sqrt(1.0 - WGS84_E2 * sinLat * sinLat)
        val altKm = p * cosLat + (zKm + WGS84_E2 * n * sinLat) * sinLat - n
        return GeodeticCoord(latRad = latRad, lonEastRad = lonEastRad, altKm = altKm)
    }

    /**
     * Maps geodetic `(latRad, lonEastRad, altKm)` onto Earth `SphereMesh` local coordinates
     * (`+X = +90E`, `+Y = North Pole`, `+Z = Greenwich 0E`, `R_earth = 1.0f`).
     */
    fun geodeticToEarthLocal(latRad: Double, lonEastRad: Double, altKm: Double): FloatArray {
        val rUnits = 1.0 + altKm / EARTH_EQUATORIAL_RADIUS_KM
        val cosLat = cos(latRad)
        return floatArrayOf(
            (rUnits * cosLat * sin(lonEastRad)).toFloat(),
            (rUnits * sin(latRad)).toFloat(),
            (rUnits * cosLat * cos(lonEastRad)).toFloat(),
        )
    }

    /**
     * Cylindrical/penumbral Earth shadow factor in `[0.0f, 1.0f]` (`1.0f` sunlit, `0.0f` umbra).
     */
    fun computeSunlitFactor(
        localPosX: Float,
        localPosY: Float,
        localPosZ: Float,
        sunLocalX: Float,
        sunLocalY: Float,
        sunLocalZ: Float,
    ): Float {
        val sunLenSq = sunLocalX * sunLocalX + sunLocalY * sunLocalY + sunLocalZ * sunLocalZ
        if (!sunLenSq.isFinite() || sunLenSq < 1.0e-12f) return 1.0f
        val invSunLen = 1.0f / sqrt(sunLenSq)
        val sx = sunLocalX * invSunLen
        val sy = sunLocalY * invSunLen
        val sz = sunLocalZ * invSunLen

        val rDotS = localPosX * sx + localPosY * sy + localPosZ * sz
        if (!rDotS.isFinite() || rDotS >= 0.0f) return 1.0f

        val dx = localPosX - rDotS * sx
        val dy = localPosY - rDotS * sy
        val dz = localPosZ - rDotS * sz
        val dPerp = sqrt(dx * dx + dy * dy + dz * dz)
        if (!dPerp.isFinite()) return 1.0f

        val t = ((dPerp - SHADOW_UMBRA_EDGE) / (SHADOW_PENUMBRA_EDGE - SHADOW_UMBRA_EDGE))
            .coerceIn(0.0f, 1.0f)
        return t * t * (3.0f - 2.0f * t)
    }

    /**
     * Propagates [elements] to [utcMillis] and outputs a ready-to-render [StationOrbitalPose]
     * in Earth's local `SphereMesh` coordinate frame.
     */
    fun propagateToEarthLocal(
        elements: Sgp4Elements,
        utcMillis: Long,
        sunLocalX: Float = 0.0f,
        sunLocalY: Float = 0.0f,
        sunLocalZ: Float = 1.0f,
    ): StationOrbitalPose? {
        val tMinutes = (utcMillis - elements.epochUtcMillis).toDouble() / 60_000.0
        val teme = propagateTeme(elements, tMinutes) ?: return null

        val thetaGmst = SiderealTimeCalculator.computeGmstRad(utcMillis)
        val cosT = cos(thetaGmst)
        val sinT = sin(thetaGmst)

        // TEME -> ECEF (X = 0E, Y = +90E, Z = North Pole)
        val xEcef = teme.rXKm * cosT + teme.rYKm * sinT
        val yEcef = -teme.rXKm * sinT + teme.rYKm * cosT
        val zEcef = teme.rZKm

        val vxEcef = (teme.vXKmPerSec * cosT + teme.vYKmPerSec * sinT) + EARTH_OMEGA_RAD_S * yEcef
        val vyEcef = (-teme.vXKmPerSec * sinT + teme.vYKmPerSec * cosT) - EARTH_OMEGA_RAD_S * xEcef
        val vzEcef = teme.vZKmPerSec

        val geo = ecefToGeodeticWgs84(xEcef, yEcef, zEcef)
        if (!geo.latRad.isFinite() || !geo.lonEastRad.isFinite() || !geo.altKm.isFinite()) {
            return null
        }
        val clampedAltKm = geo.altKm.coerceIn(MIN_LEO_ALT_KM, MAX_LEO_ALT_KM)
        val localPos = geodeticToEarthLocal(geo.latRad, geo.lonEastRad, clampedAltKm)
        val px = localPos[0]
        val py = localPos[1]
        val pz = localPos[2]

        // Permute ECEF velocity (vx, vy, vz) -> Earth SphereMesh local (X=vy, Y=vz, Z=vx)
        // and orthogonalize tangent to localPos.
        val velDir = orthogonalizeUnitVelocity(
            posX = px.toDouble(),
            posY = py.toDouble(),
            posZ = pz.toDouble(),
            velLocalX = vyEcef,
            velLocalY = vzEcef,
            velLocalZ = vxEcef,
        )

        val sunlit = computeSunlitFactor(px, py, pz, sunLocalX, sunLocalY, sunLocalZ)
        return StationOrbitalPose(
            stationId = elements.stationId,
            localPosX = px,
            localPosY = py,
            localPosZ = pz,
            localVelDirX = velDir[0],
            localVelDirY = velDir[1],
            localVelDirZ = velDir[2],
            latDeg = Math.toDegrees(geo.latRad).toFloat(),
            lonEastDeg = Math.toDegrees(geo.lonEastRad).toFloat(),
            altKm = clampedAltKm.toFloat(),
            sunlitFactor = sunlit,
        )
    }

    internal fun orthogonalizeUnitVelocity(
        posX: Double,
        posY: Double,
        posZ: Double,
        velLocalX: Double,
        velLocalY: Double,
        velLocalZ: Double,
    ): FloatArray {
        val posLen = sqrt(posX * posX + posY * posY + posZ * posZ)
        if (!posLen.isFinite() || posLen < 1.0e-9) {
            return floatArrayOf(1.0f, 0.0f, 0.0f)
        }
        val ux = posX / posLen
        val uy = posY / posLen
        val uz = posZ / posLen

        val vDotU = velLocalX * ux + velLocalY * uy + velLocalZ * uz
        var tx = velLocalX - vDotU * ux
        var ty = velLocalY - vDotU * uy
        var tz = velLocalZ - vDotU * uz
        var tLen = sqrt(tx * tx + ty * ty + tz * tz)

        if (!tLen.isFinite() || tLen < 1.0e-9) {
            // Safe tangent fallback: cross(u, +Y) or cross(u, +X) near poles.
            if (abs(uy) < 0.99) {
                tx = -uz
                ty = 0.0
                tz = ux
            } else {
                tx = 0.0
                ty = uz
                tz = -uy
            }
            tLen = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1.0e-9)
        }
        return floatArrayOf(
            (tx / tLen).toFloat(),
            (ty / tLen).toFloat(),
            (tz / tLen).toFloat(),
        )
    }

    private fun fmod2p(angleRad: Double): Double {
        var r = angleRad % TWO_PI
        if (r < 0.0) r += TWO_PI
        return r
    }
}
