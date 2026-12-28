package com.ecosystem.earthwallpaper.astronomy

import com.ecosystem.earthwallpaper.model.MoonRenderState
import com.ecosystem.earthwallpaper.model.PlanetRenderItem
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure JVM analytical lunar (Jean Meeus Ch. 47) and Keplerian planetary ephemerides in J2000
 * equatorial unit coordinates for both geocentric (Earth) and areocentric (Mars) views.
 *
 * Results are cached in 30-second buckets so 60 FPS wallpaper rendering incurs zero per-frame
 * trigonometric work or heap allocations.
 */
class LunarAndPlanetaryCalculator {

    private var cachedBucket: Long = Long.MIN_VALUE
    private var cachedMoon: MoonRenderState? = null
    private var cachedPlanets: List<PlanetRenderItem> = emptyList()
    private var cachedAreocentricPlanets: List<PlanetRenderItem> = emptyList()

    fun evaluateMoon(epochMillis: Long): MoonRenderState {
        ensureBucket(epochMillis)
        return cachedMoon ?: computeMoonState(epochMillis)
    }

    /** Returns the 7 geocentric planets (all Solar System planets except Earth). */
    fun evaluatePlanets(epochMillis: Long): List<PlanetRenderItem> {
        ensureBucket(epochMillis)
        return cachedPlanets
    }

    /** Returns the 7 areocentric planets (all Solar System planets except Mars, including Earth). */
    fun evaluateAreocentricPlanets(epochMillis: Long): List<PlanetRenderItem> {
        ensureBucket(epochMillis)
        return cachedAreocentricPlanets
    }

    private fun ensureBucket(epochMillis: Long) {
        val bucket = Math.floorDiv(epochMillis, CACHE_BUCKET_MILLIS)
        if (bucket != cachedBucket || cachedMoon == null) {
            val bucketMidEpoch = bucket * CACHE_BUCKET_MILLIS + CACHE_BUCKET_HALF_MILLIS
            cachedMoon = computeMoonState(bucketMidEpoch)
            cachedPlanets = computePlanetStates(bucketMidEpoch)
            cachedAreocentricPlanets = computeAreocentricPlanetStates(bucketMidEpoch)
            cachedBucket = bucket
        }
    }

