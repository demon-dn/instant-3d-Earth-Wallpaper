package com.ecosystem.earthwallpaper.astronomy

import com.ecosystem.earthwallpaper.settings.CameraAnchor
import com.ecosystem.earthwallpaper.settings.SyncMode
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.time.Instant
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SolarPositionCalculatorTest {

    private fun utcMillis(iso: String): Long = Instant.parse(iso).toEpochMilli()

    @Test
    fun subsolarLongitudesMatchReferenceUtcCheckpoints() {
        val calc = SolarPositionCalculator()
        val config = WallpaperConfig(
            syncMode = SyncMode.REAL_TIME_UTC,
            cameraAnchor = CameraAnchor.USER_TIMEZONE,
        )

        val midnight = calc.evaluate(utcMillis("2025-03-22T00:00:00Z"), 0, 0.016f, config)
        assertEquals(180.0f, abs(midnight.subsolarLonDeg), 1e-3f)
        assertEquals("00:00 UTC", midnight.utcLabel)

        val morning = calc.evaluate(utcMillis("2025-03-22T06:00:00Z"), 0, 0.016f, config)
        assertEquals(90.0f, morning.subsolarLonDeg, 1e-3f)
        assertEquals("06:00 UTC", morning.utcLabel)

        val noon = calc.evaluate(utcMillis("2025-03-22T12:00:00Z"), 0, 0.016f, config)
        assertEquals(0.0f, noon.subsolarLonDeg, 1e-3f)
        assertEquals("12:00 UTC", noon.utcLabel)

        val evening = calc.evaluate(utcMillis("2025-03-22T18:00:00Z"), 0, 0.016f, config)
        assertEquals(-90.0f, evening.subsolarLonDeg, 1e-3f)
        assertEquals("18:00 UTC", evening.utcLabel)
    }

    @Test
    fun negativeEpochMillisHandledCorrectlyByFloorMod() {
        val calc = SolarPositionCalculator()
        val config = WallpaperConfig(syncMode = SyncMode.REAL_TIME_UTC)

        // 1969-12-31T06:00:00Z -> -18 hours from Unix epoch
        val preEpoch = calc.evaluate(utcMillis("1969-12-31T06:00:00Z"), 0, 0.016f, config)
        assertEquals(90.0f, preEpoch.subsolarLonDeg, 1e-3f)
        assertEquals("06:00 UTC", preEpoch.utcLabel)
    }

    @Test
    fun seasonalDeclinationMatchesEquinoxesAndSolstices() {
        val calc = SolarPositionCalculator()
        val config = WallpaperConfig(syncMode = SyncMode.REAL_TIME_UTC)

        val marchEquinox = calc.evaluate(utcMillis("2025-03-22T12:00:00Z"), 0, 0.016f, config)
        assertEquals(0.0f, marchEquinox.declinationDeg, 0.5f)

        val juneSolstice = calc.evaluate(utcMillis("2025-06-21T12:00:00Z"), 0, 0.016f, config)
        assertEquals(23.44f, juneSolstice.declinationDeg, 0.2f)

        val septEquinox = calc.evaluate(utcMillis("2025-09-22T12:00:00Z"), 0, 0.016f, config)
        assertEquals(0.0f, septEquinox.declinationDeg, 0.6f)

        val decSolstice = calc.evaluate(utcMillis("2025-12-21T12:00:00Z"), 0, 0.016f, config)
        assertEquals(-23.44f, decSolstice.declinationDeg, 0.2f)
    }

    @Test
    fun userTimezoneAndCustomLongitudeOrientSunRelativeToAnchor() {
        val calc = SolarPositionCalculator()
        val tzConfig = WallpaperConfig(
            syncMode = SyncMode.REAL_TIME_UTC,
            cameraAnchor = CameraAnchor.USER_TIMEZONE,
            customLongitudeDeg = null,
        )

        // At 06:00 UTC sun is at +90°E; user in UTC+6 (offset +6h -> +90°E) sees noon (+Z).
        val utcPlus6OffsetMs = 6 * 3_600_000
        val localNoon = calc.evaluate(utcMillis("2025-03-22T06:00:00Z"), utcPlus6OffsetMs, 0.016f, tzConfig)
        assertTrue(localNoon.sunDirZ > 0.99f)
        assertEquals(0.0f, localNoon.sunDirX, 1e-3f)

        // Custom longitude override at 0° at 06:00 UTC -> sun is +90° East (+X).
        val customConfig = tzConfig.copy(customLongitudeDeg = 0.0f)
        val morningEast = calc.evaluate(utcMillis("2025-03-22T06:00:00Z"), utcPlus6OffsetMs, 0.016f, customConfig)
        assertTrue(morningEast.sunDirX > 0.99f)
        assertEquals(0.0f, morningEast.sunDirZ, 1e-3f)
    }

    @Test
    fun terminatorViewMaintainsObliqueSunAndRotatesEarthAt15DegPerHour() {
        val calc = SolarPositionCalculator()
        val terminatorConfig = WallpaperConfig(
            syncMode = SyncMode.REAL_TIME_UTC,
            cameraAnchor = CameraAnchor.TERMINATOR_VIEW,
        )

        val t0 = calc.evaluate(utcMillis("2025-03-22T12:00:00Z"), 0, 0.016f, terminatorConfig)
        val t1 = calc.evaluate(utcMillis("2025-03-22T13:00:00Z"), 0, 0.016f, terminatorConfig)

        // Sun vector stays at semi-side terminator angle in camera space.
        assertEquals(t0.sunDirX, t1.sunDirX, 1e-4f)
        assertEquals(t0.sunDirZ, t1.sunDirZ, 1e-4f)
        assertTrue(t0.sunDirX > 0.8f && t0.sunDirZ > 0.2f)

        // Earth yaw advances by 15 degrees (pi/12 rad) over 1 UTC hour.
        val expectedDeltaRad = Math.toRadians(15.0).toFloat()
        val actualDelta = angularDiffRad(t0.earthYawRad, t1.earthYawRad)
        assertEquals(expectedDeltaRad, abs(actualDelta), 1e-3f)
    }

    @Test
    fun sunDirectionIsUnitLengthAcrossModes() {
        val calc = SolarPositionCalculator()
        val configs = listOf(
            WallpaperConfig(syncMode = SyncMode.REAL_TIME_UTC, cameraAnchor = CameraAnchor.USER_TIMEZONE),
            WallpaperConfig(syncMode = SyncMode.REAL_TIME_UTC, cameraAnchor = CameraAnchor.TERMINATOR_VIEW),
            WallpaperConfig(syncMode = SyncMode.DECORATIVE, decorativeSpeedMultiplier = 2.5f),
        )
        val timestamps = listOf(
            utcMillis("2025-01-15T03:45:00Z"),
            utcMillis("2025-06-21T14:20:00Z"),
            utcMillis("2025-12-21T21:10:00Z"),
        )

        for (cfg in configs) {
            for (ts in timestamps) {
                val state = calc.evaluate(ts, -18_000_000, 0.033f, cfg)
                val len = sqrt(
                    state.sunDirX * state.sunDirX +
                        state.sunDirY * state.sunDirY +
                        state.sunDirZ * state.sunDirZ,
                )
                assertEquals(1.0f, len, 1e-5f)
            }
        }
    }

    @Test
    fun decorativeModeScalesRotationSpeedAndWrapsCloudDrift() {
        val slowCalc = SolarPositionCalculator()
        val fastCalc = SolarPositionCalculator()

        val slowConfig = WallpaperConfig(
            syncMode = SyncMode.DECORATIVE,
            decorativeSpeedMultiplier = 0.5f,
        )
        val fastConfig = WallpaperConfig(
            syncMode = SyncMode.DECORATIVE,
            decorativeSpeedMultiplier = 3.0f,
        )

        val ts = utcMillis("2025-05-01T12:00:00Z")
        val slowState = slowCalc.evaluate(ts, 0, 0.2f, slowConfig)
        val fastState = fastCalc.evaluate(ts, 0, 0.2f, fastConfig)

        // Ratio of angular speeds must equal 3.0 / 0.5 = 6.0
        assertEquals(6.0f, fastState.earthYawRad / slowState.earthYawRad, 1e-4f)

        // Long integration wraps cleanly in [0, 2*pi)
        val twoPi = (2.0 * Math.PI).toFloat()
        var latest = slowState
        repeat(5000) {
            latest = fastCalc.evaluate(ts, 0, 0.2f, fastConfig)
            assertTrue(latest.earthYawRad >= 0f && latest.earthYawRad < twoPi)
            assertTrue(latest.cloudDriftRad >= 0f && latest.cloudDriftRad < twoPi)
        }
    }

    @Test
    fun decorativeTiltSpinAcceleratesRightAndReversesLeftWithDeadzoneAndInertia() {
        val calcRight = SolarPositionCalculator()
        val calcLeft = SolarPositionCalculator()
        val config = WallpaperConfig(
            syncMode = SyncMode.DECORATIVE,
            decorativeTiltSpinEnabled = true,
            decorativeSpeedMultiplier = 1.0f,
        )
        val ts = utcMillis("2025-05-01T12:00:00Z")

        var prevRight = calcRight.evaluate(ts, 0, 0.05f, config, tiltRollDeg = 18.0f).earthYawRad
        var prevLeft = calcLeft.evaluate(ts, 0, 0.05f, config, tiltRollDeg = -18.0f).earthYawRad

        var forwardSteps = 0
        var reverseSteps = 0
        repeat(15) {
            val nextRight = calcRight.evaluate(ts, 0, 0.05f, config, tiltRollDeg = 18.0f).earthYawRad
            val nextLeft = calcLeft.evaluate(ts, 0, 0.05f, config, tiltRollDeg = -18.0f).earthYawRad
            if (angularDiffRad(prevRight, nextRight) > 0f) forwardSteps++
            if (angularDiffRad(prevLeft, nextLeft) < 0f) reverseSteps++
            prevRight = nextRight
            prevLeft = nextLeft
        }
        assertEquals(15, forwardSteps)
        assertTrue("Expected negative yaw progression on left tilt, got $reverseSteps", reverseSteps >= 12)

        // Returning to deadzone (|roll| < 0.6 deg) smoothly damps negative spin back to calm positive base drift
        repeat(60) {
            calcLeft.evaluate(ts, 0, 0.05f, config, tiltRollDeg = 0.4f)
        }
        val before = calcLeft.evaluate(ts, 0, 0.05f, config, tiltRollDeg = 0.4f).earthYawRad
        val after = calcLeft.evaluate(ts, 0, 0.05f, config, tiltRollDeg = 0.4f).earthYawRad
        assertTrue(angularDiffRad(before, after) > 0f)
    }

    @Test
    fun decorativeTiltSpinDisabledIgnoresTiltInput() {
        val calcFlat = SolarPositionCalculator()
        val calcTilted = SolarPositionCalculator()
        val config = WallpaperConfig(
            syncMode = SyncMode.DECORATIVE,
            decorativeTiltSpinEnabled = false,
            decorativeSpeedMultiplier = 1.5f,
        )
        val ts = utcMillis("2025-05-01T12:00:00Z")

        val s1 = calcFlat.evaluate(ts, 0, 0.1f, config, tiltRollDeg = 0f)
        val s2 = calcTilted.evaluate(ts, 0, 0.1f, config, tiltRollDeg = -25f)
        assertEquals(s1.earthYawRad, s2.earthYawRad, 1e-6f)
    }

    @Test
    fun cloudDriftScalesWithSpeedMultiplierAndBatterySaver() {
        val ts = utcMillis("2025-05-01T12:00:00Z")
        fun drift(speed: Float, batterySaver: Boolean): Float =
            SolarPositionCalculator().evaluate(
                ts, 0, 0.2f, WallpaperConfig(cloudSpeedMultiplier = speed), 0f, batterySaver,
            ).cloudDriftRad

        val base = drift(1.0f, false)
        assertEquals(0.2f * 0.008f, base, 1e-7f)
        // Legacy 4-arg overload keeps the default 1.0x speed.
        assertEquals(base, SolarPositionCalculator().evaluate(ts, 0, 0.2f, WallpaperConfig()).cloudDriftRad, 1e-7f)
        assertEquals(base * 2.5f, drift(2.5f, false), 1e-7f)
        assertEquals(base * 0.5f, drift(1.0f, true), 1e-7f)
        assertEquals(base * 1.5f, drift(3.0f, true), 1e-7f)
        assertEquals(0f, drift(0f, false), 0f)
    }

    @Test
    fun zeroCloudSpeedPausesDriftWithoutResettingPhase() {
        val calc = SolarPositionCalculator()
        val ts = utcMillis("2025-05-01T12:00:00Z")
        val moving = WallpaperConfig(cloudSpeedMultiplier = 1.0f)
        val paused = moving.copy(cloudSpeedMultiplier = 0f)

        repeat(10) { calc.evaluate(ts, 0, 0.1f, moving) }
        val accumulated = calc.evaluate(ts, 0, 0.1f, moving).cloudDriftRad
        assertTrue(accumulated > 0f)

        repeat(20) { assertEquals(accumulated, calc.evaluate(ts, 0, 0.1f, paused).cloudDriftRad, 0f) }

        val resumed = calc.evaluate(ts, 0, 0.1f, moving).cloudDriftRad
        assertEquals(accumulated + 0.1f * 0.008f, resumed, 1e-6f)
    }

    private fun angularDiffRad(a: Float, b: Float): Float {
        val sinD = sin((b - a).toDouble())
        val cosD = cos((b - a).toDouble())
        return kotlin.math.atan2(sinD, cosD).toFloat()
    }
}
