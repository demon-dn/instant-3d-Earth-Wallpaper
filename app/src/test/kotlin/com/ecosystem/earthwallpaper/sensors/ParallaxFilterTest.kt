package com.ecosystem.earthwallpaper.sensors

import com.ecosystem.earthwallpaper.settings.SyncMode
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WallpaperMode
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParallaxFilterTest {

    @Test
    fun pitchAndRollStrictlyStayWithinParallaxStrengthBound() {
        val filter = ParallaxMotionFilter()
        val config = WallpaperConfig(
            parallaxStrengthDeg = 7.0f,
            autoCenterEnabled = false,
        )

        filter.onOrientationSample(0f, 0f)
        // Extreme 85-degree tilt in both axes
        filter.onOrientationSample(85f, -85f)

        repeat(120) {
            val state = filter.step(0.016f, config)
            assertTrue(abs(state.pitchDeg) <= config.parallaxStrengthDeg + 1e-5f)
            assertTrue(abs(state.rollDeg) <= config.parallaxStrengthDeg + 1e-5f)
        }
    }

    @Test
    fun lowPassFilterSmoothsStepInputGradually() {
        val filter = ParallaxMotionFilter()
        val config = WallpaperConfig(
            parallaxStrengthDeg = 10.0f,
            autoCenterEnabled = false,
        )

        filter.onOrientationSample(0f, 0f)
        val initial = filter.step(0.016f, config)
        assertEquals(0f, initial.pitchDeg, 1e-5f)

        // Sudden 5-degree step
        filter.onOrientationSample(5f, 0f)
        val firstFrame = filter.step(0.016f, config)
        assertTrue(firstFrame.pitchDeg > 0f && firstFrame.pitchDeg < 2.0f)

        var prev = firstFrame.pitchDeg
        repeat(40) {
            val next = filter.step(0.016f, config).pitchDeg
            assertTrue(next >= prev)
            prev = next
        }
        assertTrue(prev > 3.5f)
    }

    @Test
    fun gripAtSixtyDegreesCentersToZeroAndAutoCentersAfterShift() {
        val filter = ParallaxMotionFilter()
        val config = WallpaperConfig(
            parallaxStrengthDeg = 7.0f,
            autoCenterEnabled = true,
        )

        // User picks up phone tilted at 60 degrees pitch, -5 degrees roll.
        filter.resetGrip()
        filter.onOrientationSample(60f, -5f)
        val centered = filter.step(0.016f, config)
        assertEquals(0f, centered.pitchDeg, 1e-5f)
        assertEquals(0f, centered.rollDeg, 1e-5f)

        // User tilts phone another +10 degrees (to 70 deg) and holds it steady.
        filter.onOrientationSample(70f, -5f)
        var peak = 0f
        repeat(20) {
            val state = filter.step(0.033f, config)
            if (state.pitchDeg > peak) peak = state.pitchDeg
        }
        assertTrue(peak > 2.0f)

        // Over ~20 seconds (5 * tau with tau = 4.0s), baseline auto-centers back near 0.
        var settled = peak
        repeat(200) {
            settled = filter.step(0.1f, config).pitchDeg
        }
        assertTrue(abs(settled) < 0.25f)
    }

    @Test
    fun disabledParallaxProducesStrictlyZeroAngles() {
        val filter = ParallaxMotionFilter()
        val disabled = WallpaperConfig(
            parallaxStrengthDeg = 0.0f,
            launcherSwipeParallax = false,
        )

        filter.onOrientationSample(0f, 0f)
        filter.onOrientationSample(40f, -30f)
        filter.setLauncherOffset(1.0f)
        filter.setLauncherZoom(0.5f)

        val state = filter.step(0.05f, disabled)
        assertEquals(0f, state.pitchDeg, 0f)
        assertEquals(0f, state.rollDeg, 0f)
        assertEquals(0f, state.swipeOffsetLonDeg, 0f)
        assertEquals(0f, state.starParallaxX, 0f)
        assertEquals(0f, state.starParallaxY, 0f)
        assertTrue(state.zoomFactor > 1.0f)
    }

    @Test
    fun gyroscopeFallbackIntegratesVelocityAndDecaysDrift() {
        val filter = ParallaxMotionFilter()
        val config = WallpaperConfig(
            parallaxStrengthDeg = 8.0f,
            autoCenterEnabled = true,
        )

        // Angular velocity pulse of 0.5 rad/s around X for 0.1s (~2.86 deg)
        filter.onGyroscopeSample(0.5f, 0f, 0.1f)
        var peakPitch = 0f
        repeat(15) {
            val s = filter.step(0.033f, config)
            if (s.pitchDeg > peakPitch) peakPitch = s.pitchDeg
        }
        assertTrue(peakPitch > 1.0f)

        // Without further gyro motion, drift decays smoothly toward zero.
        var finalPitch = peakPitch
        repeat(200) {
            finalPitch = filter.step(0.1f, config).pitchDeg
        }
        assertTrue(abs(finalPitch) < 0.15f)
    }

    @Test
    fun launcherSwipeAndZoomSmoothlyRespondAndRespectToggle() {
        val filter = ParallaxMotionFilter()
        val enabled = WallpaperConfig(
            parallaxStrengthDeg = 7.0f,
            launcherSwipeParallax = true,
        )

        filter.setLauncherOffset(1.0f)
        filter.setLauncherZoom(1.0f)

        var state = filter.step(0.016f, enabled)
        assertTrue(state.swipeOffsetLonDeg > 0f && state.swipeOffsetLonDeg < 6.0f)
        assertTrue(state.zoomFactor > 1.0f && state.zoomFactor < 1.08f)

        repeat(120) {
            state = filter.step(0.05f, enabled)
        }
        assertEquals(6.0f, state.swipeOffsetLonDeg, 0.05f)
        assertEquals(1.08f, state.zoomFactor, 0.002f)
        // Star parallax shifts inversely to positive swipe
        assertTrue(state.starParallaxX < 0f)

        // Turning launcherSwipeParallax off smoothly returns swipeOffsetLonDeg to 0 while keeping zoom
        val swipeDisabled = enabled.copy(launcherSwipeParallax = false)
        repeat(120) {
            state = filter.step(0.05f, swipeDisabled)
        }
        assertEquals(0f, state.swipeOffsetLonDeg, 0.05f)
        assertEquals(1.08f, state.zoomFactor, 0.002f)
    }

    @Test
    fun skyPitchAndSkyYawSpanPlanetariumRangeAndStayBounded() {
        val filter = ParallaxMotionFilter()
        val config = WallpaperConfig(
            wallpaperMode = WallpaperMode.STARRY_SKY,
            parallaxStrengthDeg = 7.0f,
            autoCenterEnabled = false,
            launcherSwipeParallax = true,
        )

        filter.onOrientationSample(0f, 0f)
        filter.onOrientationSample(40f, -45f)
        filter.setLauncherOffset(0.0f)

        var state = filter.step(0.016f, config)
        repeat(80) {
            state = filter.step(0.05f, config)
            assertTrue(abs(state.skyPitchDeg) <= ParallaxMotionFilter.MAX_SKY_PITCH_DEG + 1e-4f)
            assertTrue(abs(state.skyYawDeg) <= ParallaxMotionFilter.MAX_SKY_YAW_DEG + 1e-4f)
        }
        assertTrue("Expected skyPitchDeg > 25°, got ${state.skyPitchDeg}", state.skyPitchDeg > 25f)
        assertTrue("Expected skyYawDeg < -35°, got ${state.skyYawDeg}", state.skyYawDeg < -35f)
    }

    @Test
    fun sensorActivationPolicyTracksDecorativeTiltSpinAndStarrySky() {
        val decorativeNoParallax = WallpaperConfig(
            wallpaperMode = WallpaperMode.EARTH,
            syncMode = SyncMode.DECORATIVE,
            decorativeTiltSpinEnabled = true,
            parallaxStrengthDeg = 0f,
        )
        assertTrue(ParallaxSensorController.shouldKeepSensorsActive(visible = true, config = decorativeNoParallax))
        assertFalse(ParallaxSensorController.shouldKeepSensorsActive(visible = false, config = decorativeNoParallax))

        val starryNoParallax = decorativeNoParallax.copy(wallpaperMode = WallpaperMode.STARRY_SKY)
        assertFalse(ParallaxSensorController.shouldKeepSensorsActive(visible = true, config = starryNoParallax))

        val starryWithParallax = starryNoParallax.copy(parallaxStrengthDeg = 5.0f)
        assertTrue(ParallaxSensorController.shouldKeepSensorsActive(visible = true, config = starryWithParallax))
    }
}