    companion object {
        private const val CACHE_BUCKET_MILLIS = 30_000L
        private const val CACHE_BUCKET_HALF_MILLIS = 15_000L
        private const val EARTH_EQUATORIAL_RADIUS_KM = 6_378.137
        private const val AU_KM = 149_597_870.7
        private const val J2000_OBLIQUITY_RAD = 23.4392911 * PI / 180.0

        // Jean Meeus Ch. 47 Table 47.A: (D, M, M', F, sigmaL [1e-6 deg], sigmaR [0.001 km])
        private val LUNAR_LR_TERMS = arrayOf(
            intArrayOf(0, 0, 1, 0, 6_288_774, -20_905_355),
            intArrayOf(2, 0, -1, 0, 1_274_027, -3_699_111),
            intArrayOf(2, 0, 0, 0, 658_314, -2_955_968),
            intArrayOf(0, 0, 2, 0, 213_618, -569_925),
            intArrayOf(0, 1, 0, 0, -185_116, 48_888),
            intArrayOf(0, 0, 0, 2, -114_332, -3_149),
            intArrayOf(2, 0, -2, 0, 58_793, 246_158),
            intArrayOf(2, -1, -1, 0, 57_066, -152_138),
            intArrayOf(2, 0, 1, 0, 53_322, -170_733),
            intArrayOf(2, -1, 0, 0, 45_758, -204_586),
            intArrayOf(0, 1, -1, 0, -40_923, -129_620),
            intArrayOf(1, 0, 0, 0, -34_720, 108_743),
            intArrayOf(0, 1, 1, 0, -30_383, 104_755),
            intArrayOf(2, 0, 0, -2, 15_327, 10_321),
            intArrayOf(0, 0, 1, 2, -12_528, 0),
            intArrayOf(0, 0, 1, -2, 10_980, 79_661),
            intArrayOf(4, 0, -1, 0, 10_675, -34_782),
            intArrayOf(0, 0, 3, 0, 10_034, -23_210),
            intArrayOf(4, 0, -2, 0, 8_548, -21_636),
            intArrayOf(2, 1, -1, 0, -7_888, 24_208),
            intArrayOf(2, 1, 0, 0, -6_766, 30_824),
            intArrayOf(1, 0, -1, 0, -5_163, -8_379),
            intArrayOf(1, 1, 0, 0, 4_987, -16_675),
            intArrayOf(2, -1, 1, 0, 4_036, -12_831),
            intArrayOf(2, 0, 2, 0, 3_994, -10_445),
            intArrayOf(4, 0, 0, 0, 3_861, -11_650),
            intArrayOf(2, 0, -3, 0, 3_665, 14_403),
            intArrayOf(0, 1, -2, 0, -2_689, -7_003),
            intArrayOf(2, 0, -1, 2, -2_602, 0),
            intArrayOf(2, -1, -2, 0, 2_390, 10_056),
        )

        // Jean Meeus Ch. 47 Table 47.B: (D, M, M', F, sigmaB [1e-6 deg])
        private val LUNAR_B_TERMS = arrayOf(
            intArrayOf(0, 0, 0, 1, 5_128_122),
            intArrayOf(0, 0, 1, 1, 280_602),
            intArrayOf(0, 0, 1, -1, 277_693),
            intArrayOf(2, 0, 0, -1, 173_237),
            intArrayOf(2, 0, -1, 1, 55_413),
            intArrayOf(2, 0, -1, -1, 46_271),
            intArrayOf(2, 0, 0, 1, 32_573),
            intArrayOf(0, 0, 2, 1, 17_198),
            intArrayOf(2, 0, 1, -1, 9_266),
            intArrayOf(0, 0, 2, -1, 8_822),
            intArrayOf(2, -1, 0, -1, 8_216),
            intArrayOf(2, 0, -2, -1, 4_324),
            intArrayOf(2, 0, 1, 1, 4_200),
            intArrayOf(2, 1, 0, -1, -3_359),
            intArrayOf(2, -1, -1, 1, 2_463),
        )

        private data class KeplerElements(
            val id: String,
            val a0: Double,
            val aDot: Double,
            val e0: Double,
            val eDot: Double,
            val i0Deg: Double,
            val iDotDeg: Double,
            val l0Deg: Double,
            val lDotDeg: Double,
            val wBar0Deg: Double,
            val wBarDotDeg: Double,
            val omega0Deg: Double,
            val omegaDotDeg: Double,
            val v0: Double,
            val phaseCoeff: Double,
            val equatorialRadiusKm: Double,
            val r: Float,
            val g: Float,
            val b: Float,
            val defaultNameRu: String,
            val defaultNameEn: String,
            val hasRings: Boolean = false,
        )

        // JPL Standish (1992) J2000 ecliptic Keplerian elements (1800-2050 AD) for all 8 planets
        private val EARTH_ELEMENTS = KeplerElements(
            id = "earth",
            a0 = 1.00000261,
            aDot = 0.00000562,
            e0 = 0.01671123,
            eDot = -0.00004392,
            i0Deg = -0.00001531,
            iDotDeg = -0.01294668,
            l0Deg = 100.46457166,
            lDotDeg = 35999.37244981,
            wBar0Deg = 102.93768193,
            wBarDotDeg = 0.32327364,
            omega0Deg = 0.0,
            omegaDotDeg = 0.0,
            v0 = -3.99,
            phaseCoeff = 0.010,
            equatorialRadiusKm = 6_378.137,
            r = 0.420f,
            g = 0.706f,
            b = 1.000f,
            defaultNameRu = "Земля",
            defaultNameEn = "Earth",
        )

        private val MARS_ELEMENTS = KeplerElements(
            id = "mars",
            a0 = 1.52371034,
            aDot = 0.00001847,
            e0 = 0.09339410,
            eDot = 0.00007882,
            i0Deg = 1.84969142,
            iDotDeg = -0.00813131,
            l0Deg = -4.55343205,
            lDotDeg = 19140.30268499,
            wBar0Deg = -23.94362959,
            wBarDotDeg = 0.44441088,
            omega0Deg = 49.55953891,
            omegaDotDeg = -0.29257343,
            v0 = -1.52,
            phaseCoeff = 0.016,
            equatorialRadiusKm = 3_396.2,
            r = 0.910f,
            g = 0.490f,
            b = 0.337f,
            defaultNameRu = "Марс",
            defaultNameEn = "Mars",
        )

        private val ALL_PLANET_ELEMENTS = listOf(
            KeplerElements(
                id = "mercury",
                a0 = 0.38709927,
                aDot = 0.00000037,
                e0 = 0.20563593,
                eDot = 0.00001906,
                i0Deg = 7.00497902,
                iDotDeg = -0.00594749,
                l0Deg = 252.25032350,
                lDotDeg = 149472.67411175,
                wBar0Deg = 77.45779628,
                wBarDotDeg = 0.16047689,
                omega0Deg = 48.33076593,
                omegaDotDeg = -0.12534081,
                v0 = -0.36,
                phaseCoeff = 0.038,
                equatorialRadiusKm = 2_439.7,
                r = 0.722f,
                g = 0.710f,
                b = 0.690f,
                defaultNameRu = "Меркурий",
                defaultNameEn = "Mercury",
            ),
            KeplerElements(
                id = "venus",
                a0 = 0.72333566,
                aDot = 0.00000390,
                e0 = 0.00677672,
                eDot = -0.00004107,
                i0Deg = 3.39467605,
                iDotDeg = -0.00078890,
                l0Deg = 181.97909950,
                lDotDeg = 58517.81538729,
                wBar0Deg = 131.60246718,
                wBarDotDeg = 0.00268329,
                omega0Deg = 76.67984255,
                omegaDotDeg = -0.27769418,
                v0 = -4.40,
                phaseCoeff = 0.013,
                equatorialRadiusKm = 6_051.8,
                r = 1.000f,
                g = 0.953f,
                b = 0.820f,
                defaultNameRu = "Венера",
                defaultNameEn = "Venus",
            ),
            EARTH_ELEMENTS,
            MARS_ELEMENTS,
            KeplerElements(
                id = "jupiter",
                a0 = 5.20288700,
                aDot = -0.00011607,
                e0 = 0.04838624,
                eDot = -0.00013253,
                i0Deg = 1.30439695,
                iDotDeg = -0.00183714,
                l0Deg = 34.39644051,
                lDotDeg = 3034.74612775,
                wBar0Deg = 14.72847983,
                wBarDotDeg = 0.21252668,
                omega0Deg = 100.47390909,
                omegaDotDeg = 0.20469106,
                v0 = -9.40,
                phaseCoeff = 0.005,
                equatorialRadiusKm = 71_492.0,
                r = 0.949f,
                g = 0.875f,
                b = 0.745f,
                defaultNameRu = "Юпитер",
                defaultNameEn = "Jupiter",
            ),
            KeplerElements(
                id = "saturn",
                a0 = 9.53667594,
                aDot = -0.00125060,
                e0 = 0.05386179,
                eDot = -0.00050991,
                i0Deg = 2.48599187,
                iDotDeg = 0.00193609,
                l0Deg = 49.95424423,
                lDotDeg = 1222.49362201,
                wBar0Deg = 92.59887831,
                wBarDotDeg = -0.41897216,
                omega0Deg = 113.66242448,
                omegaDotDeg = -0.28867794,
                v0 = -8.88,
                phaseCoeff = 0.032,
                equatorialRadiusKm = 60_268.0,
                r = 0.929f,
                g = 0.835f,
                b = 0.620f,
                defaultNameRu = "Сатурн",
                defaultNameEn = "Saturn",
                hasRings = true,
            ),
            KeplerElements(
                id = "uranus",
                a0 = 19.18916464,
                aDot = -0.00196176,
                e0 = 0.04725744,
                eDot = -0.00004397,
                i0Deg = 0.77263783,
                iDotDeg = -0.00242939,
                l0Deg = 313.23810451,
                lDotDeg = 428.48202785,
                wBar0Deg = 170.95427630,
                wBarDotDeg = 0.40805281,
                omega0Deg = 74.01692503,
                omegaDotDeg = 0.04240589,
                v0 = -7.19,
                phaseCoeff = 0.001,
                equatorialRadiusKm = 25_559.0,
                r = 0.608f,
                g = 0.890f,
                b = 0.910f,
                defaultNameRu = "Уран",
                defaultNameEn = "Uranus",
            ),
            KeplerElements(
                id = "neptune",
                a0 = 30.06992276,
                aDot = 0.00026291,
                e0 = 0.00859048,
                eDot = 0.00005105,
                i0Deg = 1.77004347,
                iDotDeg = 0.00035372,
                l0Deg = -55.12002969,
                lDotDeg = 218.45945325,
                wBar0Deg = 44.96476227,
                wBarDotDeg = -0.32241464,
                omega0Deg = 131.78422574,
                omegaDotDeg = -0.00508664,
                v0 = -6.87,
                phaseCoeff = 0.001,
                equatorialRadiusKm = 24_764.0,
                r = 0.420f,
                g = 0.612f,
                b = 1.000f,
                defaultNameRu = "Нептун",
                defaultNameEn = "Neptune",
            ),
        )

        fun computeMoonState(epochMillis: Long): MoonRenderState {
            val t = SiderealTimeCalculator.julianCenturiesFromJ2000(epochMillis)
            val t2 = t * t
            val t3 = t2 * t
            val t4 = t3 * t

            val lpDeg = 218.3164477 + 481267.88123421 * t - 0.0015786 * t2 + t3 / 538841.0 - t4 / 65194000.0
            val dDeg = 297.8501921 + 445267.1114034 * t - 0.0018819 * t2 + t3 / 545868.0 - t4 / 113065000.0
            val mDeg = 357.5291092 + 35999.0502909 * t - 0.0001536 * t2 + t3 / 24490000.0
            val mpDeg = 134.9633964 + 477198.8675055 * t + 0.0087414 * t2 + t3 / 69699.0 - t4 / 14712000.0
            val fDeg = 93.2720950 + 483202.0175233 * t - 0.0036539 * t2 - t3 / 3526000.0 + t4 / 863310000.0

            val dRad = Math.toRadians(dDeg)
            val mRad = Math.toRadians(mDeg)
            val mpRad = Math.toRadians(mpDeg)
            val fRad = Math.toRadians(fDeg)

            val e = 1.0 - 0.002516 * t - 0.0000074 * t2
            val e2 = e * e

            var sigmaL = 0.0
            var sigmaR = 0.0
            for (term in LUNAR_LR_TERMS) {
                val arg = term[0] * dRad + term[1] * mRad + term[2] * mpRad + term[3] * fRad
                val absM = kotlin.math.abs(term[1])
                val eccFactor = when (absM) {
                    1 -> e
                    2 -> e2
                    else -> 1.0
                }
                sigmaL += term[4] * eccFactor * sin(arg)
                sigmaR += term[5] * eccFactor * cos(arg)
            }

            var sigmaB = 0.0
            for (term in LUNAR_B_TERMS) {
                val arg = term[0] * dRad + term[1] * mRad + term[2] * mpRad + term[3] * fRad
                val absM = kotlin.math.abs(term[1])
                val eccFactor = when (absM) {
                    1 -> e
                    2 -> e2
                    else -> 1.0
                }
                sigmaB += term[4] * eccFactor * sin(arg)
            }

            // Additional Venus/Jupiter/flattening planetary corrections (Meeus Ch. 47)
            val a1Rad = Math.toRadians(119.75 + 131.849 * t)
            val a2Rad = Math.toRadians(53.09 + 479264.290 * t)
            val a3Rad = Math.toRadians(313.45 + 481266.484 * t)
            sigmaL += 3958.0 * sin(a1Rad) + 1962.0 * sin(Math.toRadians(lpDeg) - fRad) + 318.0 * sin(a2Rad)
            sigmaB += -2235.0 * sin(Math.toRadians(lpDeg)) +
                382.0 * sin(a3Rad) +
                175.0 * sin(a1Rad - fRad) +
                175.0 * sin(a1Rad + fRad) +
                127.0 * sin(Math.toRadians(lpDeg) - mpRad) -
                115.0 * sin(Math.toRadians(lpDeg) + mpRad)

            val lambdaDeg = SiderealTimeCalculator.normalizeDegrees360(lpDeg + sigmaL / 1_000_000.0)
            val betaDeg = sigmaB / 1_000_000.0
            val deltaKm = (385_000.56 + sigmaR / 1_000.0).coerceAtLeast(EARTH_EQUATORIAL_RADIUS_KM * 2.0)

            val lambdaRad = Math.toRadians(lambdaDeg)
            val betaRad = Math.toRadians(betaDeg)
            val meanObliquityRad = Math.toRadians(23.4392911 - 0.013004167 * t)

            val cosB = cos(betaRad)
            val sinB = sin(betaRad)
            val cosL = cos(lambdaRad)
            val sinL = sin(lambdaRad)
            val cosE = cos(meanObliquityRad)
            val sinE = sin(meanObliquityRad)

            // Of-date equatorial unit vector in our (eqX, eqY, eqZ) basis
            val eqDateX = cosB * sinL * cosE - sinB * sinE
            val eqDateY = cosB * sinL * sinE + sinB * cosE
            val eqDateZ = cosB * cosL

            // Inverse Lieske precession (P^T) converts of-date equatorial back to J2000 equatorial
            val p = FloatArray(9)
            SiderealTimeCalculator.computeLieskePrecessionRowMajor(t, p)
            val rawX = p[0] * eqDateX + p[3] * eqDateY + p[6] * eqDateZ
            val rawY = p[1] * eqDateX + p[4] * eqDateY + p[7] * eqDateZ
            val rawZ = p[2] * eqDateX + p[5] * eqDateY + p[8] * eqDateZ
            val len = sqrt(rawX * rawX + rawY * rawY + rawZ * rawZ).coerceAtLeast(1e-12)

            // Meeus Ch. 25 & Ch. 48 solar longitude and lunar phase angle
            val sunL0 = 280.46646 + 36000.76983 * t + 0.0003032 * t2
            val sunM = 357.52911 + 35999.05029 * t - 0.0001537 * t2
            val sunMRad = Math.toRadians(sunM)
            val sunEcc = 0.016708634 - 0.000042037 * t - 0.0000001267 * t2
            val sunC = (1.914602 - 0.004817 * t - 0.000014 * t2) * sin(sunMRad) +
                (0.019993 - 0.000101 * t) * sin(2.0 * sunMRad) +
                0.000289 * sin(3.0 * sunMRad)
            val sunTrueLonRad = Math.toRadians(sunL0 + sunC)
            val sunTrueAnomRad = sunMRad + Math.toRadians(sunC)
            val sunDistAu = (1.000001018 * (1.0 - sunEcc * sunEcc)) / (1.0 + sunEcc * cos(sunTrueAnomRad))
            val sunDistKm = sunDistAu * AU_KM

            val cosElongation = (cosB * cos(lambdaRad - sunTrueLonRad)).coerceIn(-1.0, 1.0)
            val psi = acos(cosElongation)
            val phaseAngleRad = atan2(sunDistKm * sin(psi), deltaKm - sunDistKm * cosElongation)
                .coerceIn(0.0, PI)
            val phaseAngleDeg = Math.toDegrees(phaseAngleRad).toFloat().coerceIn(0f, 180f)
            val illuminatedFraction = ((1.0 + cos(phaseAngleRad)) * 0.5).toFloat().coerceIn(0f, 1f)

            return MoonRenderState(
                eqX = (rawX / len).toFloat(),
                eqY = (rawY / len).toFloat(),
                eqZ = (rawZ / len).toFloat(),
                distanceEarthRadii = (deltaKm / EARTH_EQUATORIAL_RADIUS_KM).toFloat(),
                phaseAngleDeg = phaseAngleDeg,
                illuminatedFraction = illuminatedFraction,
            )
        }

        fun computePlanetStates(epochMillis: Long): List<PlanetRenderItem> =
            computeRelativePlanetStates(epochMillis, EARTH_ELEMENTS)

        fun computeAreocentricPlanetStates(epochMillis: Long): List<PlanetRenderItem> =
            computeRelativePlanetStates(epochMillis, MARS_ELEMENTS)

        private fun computeRelativePlanetStates(
            epochMillis: Long,
            observer: KeplerElements,
        ): List<PlanetRenderItem> {
            val t = SiderealTimeCalculator.julianCenturiesFromJ2000(epochMillis)
            val obsPos = heliocentricEclipticJ2000(observer, t)
            val rSun = sqrt(obsPos[0] * obsPos[0] + obsPos[1] * obsPos[1] + obsPos[2] * obsPos[2])

            val cosE = cos(J2000_OBLIQUITY_RAD)
            val sinE = sin(J2000_OBLIQUITY_RAD)

            return ALL_PLANET_ELEMENTS.filter { it.id != observer.id }.map { planet ->
                val pPos = heliocentricEclipticJ2000(planet, t)
                val rHelio = sqrt(pPos[0] * pPos[0] + pPos[1] * pPos[1] + pPos[2] * pPos[2])

                val dx = pPos[0] - obsPos[0]
                val dy = pPos[1] - obsPos[1]
                val dz = pPos[2] - obsPos[2]
                val delta = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-9)

                // Rotate ecliptic J2000 (dx, dy, dz) -> equatorial J2000 (eqX, eqY, eqZ)
                val rawEqZ = dx
                val rawEqX = dy * cosE - dz * sinE
                val rawEqY = dy * sinE + dz * cosE
                val len = sqrt(rawEqX * rawEqX + rawEqY * rawEqY + rawEqZ * rawEqZ).coerceAtLeast(1e-12)

                val cosPhase = ((rHelio * rHelio + delta * delta - rSun * rSun) / (2.0 * rHelio * delta))
                    .coerceIn(-1.0, 1.0)
                val phaseDeg = Math.toDegrees(acos(cosPhase))
                val vmag = (planet.v0 + 5.0 * log10(rHelio * delta) + planet.phaseCoeff * phaseDeg).toFloat()
                val angularDiameterRad = (2.0 * atan2(planet.equatorialRadiusKm, delta * AU_KM)).toFloat()

                PlanetRenderItem(
                    id = planet.id,
                    eqX = (rawEqX / len).toFloat(),
                    eqY = (rawEqY / len).toFloat(),
                    eqZ = (rawEqZ / len).toFloat(),
                    vmag = vmag,
                    r = planet.r,
                    g = planet.g,
                    b = planet.b,
                    angularDiameterRad = angularDiameterRad,
                    defaultNameRu = planet.defaultNameRu,
                    defaultNameEn = planet.defaultNameEn,
                    hasRings = planet.hasRings,
                )
            }
        }

