package com.ecosystem.earthwallpaper.astronomy

import com.ecosystem.earthwallpaper.gl.MarsCoordinates
import com.ecosystem.earthwallpaper.settings.CameraAnchor
import com.ecosystem.earthwallpaper.settings.SyncMode
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.time.Instant
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarsAstronomyCalculatorTest {

    private fun utcMillis(iso: String): Long = Instant.parse(iso).toEpochMilli()

    @Test
    fun phobosAndDeimosOrbitalRadiiAndPeriodsMatchSpec() {
        val calc = MarsAstronomyCalculator()
        val config = WallpaperConfig(marsSyncMode = SyncMode.REAL_TIME_UTC)
        val t0 = utcMillis("2026-12-27T12:00:00Z")

        val s0 = calc.evaluate(t0, 0, 0f, config)
        val phobosR = radius(s0.phobos.posMarsRadiiX, s0.phobos.posMarsRadiiY, s0.phobos.posMarsRadiiZ)
        val deimosR = radius(s0.deimos.posMarsRadiiX, s0.deimos.posMarsRadiiY, s0.deimos.posMarsRadiiZ)

        assertEquals(MarsAstronomyCalculator.PHOBOS_SEMI_MAJOR_MARS_RADII, phobosR, 0.03f)
        assertEquals(MarsAstronomyCalculator.DEIMOS_SEMI_MAJOR_MARS_RADII, deimosR, 0.02f)

        // After one scenic period, each moon should return to its starting position (angle delta ~ 0)
        val sPhobosPeriod = calc.evaluate(
            t0 + (MarsAstronomyCalculator.PHOBOS_PERIOD_SEC * 1000.0).toLong(),
            0,
            0f,
            config,
        )
        val phobosAngleDiff = angleBetween(
            s0.phobos.posMarsRadiiX, s0.phobos.posMarsRadiiY, s0.phobos.posMarsRadiiZ,
            sPhobosPeriod.phobos.posMarsRadiiX, sPhobosPeriod.phobos.posMarsRadiiY, sPhobosPeriod.phobos.posMarsRadiiZ,
        )
        assertTrue("Phobos period return angle=${Math.toDegrees(phobosAngleDiff)}", phobosAngleDiff < 0.01)

        val sDeimosPeriod = calc.evaluate(
            t0 + (MarsAstronomyCalculator.DEIMOS_PERIOD_SEC * 1000.0).toLong(),
            0,
            0f,
            config,
        )
        val deimosAngleDiff = angleBetween(
            s0.deimos.posMarsRadiiX, s0.deimos.posMarsRadiiY, s0.deimos.posMarsRadiiZ,
            sDeimosPeriod.deimos.posMarsRadiiX, sDeimosPeriod.deimos.posMarsRadiiY, sDeimosPeriod.deimos.posMarsRadiiZ,
        )
        assertTrue("Deimos period return angle=${Math.toDegrees(deimosAngleDiff)}", deimosAngleDiff < 0.01)
    }

    @Test
    fun batterySaverFreezesPhobosAndDeimosOrbitalPhase() {
        val calc = MarsAstronomyCalculator()
        val config = WallpaperConfig(marsSyncMode = SyncMode.REAL_TIME_UTC)
        val t0 = utcMillis("2026-12-27T12:00:00Z")

        val initial = calc.evaluate(t0, 0, 0f, config, isBatterySaver = false)
        val frozen = calc.evaluate(t0 + 10_000_000L, 0, 0.033f, config, isBatterySaver = true)

        assertEquals(initial.phobos.posMarsRadiiX, frozen.phobos.posMarsRadiiX, 1e-6f)
        assertEquals(initial.phobos.posMarsRadiiY, frozen.phobos.posMarsRadiiY, 1e-6f)
        assertEquals(initial.phobos.posMarsRadiiZ, frozen.phobos.posMarsRadiiZ, 1e-6f)
        assertEquals(initial.deimos.posMarsRadiiX, frozen.deimos.posMarsRadiiX, 1e-6f)
        assertEquals(initial.deimos.posMarsRadiiY, frozen.deimos.posMarsRadiiY, 1e-6f)
        assertEquals(initial.deimos.posMarsRadiiZ, frozen.deimos.posMarsRadiiZ, 1e-6f)

        val resumed = calc.evaluate(t0 + 10_000_000L, 0, 0.033f, config, isBatterySaver = false)
        assertTrue(
            "Resumed Phobos position must advance",
            abs(resumed.phobos.posMarsRadiiX - initial.phobos.posMarsRadiiX) > 0.05f,
        )
    }

    @Test
    fun planetocentricToUnitSphereMatchesOlympusMonsSphereMeshUv() {
        val out = MarsAstronomyCalculator.planetocentricToUnitSphere(18.65f, 226.2f)
        assertEquals(1.0f, radius(out[0], out[1], out[2]), 1e-5f)

        val latDeg = Math.toDegrees(asin(out[1].toDouble().coerceIn(-1.0, 1.0)))
        val lonSignedDeg = Math.toDegrees(atan2(out[0].toDouble(), out[2].toDouble()))
        val u = (lonSignedDeg + 180.0) / 360.0
        val v = (90.0 - latDeg) / 180.0

        assertEquals(0.12833, u, 1e-3)
        assertEquals(0.39639, v, 1e-3)

        // Ensure delegation matches MarsCoordinates directly
        val direct = MarsCoordinates.planetocentricToUnitSphere(18.65f, 226.2f)
        assertEquals(direct[0], out[0], 1e-6f)
        assertEquals(direct[1], out[1], 1e-6f)
        assertEquals(direct[2], out[2], 1e-6f)
    }

    @Test
    fun mars24SolarBoundsAndDecorativeTiltSpinStayIsolated() {
        val calc = MarsAstronomyCalculator()
        val t0 = utcMillis("2026-12-27T12:00:00Z")
        val solar = MarsAstronomyCalculator.computeMars24Solar(t0)

        assertTrue("Ls out of range: ${solar.lsDeg}", solar.lsDeg in 0.0..360.0)
        assertTrue("MTC out of range: ${solar.mtcHours}", solar.mtcHours in 0.0..24.0)
        assertTrue(
            "Subsolar lat out of Mars obliquity range: ${solar.subsolarLatDeg}",
            solar.subsolarLatDeg in -25.25..25.25,
        )
        assertTrue(
            "Subsolar lon out of range: ${solar.subsolarLonEastDeg}",
            solar.subsolarLonEastDeg in -180.0..180.0,
        )

        val termState = calc.evaluate(
            t0,
            0,
            0f,
            WallpaperConfig(marsSyncMode = SyncMode.REAL_TIME_UTC, marsCameraAnchor = CameraAnchor.TERMINATOR_VIEW),
        )
        assertEquals(1.0f, radius(termState.sunDirX, termState.sunDirY, termState.sunDirZ), 1e-4f)

        val decConfig = WallpaperConfig(
            syncMode = SyncMode.REAL_TIME_UTC,
            marsSyncMode = SyncMode.DECORATIVE,
            marsDecorativeSpeedMultiplier = 2.0f,
            marsDecorativeTiltSpinEnabled = true,
        )
        val dec1 = calc.evaluate(t0, 0, 0.1f, decConfig, tiltRollDeg = 15f)
        val dec2 = calc.evaluate(t0, 0, 0.1f, decConfig, tiltRollDeg = 15f)
        assertTrue("Decorative yaw should advance", abs(dec2.marsRotationRad - dec1.marsRotationRad) > 0.001f)
    }

    @Test
    fun phobosAndDeimosPeriodicallyTransitInFrontOfMarsInPortraitFrame() {
        val calc = MarsAstronomyCalculator()
        val config = WallpaperConfig(marsSyncMode = SyncMode.REAL_TIME_UTC)
        val t0 = utcMillis("2026-12-27T12:00:00Z")

        val camDist = 3.40
        val pitchRad = Math.toRadians(16.0)
        val cosPitch = cos(pitchRad)
        val sinPitch = sin(pitchRad)
        val camY = camDist * sinPitch
        val camZ = camDist * cosPitch

        val aspect = 1080.0 / 2400.0
        val tanHalfFovX = kotlin.math.tan(Math.toRadians(44.0 * 0.5))
        val tanHalfFovY = tanHalfFovX / aspect

        val steps = 360
        data class MoonSpec(
            val name: String,
            val periodSec: Double,
            val extract: (com.ecosystem.earthwallpaper.gl.MarsCelestialState) -> com.ecosystem.earthwallpaper.gl.MarsMoonState,
        )

        val specs = listOf(
            MoonSpec("Phobos", MarsAstronomyCalculator.PHOBOS_PERIOD_SEC) { it.phobos },
            MoonSpec("Deimos", MarsAstronomyCalculator.DEIMOS_PERIOD_SEC) { it.deimos },
        )

        for (spec in specs) {
            var visibleCount = 0
            var frontTransitCount = 0
            var occludedCount = 0

            for (i in 0 until steps) {
                val epoch = t0 + ((spec.periodSec * i / steps) * 1000.0).toLong()
                val moon = spec.extract(calc.evaluate(epoch, 0, 0f, config))
                val px = moon.posMarsRadiiX.toDouble()
                val py = moon.posMarsRadiiY.toDouble()
                val pz = moon.posMarsRadiiZ.toDouble()

                val dy = py - camY
                val dz = pz - camZ
                val viewX = px
                val viewY = dy * cosPitch - dz * sinPitch
                val depth = -dy * sinPitch - dz * cosPitch
                assertTrue("${spec.name} step $i behind camera: depth=$depth", depth > 0.5)

                val ndcX = viewX / (depth * tanHalfFovX)
                val ndcY = viewY / (depth * tanHalfFovY)
                val inFrame = abs(ndcX) <= 1.0 && abs(ndcY) <= 1.0

                val rayLen = sqrt(px * px + dy * dy + dz * dz)
                val tClosest = (-camY * dy - camZ * dz) / rayLen
                val occluded = if (tClosest > 0.0 && tClosest < rayLen) {
                    val closestDistSq = (camY * camY + camZ * camZ) - tClosest * tClosest
                    closestDistSq < 1.0
                } else {
                    false
                }

                if (inFrame && !occluded) visibleCount++
                if (pz > 0.0 && inFrame) frontTransitCount++
                if (pz < 0.0 && occluded) occludedCount++
            }

            val visibleRatio = visibleCount.toDouble() / steps
            val frontRatio = frontTransitCount.toDouble() / steps
            val occludedRatio = occludedCount.toDouble() / steps

            assertTrue("${spec.name} visibleRatio=$visibleRatio <= 0.30", visibleRatio > 0.30)
            assertTrue("${spec.name} frontRatio=$frontRatio <= 0.15", frontRatio > 0.15)
            assertTrue("${spec.name} occludedRatio=$occludedRatio <= 0.15", occludedRatio > 0.15)
        }
    }

    private fun radius(x: Float, y: Float, z: Float): Float = sqrt(x * x + y * y + z * z)

    private fun angleBetween(x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float): Double {
        val dot = (x1 * x2 + y1 * y2 + z1 * z2).toDouble()
        val n1 = sqrt((x1 * x1 + y1 * y1 + z1 * z1).toDouble())
        val n2 = sqrt((x2 * x2 + y2 * y2 + z2 * z2).toDouble())
        val cosA = (dot / (n1 * n2)).coerceIn(-1.0, 1.0)
        return kotlin.math.acos(cosA)
    }
}
