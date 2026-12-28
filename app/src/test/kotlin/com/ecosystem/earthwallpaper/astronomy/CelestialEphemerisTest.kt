package com.ecosystem.earthwallpaper.astronomy

import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.time.Instant
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CelestialEphemerisTest {

    private fun utcMillis(iso: String): Long = Instant.parse(iso).toEpochMilli()

    @Test
    fun polarisAltitudeMatchesMoscowLatitudeAcross24Hours() {
        val calc = SiderealTimeCalculator()
        val moscowLat = 55.7558f
        val moscowLon = 37.6173f
        val polarisRaHours = 2.5303
        val polarisDecDeg = 89.2642
        val polarisEq = SiderealTimeCalculator.raDecToEquatorialUnit(polarisRaHours, polarisDecDeg)

        val checkpoints = listOf(
            "2025-03-22T00:00:00Z",
            "2025-03-22T06:00:00Z",
            "2025-03-22T12:00:00Z",
            "2025-03-22T18:00:00Z",
        )

        for (iso in checkpoints) {
            val epoch = utcMillis(iso)
            val horiz = SiderealTimeCalculator.equatorialToHorizontal(
                raHours = polarisRaHours,
                decDeg = polarisDecDeg,
                latDeg = moscowLat.toDouble(),
                lonDeg = moscowLon.toDouble(),
                epochMillis = epoch,
            )
            assertEquals(moscowLat.toDouble(), horiz.altDeg, 1.0)
            val northDistDeg = minOf(horiz.azDeg, 360.0 - horiz.azDeg)
            assertTrue("Polaris azimuth should be near North, got ${horiz.azDeg}", northDistDeg < 2.0)

            val matrix = calc.buildEqToHorizontalMatrix(epoch, moscowLat, moscowLon)
            assertOrthonormalRightHanded(matrix)

            val xEast = matrix[0] * polarisEq[0] + matrix[4] * polarisEq[1] + matrix[8] * polarisEq[2]
            val yUp = matrix[1] * polarisEq[0] + matrix[5] * polarisEq[1] + matrix[9] * polarisEq[2]
            val zSouth = matrix[2] * polarisEq[0] + matrix[6] * polarisEq[1] + matrix[10] * polarisEq[2]

            val matrixAltDeg = Math.toDegrees(asin(yUp.toDouble().coerceIn(-1.0, 1.0)))
            val matrixAzDeg = SiderealTimeCalculator.normalizeDegrees360(
                Math.toDegrees(atan2(xEast.toDouble(), -zSouth.toDouble())),
            )
            assertEquals(horiz.altDeg, matrixAltDeg, 1e-3)
            assertEquals(horiz.azDeg, matrixAzDeg, 1e-2)
        }
    }

    @Test
    fun siriusAndOrionMeridianTransitMatchExpectedAltAz() {
        val calc = SiderealTimeCalculator()
        val moscowLat = 55.7558
        val moscowLon = 37.6173

        // Sirius (RA 6.7525h = 101.2875°, Dec -16.7161°): transits South in Moscow at Alt = 90 - (55.7558 + 16.7161) = 17.528°
        // At 2025-01-01T21:15:00Z, GMST + 37.62° ≈ 101.3° (~6.75h)
        val siriusTransitEpoch = findEpochWhereLmstMatchesRa(
            startEpoch = utcMillis("2025-01-01T18:00:00Z"),
            lonDeg = moscowLon,
            targetRaDeg = 6.7525 * 15.0,
        )
        val siriusHoriz = SiderealTimeCalculator.equatorialToHorizontal(
            raHours = 6.7525,
            decDeg = -16.7161,
            latDeg = moscowLat,
            lonDeg = moscowLon,
            epochMillis = siriusTransitEpoch,
        )
        assertEquals(17.53, siriusHoriz.altDeg, 0.5)
        assertEquals(180.0, siriusHoriz.azDeg, 2.0)

        // Orion (Betelgeuse RA 5.9195h, Dec +7.4071°) at its Moscow meridian transit: Alt ≈ 90 - (55.76 - 7.41) = 41.65°
        val orionTransitEpoch = findEpochWhereLmstMatchesRa(
            startEpoch = utcMillis("2025-01-01T18:00:00Z"),
            lonDeg = moscowLon,
            targetRaDeg = 5.9195 * 15.0,
        )
        val betelgeuseHoriz = SiderealTimeCalculator.equatorialToHorizontal(
            raHours = 5.9195,
            decDeg = 7.4071,
            latDeg = moscowLat,
            lonDeg = moscowLon,
            epochMillis = orionTransitEpoch,
        )
        assertEquals(41.65, betelgeuseHoriz.altDeg, 0.5)
        assertEquals(180.0, betelgeuseHoriz.azDeg, 2.0)

        // Rigel (RA 5.2423h, Dec -8.2016°) is slightly West of meridian (~10° West -> Az > 180°) when Betelgeuse transits
        val rigelHoriz = SiderealTimeCalculator.equatorialToHorizontal(
            raHours = 5.2423,
            decDeg = -8.2016,
            latDeg = moscowLat,
            lonDeg = moscowLon,
            epochMillis = orionTransitEpoch,
        )
        assertTrue(rigelHoriz.altDeg > 20.0 && rigelHoriz.altDeg < 30.0)
        assertTrue(rigelHoriz.azDeg > 185.0 && rigelHoriz.azDeg < 205.0)

        // Verify matrix precession caching across two timestamps in the same UTC minute
        val m1 = calc.precessionMatrixJ2000ToDate(orionTransitEpoch)
        val m2 = calc.precessionMatrixJ2000ToDate(orionTransitEpoch + 5_000L)
        assertEquals(m1.toList(), m2.toList())
    }

    @Test
    fun fullMoonAndNewMoonEphemerisMatchAstronomicalPhases() {
        val calc = LunarAndPlanetaryCalculator()

        // Full Moon: 2025-03-14T06:55:00Z
        val fullMoon = calc.evaluateMoon(utcMillis("2025-03-14T06:55:00Z"))
        assertTrue("Full Moon illuminatedFraction=${fullMoon.illuminatedFraction}", fullMoon.illuminatedFraction > 0.98f)
        assertTrue("Full Moon phaseAngle=${fullMoon.phaseAngleDeg}", fullMoon.phaseAngleDeg < 15.0f)
        assertUnitVector(fullMoon.eqX, fullMoon.eqY, fullMoon.eqZ)
        assertTrue(fullMoon.distanceEarthRadii in 55.0f..65.0f)

        // New Moon: 2025-03-29T10:58:00Z
        val newMoon = calc.evaluateMoon(utcMillis("2025-03-29T10:58:00Z"))
        assertTrue("New Moon illuminatedFraction=${newMoon.illuminatedFraction}", newMoon.illuminatedFraction < 0.02f)
        assertTrue("New Moon phaseAngle=${newMoon.phaseAngleDeg}", newMoon.phaseAngleDeg > 165.0f)
        assertUnitVector(newMoon.eqX, newMoon.eqY, newMoon.eqZ)
        assertTrue(newMoon.distanceEarthRadii in 55.0f..65.0f)

        // First Quarter: 2025-03-06T16:31:00Z
        val firstQuarter = calc.evaluateMoon(utcMillis("2025-03-06T16:31:00Z"))
        assertTrue(
            "First Quarter illuminatedFraction=${firstQuarter.illuminatedFraction}",
            firstQuarter.illuminatedFraction in 0.42f..0.58f,
        )
    }

    @Test
    fun planetaryEphemerisOutputsSevenGeocentricAndSevenAreocentricPlanets() {
        val calc = LunarAndPlanetaryCalculator()
        val epoch = utcMillis("2025-06-21T12:00:00Z")

        val planets = calc.evaluatePlanets(epoch)
        assertEquals(
            listOf("mercury", "venus", "mars", "jupiter", "saturn", "uranus", "neptune"),
            planets.map { it.id },
        )
        assertFalse(planets.any { it.id == "earth" })
        assertTrue(planets.first { it.id == "saturn" }.hasRings)

        for (planet in planets) {
            assertUnitVector(planet.eqX, planet.eqY, planet.eqZ)
            assertTrue("Non-finite vmag for ${planet.id}: ${planet.vmag}", planet.vmag.isFinite())
            assertTrue("Unexpected vmag for ${planet.id}: ${planet.vmag}", planet.vmag in -6.0f..10.0f)
            assertTrue(
                "Invalid angularDiameterRad for ${planet.id}: ${planet.angularDiameterRad}",
                planet.angularDiameterRad.isFinite() && planet.angularDiameterRad > 0f,
            )
            assertTrue(planet.r in 0f..1f && planet.g in 0f..1f && planet.b in 0f..1f)
            assertTrue(planet.defaultNameRu.isNotBlank() && planet.defaultNameEn.isNotBlank())
        }

        val areocentric = calc.evaluateAreocentricPlanets(epoch)
        assertEquals(
            listOf("mercury", "venus", "earth", "jupiter", "saturn", "uranus", "neptune"),
            areocentric.map { it.id },
        )
        assertFalse(areocentric.any { it.id == "mars" })
        assertTrue(areocentric.any { it.id == "earth" })
        assertTrue(areocentric.first { it.id == "saturn" }.hasRings)

        for (planet in areocentric) {
            assertUnitVector(planet.eqX, planet.eqY, planet.eqZ)
            assertTrue("Non-finite areocentric vmag for ${planet.id}", planet.vmag.isFinite())
            assertTrue(
                "Invalid areocentric angularDiameterRad for ${planet.id}",
                planet.angularDiameterRad.isFinite() && planet.angularDiameterRad > 0f,
            )
        }

        // Same 30s bucket uses cached instances
        val planetsCached = calc.evaluatePlanets(epoch + 5_000L)
        val areoCached = calc.evaluateAreocentricPlanets(epoch + 5_000L)
        assertEquals(planets, planetsCached)
        assertEquals(areocentric, areoCached)
    }

    @Test
    fun observerLocationEstimatorCoversRussianAndGlobalTimezonesAndFallback() {
        val autoConfig = WallpaperConfig(customLatitudeDeg = null, customLongitudeDeg = null)

        val moscow = ObserverLocationEstimator.resolveObserver(autoConfig, "Europe/Moscow", 3 * 3_600_000)
        assertEquals(55.76f, moscow.latDeg, 0.2f)
        assertEquals(37.62f, moscow.lonDeg, 0.2f)
        assertFalse(moscow.isCustom)

        val vladivostok = ObserverLocationEstimator.resolveObserver(autoConfig, "Asia/Vladivostok", 10 * 3_600_000)
        assertEquals(43.12f, vladivostok.latDeg, 0.2f)
        assertEquals(131.89f, vladivostok.lonDeg, 0.2f)

        val kamchatka = ObserverLocationEstimator.resolveObserver(autoConfig, "Asia/Kamchatka", 12 * 3_600_000)
        assertEquals(53.04f, kamchatka.latDeg, 0.2f)
        assertEquals(158.65f, kamchatka.lonDeg, 0.2f)

        val unknown = ObserverLocationEstimator.resolveObserver(autoConfig, "Etc/GMT-5", 5 * 3_600_000)
        assertEquals(45.0f, unknown.latDeg, 1e-4f)
        assertEquals(75.0f, unknown.lonDeg, 1e-4f)
        assertFalse(unknown.isCustom)

        val customConfig = WallpaperConfig(customLatitudeDeg = 59.93f, customLongitudeDeg = 30.33f)
        val spb = ObserverLocationEstimator.resolveObserver(customConfig, "Europe/Moscow", 3 * 3_600_000)
        assertEquals(59.93f, spb.latDeg, 1e-4f)
        assertEquals(30.33f, spb.lonDeg, 1e-4f)
        assertTrue(spb.isCustom)
    }

    @Test
    fun oneShotCoarseQuantizationRoundsTo005DegreesAndClamps() {
        val moscow = OneShotLocationResolver.toCoarseObserverCoord(55.7558, 37.6173)
        assertEquals(55.75f, moscow.latDeg, 1e-4f)
        assertEquals(37.60f, moscow.lonDeg, 1e-4f)
        assertTrue(moscow.isCustom)

        val extreme = OneShotLocationResolver.toCoarseObserverCoord(89.9, -181.2)
        assertEquals(WallpaperConfig.MAX_LATITUDE_DEG, extreme.latDeg, 1e-4f)
        assertEquals(WallpaperConfig.MIN_LONGITUDE_DEG, extreme.lonDeg, 1e-4f)
    }

    private fun findEpochWhereLmstMatchesRa(
        startEpoch: Long,
        lonDeg: Double,
        targetRaDeg: Double,
    ): Long {
        val lmstStart = SiderealTimeCalculator.computeLmstDeg(startEpoch, lonDeg)
        val deltaDeg = SiderealTimeCalculator.normalizeDegrees360(targetRaDeg - lmstStart)
        val siderealMsPerDeg = 86_400_000.0 / 360.98564736629
        return startEpoch + (deltaDeg * siderealMsPerDeg).toLong()
    }

    private fun assertUnitVector(x: Float, y: Float, z: Float) {
        val len = sqrt(x * x + y * y + z * z)
        assertEquals(1.0f, len, 1e-4f)
    }

    private fun assertOrthonormalRightHanded(m: FloatArray) {
        assertEquals(16, m.size)
        // Column vectors of upper-left 3x3
        val c0x = m[0]; val c0y = m[1]; val c0z = m[2]
        val c1x = m[4]; val c1y = m[5]; val c1z = m[6]
        val c2x = m[8]; val c2y = m[9]; val c2z = m[10]

        assertUnitVector(c0x, c0y, c0z)
        assertUnitVector(c1x, c1y, c1z)
        assertUnitVector(c2x, c2y, c2z)

        assertEquals(0f, c0x * c1x + c0y * c1y + c0z * c1z, 1e-4f)
        assertEquals(0f, c1x * c2x + c1y * c2y + c1z * c2z, 1e-4f)
        assertEquals(0f, c0x * c2x + c0y * c2y + c0z * c2z, 1e-4f)

        val det = c0x * (c1y * c2z - c1z * c2y) -
            c1x * (c0y * c2z - c0z * c2y) +
            c2x * (c0y * c1z - c0z * c1y)
        assertEquals(1.0f, det, 1e-4f)
        assertEquals(1.0f, m[15], 1e-6f)
    }
}
