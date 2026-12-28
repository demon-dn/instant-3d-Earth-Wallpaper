package com.ecosystem.earthwallpaper.satellites

import java.io.File
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Sgp4PropagatorTest {

    private fun loadBundledSet(): StationTleSet {
        val candidates = listOf(
            File("src/main/assets/tle/stations_fallback.tle"),
            File("app/src/main/assets/tle/stations_fallback.tle"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Missing stations_fallback.tle")
        return TleParser.parseStations(file.readText(Charsets.UTF_8), TleDataOrigin.BUNDLED_ASSET, 0L)
    }

    @Test
    fun valladoBenchmark88888MatchesPublishedTemeVectorsAtT0AndT360Min() {
        // Classic Spacetrack Report #3 / Vallado AIAA 2006-6753 near-Earth verification TLE (Sat 88888)
        val line1 = "1 88888U          80275.98708465  .00073094  13844-3  66816-4 0    98"
        val line2 = "2 88888  72.8435 115.9689 0086731  52.6988 110.5714 16.05824518  1058"
        assertTrue(TleParser.isChecksumValid(line1))
        assertTrue(TleParser.isChecksumValid(line2))

        val epoch = TleParser.decodeEpochUtcMillis(line1)!!
        val record = TleRecord(
            stationId = StationId.ISS,
            name = "VALLADO-88888",
            noradId = 88888,
            line1 = line1,
            line2 = line2,
            epochUtcMillis = epoch,
        )
        val elements = Sgp4Elements.fromTle(record)
        assertNotNull(elements)

        // Published Spacetrack Report #3 / Vallado AIAA 2006-6753 reference at t = 0.0 min
        // (wgs72 double-precision agrees with STR#3 printout within < 5 meters / < 0.01 m/s):
        // r = [ 2328.97048951, -5995.22076416,  1719.97067261 ] km
        // v = [    2.91207230,    -0.98341546,    -7.09081703 ] km/s
        val state0 = Sgp4Propagator.propagateTeme(elements!!, 0.0)!!
        assertEquals(2328.97048951, state0.rXKm, 1.0e-2)
        assertEquals(-5995.22076416, state0.rYKm, 1.0e-2)
        assertEquals(1719.97067261, state0.rZKm, 1.0e-2)
        assertEquals(2.91207230, state0.vXKmPerSec, 1.0e-4)
        assertEquals(-0.98341546, state0.vYKmPerSec, 1.0e-4)
        assertEquals(-7.09081703, state0.vZKmPerSec, 1.0e-4)

        // Published Spacetrack Report #3 / Vallado AIAA 2006-6753 reference at t = +360.0 min:
        // r = [ 2456.10705566, -6071.93853760,  1222.89727783 ] km
        // v = [    2.67938992,    -0.44829041,    -7.22879231 ] km/s
        val state360 = Sgp4Propagator.propagateTeme(elements, 360.0)!!
        assertEquals(2456.10705566, state360.rXKm, 5.0e-2)
        assertEquals(-6071.93853760, state360.rYKm, 5.0e-2)
        assertEquals(1222.89727783, state360.rZKm, 5.0e-2)
        assertEquals(2.67938992, state360.vXKmPerSec, 1.0e-4)
        assertEquals(-0.44829041, state360.vYKmPerSec, 1.0e-4)
        assertEquals(-7.22879231, state360.vZKmPerSec, 1.0e-4)
    }

    @Test
    fun realIssAndTiangongOrbitsStayWithinAltitudeInclinationBoundsAndComplete360DegOrbit() {
        val set = loadBundledSet()
        val issElem = Sgp4Elements.fromTle(set.iss!!)!!
        val cssElem = Sgp4Elements.fromTle(set.tiangong!!)!!

        // Sample across a full 95-minute period
        for (minute in 0..95 step 5) {
            val issUtc = issElem.epochUtcMillis + minute * 60_000L
            val issPose = Sgp4Propagator.propagateToEarthLocal(issElem, issUtc, 0f, 0f, 1f)!!
            assertTrue(
                "ISS altitude ${issPose.altKm} km out of [370, 460]",
                issPose.altKm in 370.0f..460.0f,
            )
            assertTrue(
                "ISS |lat| ${abs(issPose.latDeg)} deg exceeds 52.0",
                abs(issPose.latDeg) <= 52.0f,
            )
            // Velocity unit length and orthogonal to position
            val vLen = sqrt(
                issPose.localVelDirX * issPose.localVelDirX +
                    issPose.localVelDirY * issPose.localVelDirY +
                    issPose.localVelDirZ * issPose.localVelDirZ,
            )
            assertEquals(1.0f, vLen, 1.0e-4f)
            val dotPV = issPose.localPosX * issPose.localVelDirX +
                issPose.localPosY * issPose.localVelDirY +
                issPose.localPosZ * issPose.localVelDirZ
            assertEquals(0.0f, dotPV, 1.0e-4f)

            val cssUtc = cssElem.epochUtcMillis + minute * 60_000L
            val cssPose = Sgp4Propagator.propagateToEarthLocal(cssElem, cssUtc, 0f, 0f, 1f)!!
            assertTrue(
                "Tiangong altitude ${cssPose.altKm} km out of [340, 440]",
                cssPose.altKm in 340.0f..440.0f,
            )
            assertTrue(
                "Tiangong |lat| ${abs(cssPose.latDeg)} deg exceeds 42.0",
                abs(cssPose.latDeg) <= 42.0f,
            )
        }

        // Verify ISS completes ~360 deg inertial revolution in one orbital period (~92.9 min)
        val periodMinutes = 1440.0 / (issElem.meanMotionRadPerMin * 1440.0 / (2.0 * Math.PI))
        assertEquals(92.9, periodMinutes, 0.5)

        var sweptInertialDeg = 0.0
        var prevTeme = Sgp4Propagator.propagateTeme(issElem, 0.0)!!
        val steps = 93
        val stepMin = periodMinutes / steps
        for (i in 1..steps) {
            val curTeme = Sgp4Propagator.propagateTeme(issElem, i * stepMin)!!
            sweptInertialDeg += angleBetweenDeg(
                prevTeme.rXKm, prevTeme.rYKm, prevTeme.rZKm,
                curTeme.rXKm, curTeme.rYKm, curTeme.rZKm,
            )
            prevTeme = curTeme
        }
        assertEquals(360.0, sweptInertialDeg, 1.5)
    }

    @Test
    fun sphereMeshLocalAxesAndEarthShadowPenumbraMatchSpecification() {
        val expectedRadius = (1.0 + 420.0 / 6378.137).toFloat() // ~1.06585f

        // (lat = 0, lonEast = 0, alt = 420 km) -> (0, 0, +1.06585f) (+Z Greenwich)
        val greenwich = Sgp4Propagator.geodeticToEarthLocal(0.0, 0.0, 420.0)
        assertEquals(0.0f, greenwich[0], 1.0e-6f)
        assertEquals(0.0f, greenwich[1], 1.0e-6f)
        assertEquals(expectedRadius, greenwich[2], 1.0e-4f)
        assertEquals(1.0658f, greenwich[2], 1.0e-4f)

        // (lat = 0, lonEast = +90 deg, alt = 420 km) -> (+1.06585f, 0, 0) (+X East)
        val east90 = Sgp4Propagator.geodeticToEarthLocal(0.0, Math.toRadians(90.0), 420.0)
        assertEquals(expectedRadius, east90[0], 1.0e-4f)
        assertEquals(0.0f, east90[1], 1.0e-6f)
        assertEquals(0.0f, east90[2], 1.0e-6f)

        // (lat = +90 deg, lonEast = 0, alt = 420 km) -> (0, +1.06585f, 0) (+Y North Pole)
        val northPole = Sgp4Propagator.geodeticToEarthLocal(Math.toRadians(90.0), 0.0, 420.0)
        assertEquals(0.0f, northPole[0], 1.0e-6f)
        assertEquals(expectedRadius, northPole[1], 1.0e-4f)
        assertEquals(0.0f, northPole[2], 1.0e-6f)

        // Sunlit factor: Sun along +Z -> +Z is fully sunlit (1.0f), -Z axis is in umbra (0.0f),
        // d_perp = 1.0025 behind Earth is mid-penumbra (0.5f).
        assertEquals(1.0f, Sgp4Propagator.computeSunlitFactor(0f, 0f, 1.066f, 0f, 0f, 1f), 1.0e-5f)
        assertEquals(0.0f, Sgp4Propagator.computeSunlitFactor(0f, 0f, -1.066f, 0f, 0f, 1f), 1.0e-5f)
        assertEquals(0.5f, Sgp4Propagator.computeSunlitFactor(1.0025f, 0f, -0.37f, 0f, 0f, 1f), 1.0e-4f)

        // Safe NaN / hyperbolic guard returns null without throwing
        val set = loadBundledSet()
        val badLine2 = set.iss!!.line2.replace(" 0006518 ", " 9999999 ")
        val badRec = set.iss!!.copy(line2 = badLine2)
        val badElem = Sgp4Elements.fromTle(badRec)
        if (badElem != null) {
            assertNull(Sgp4Propagator.propagateTeme(badElem, 50_000.0))
        }
    }

    @Test
    fun orbitalTimeAccumulatorAndEngineSessionRemainJumpFreeAcross1x6x3x10x1xAndConvergeToRealUtc() {
        val set = loadBundledSet()
        val issElem = Sgp4Elements.fromTle(set.iss!!)!!

        // 1. Direct OrbitalTimeAccumulator test: 1x -> 6x -> 3x -> 10x -> 1x at dt = 16 ms
        val acc = OrbitalTimeAccumulator()
        var realUtcMs = issElem.epochUtcMillis
        val dtSec = 0.016f
        val dtMs = 16L

        val schedule = listOf(
            1.0f to 60,
            6.0f to 90,
            3.0f to 90,
            10.0f to 90,
            1.0f to 240,
        )

        var prevPose: StationOrbitalPose? = null
        var lastEffectiveMs = realUtcMs
        for ((speed, frames) in schedule) {
            repeat(frames) {
                realUtcMs += dtMs
                lastEffectiveMs = acc.advance(realUtcMs, dtSec, speed)
                val pose = Sgp4Propagator.propagateToEarthLocal(issElem, lastEffectiveMs)!!
                prevPose?.let { p ->
                    val stepDeg = angleBetweenDeg(
                        p.localPosX.toDouble(), p.localPosY.toDouble(), p.localPosZ.toDouble(),
                        pose.localPosX.toDouble(), pose.localPosY.toDouble(), pose.localPosZ.toDouble(),
                    )
                    assertTrue(
                        "Angular step $stepDeg deg exceeded 0.5 deg at speed=${speed}x",
                        stepDeg <= 0.5,
                    )
                }
                prevPose = pose
            }
        }
        assertEquals("Accumulator must converge strictly to realUtcMillis at 1x", realUtcMs, lastEffectiveMs)
        assertEquals(0.0, acc.accumulatedOffsetMs, 1.0e-6)

        // 2. Sgp4OrbitalPropagatorEngine (OrbitalEngineSession) 3D slerp convergence test
        val session = Sgp4OrbitalPropagatorEngine.createEngineSession()
        var simUtcMs = issElem.epochUtcMillis
        var prevSessionPose: StationOrbitalPose? = null

        for ((speed, frames) in schedule) {
            repeat(frames) {
                simUtcMs += dtMs
                val poses = session.evaluateStationPoses(
                    tleSet = set,
                    showIss = true,
                    showTiangong = true,
                    realUtcMillis = simUtcMs,
                    dtSec = dtSec,
                    speedMultiplier = speed,
                    sunLocalX = 0f,
                    sunLocalY = 0f,
                    sunLocalZ = 1f,
                )
                assertEquals(2, poses.size)
                val issPose = poses.first { it.stationId == StationId.ISS }
                prevSessionPose?.let { p ->
                    val stepDeg = angleBetweenDeg(
                        p.localPosX.toDouble(), p.localPosY.toDouble(), p.localPosZ.toDouble(),
                        issPose.localPosX.toDouble(), issPose.localPosY.toDouble(), issPose.localPosZ.toDouble(),
                    )
                    assertTrue(
                        "Session slerp step $stepDeg deg exceeded 0.5 deg at speed=${speed}x",
                        stepDeg <= 0.5,
                    )
                }
                prevSessionPose = issPose
            }
        }

        val exactRealIss = Sgp4Propagator.propagateToEarthLocal(issElem, simUtcMs, 0f, 0f, 1f)!!
        val finalErrDeg = angleBetweenDeg(
            prevSessionPose!!.localPosX.toDouble(),
            prevSessionPose!!.localPosY.toDouble(),
            prevSessionPose!!.localPosZ.toDouble(),
            exactRealIss.localPosX.toDouble(),
            exactRealIss.localPosY.toDouble(),
            exactRealIss.localPosZ.toDouble(),
        )
        assertEquals("Session must converge to exact real-time UTC pose", 0.0, finalErrDeg, 1.0e-3)

        // 3. Multi-orbit 10x session -> return to 1x must NOT rewind multiple revolutions (< 200 deg total arc)
        session.reset()
        repeat(150) {
            simUtcMs += 250L
            session.evaluateStationPoses(set, true, false, simUtcMs, 0.25f, 10.0f, 0f, 0f, 1f)
        }
        var totalReturnSweepDeg = 0.0
        var lastReturnPose = session.evaluateStationPoses(
            set, true, false, simUtcMs, 0.0f, 1.0f, 0f, 0f, 1f,
        ).first()
        repeat(600) {
            simUtcMs += dtMs
            val cur = session.evaluateStationPoses(
                set, true, false, simUtcMs, dtSec, 1.0f, 0f, 0f, 1f,
            ).first()
            val step = angleBetweenDeg(
                lastReturnPose.localPosX.toDouble(),
                lastReturnPose.localPosY.toDouble(),
                lastReturnPose.localPosZ.toDouble(),
                cur.localPosX.toDouble(),
                cur.localPosY.toDouble(),
                cur.localPosZ.toDouble(),
            )
            assertTrue("Return slerp step $step deg exceeded 0.5 deg", step <= 0.5)
            totalReturnSweepDeg += step
            lastReturnPose = cur
        }
        assertTrue("Expected shortest-arc convergence without multi-orbit rewind", totalReturnSweepDeg < 200.0)
        val exactEnd = Sgp4Propagator.propagateToEarthLocal(issElem, simUtcMs, 0f, 0f, 1f)!!
        val endErr = angleBetweenDeg(
            lastReturnPose.localPosX.toDouble(),
            lastReturnPose.localPosY.toDouble(),
            lastReturnPose.localPosZ.toDouble(),
            exactEnd.localPosX.toDouble(),
            exactEnd.localPosY.toDouble(),
            exactEnd.localPosZ.toDouble(),
        )
        assertEquals(0.0, endErr, 1.0e-3)
    }

    private fun angleBetweenDeg(
        ax: Double,
        ay: Double,
        az: Double,
        bx: Double,
        by: Double,
        bz: Double,
    ): Double {
        val lenA = sqrt(ax * ax + ay * ay + az * az)
        val lenB = sqrt(bx * bx + by * by + bz * bz)
        val cosA = ((ax * bx + ay * by + az * bz) / (lenA * lenB)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cosA))
    }
}