        private fun heliocentricEclipticJ2000(el: KeplerElements, t: Double): DoubleArray {
            val a = el.a0 + el.aDot * t
            val e = (el.e0 + el.eDot * t).coerceIn(0.0, 0.99)
            val iRad = Math.toRadians(el.i0Deg + el.iDotDeg * t)
            val lDeg = el.l0Deg + el.lDotDeg * t
            val wBarDeg = el.wBar0Deg + el.wBarDotDeg * t
            val omegaRad = Math.toRadians(el.omega0Deg + el.omegaDotDeg * t)
            val wRad = Math.toRadians(wBarDeg) - omegaRad

            val mDeg = normalizeSigned180(lDeg - wBarDeg)
            val mRad = Math.toRadians(mDeg)
            val eccAnom = solveKepler(mRad, e)

            val xPrime = a * (cos(eccAnom) - e)
            val yPrime = a * sqrt(1.0 - e * e) * sin(eccAnom)

            val cosO = cos(omegaRad)
            val sinO = sin(omegaRad)
            val cosW = cos(wRad)
            val sinW = sin(wRad)
            val cosI = cos(iRad)
            val sinI = sin(iRad)

            val xEcl = (cosW * cosO - sinW * sinO * cosI) * xPrime +
                (-sinW * cosO - cosW * sinO * cosI) * yPrime
            val yEcl = (cosW * sinO + sinW * cosO * cosI) * xPrime +
                (-sinW * sinO + cosW * cosO * cosI) * yPrime
            val zEcl = (sinW * sinI) * xPrime + (cosW * sinI) * yPrime

            return doubleArrayOf(xEcl, yEcl, zEcl)
        }

        private fun solveKepler(meanAnomalyRad: Double, eccentricity: Double): Double {
            var eccAnom = meanAnomalyRad + eccentricity * sin(meanAnomalyRad)
            repeat(5) {
                val delta = (eccAnom - eccentricity * sin(eccAnom) - meanAnomalyRad) /
                    (1.0 - eccentricity * cos(eccAnom))
                eccAnom -= delta
            }
            return eccAnom
        }

        private fun normalizeSigned180(deg: Double): Double {
            var wrapped = ((deg % 360.0) + 540.0) % 360.0 - 180.0
            if (wrapped == -180.0 && deg > 0.0) wrapped = 180.0
            return wrapped
        }
    }
}
