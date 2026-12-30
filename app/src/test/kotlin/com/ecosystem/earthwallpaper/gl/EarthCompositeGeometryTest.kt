package com.ecosystem.earthwallpaper.gl

import com.ecosystem.earthwallpaper.model.CameraParallaxState
import com.ecosystem.earthwallpaper.model.SolarState
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.EarthPositionPreset
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EarthCompositeGeometryTest {

    private val geo = EarthCompositeGeometry

    // Mirrors EarthRenderer.computeAdaptivePerspective + android.opengl.Matrix.perspectiveM (column-major).
    private fun perspective(width: Int, height: Int, minAxisFovDeg: Double = 44.0): FloatArray {
        val aspect = width.toFloat() / height.toFloat()
        val minHalfTan = tan(Math.toRadians(minAxisFovDeg * 0.5))
        val fovyRad = if (aspect >= 1f) Math.toRadians(minAxisFovDeg) else 2.0 * atan(minHalfTan / aspect)
        val f = (1.0 / tan(fovyRad / 2.0)).toFloat()
        val near = 0.2f
        val far = 20f
        return FloatArray(16).also { m ->
            m[0] = f / aspect
            m[5] = f
            m[10] = (far + near) / (near - far)
            m[11] = -1f
            m[14] = 2f * far * near / (near - far)
        }
    }

    /** Returns NDC (x, y) of a view-space point. */
    private fun projectNdc(m: FloatArray, x: Float, y: Float, z: Float): Pair<Float, Float> {
        val cx = m[0] * x + m[4] * y + m[8] * z + m[12]
        val cy = m[1] * x + m[5] * y + m[9] * z + m[13]
        val cw = m[3] * x + m[7] * y + m[11] * z + m[15]
        return Pair(cx / cw, cy / cw)
    }

    private fun covers(
        width: Int,
        height: Int,
        scalePercent: Int,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        zoom: Float = 1f,
    ): Boolean {
        val p = perspective(width, height)
        val d = geo.computeCameraDistance(scalePercent / 100f, zoom, 1f)
        return geo.doesEarthCoverAllViewportCorners(
            cameraDistance = d,
            tanHalfFovY = 1f / p[5],
            aspect = p[5] / p[0],
            shiftNdcX = geo.offsetToNdcShift(offsetX),
            shiftNdcY = geo.offsetToNdcShift(offsetY),
        )
    }

    private fun frame(config: WallpaperConfig, parallax: CameraParallaxState) = WallpaperFrameContext(
        config = config,
        solar = SolarState(0f, 0f, 0f, 0f, 0f, 0f, 1f, "00:00 UTC"),
        parallax = parallax,
    )

    @Test
    fun cameraDistanceFollowsScaleAndMatchesPhase1At100Percent() {
        assertEquals(3.40f, geo.computeCameraDistance(1.00f, 1f, 1f), 1e-6f)
        assertEquals(3.40f / 0.30f, geo.computeCameraDistance(0.30f, 1f, 1f), 1e-4f)
        assertEquals(3.40f / 0.50f, geo.computeCameraDistance(0.50f, 1f, 1f), 1e-4f)
        assertEquals(3.40f / 0.67f, geo.computeCameraDistance(0.67f, 1f, 1f), 1e-4f)
        assertEquals(3.40f / 1.20f, geo.computeCameraDistance(1.20f, 1f, 1f), 1e-4f)
        assertEquals(3.40f / 1.50f, geo.computeCameraDistance(1.50f, 1f, 1f), 1e-4f)
        // Lock screen keeps the Phase 1 distance 3.4 / 0.88.
        assertEquals(3.40f / 0.88f, geo.computeCameraDistance(1.00f, 1f, 0.88f), 1e-4f)
        // Extreme zoom clamps at 1.42; out-of-range / NaN scale is sanitized.
        assertEquals(1.42f, geo.computeCameraDistance(1.50f, 4f, 1f), 1e-6f)
        assertEquals(3.40f / 0.30f, geo.computeCameraDistance(0.05f, 1f, 1f), 1e-4f)
        assertEquals(3.40f, geo.computeCameraDistance(Float.NaN, Float.NaN, 1f), 1e-6f)
    }

    @Test
    fun cloudAutoScaleIs120PercentAndManualScaleOtherwise() {
        val clouds = WallpaperConfig(cloudMode = CloudMode.BASIC_PROCEDURAL, earthScalePercent = 50)
        assertEquals(120, clouds.effectiveEarthScalePercent())
        assertEquals(50, clouds.copy(cloudMode = CloudMode.OFF).effectiveEarthScalePercent())
    }

    @Test
    fun frustumShiftPlacesEarthCenterAtOffsetForAllPresets() {
        val base = perspective(1080, 2400)
        val shifted = FloatArray(16)
        for (preset in EarthPositionPreset.entries) {
            val sx = geo.offsetToNdcShift(preset.offsetX)
            val sy = geo.offsetToNdcShift(preset.offsetY)
            geo.applyFrustumShift(base, shifted, sx, sy)
            val (ndcX, ndcY) = projectNdc(shifted, 0f, 0f, -3.4f)
            assertEquals(preset.name, preset.offsetX * 0.78f, ndcX, 1e-5f)
            assertEquals(preset.name, preset.offsetY * 0.78f, ndcY, 1e-5f)
            // Only column 2 (x/y) changes: base stays untouched.
            for (i in 0 until 16) if (i != 8 && i != 9) assertEquals(base[i], shifted[i], 0f)
        }
    }

    @Test
    fun frustumShiftIsPureScreenTranslationSoSilhouetteStaysCircular() {
        val base = perspective(1080, 2400)
        val shifted = FloatArray(16)
        geo.applyFrustumShift(base, shifted, 0.36f, -0.34f)
        val points = listOf(
            Triple(0.9f, 0.1f, -2.5f),
            Triple(-0.7f, 0.6f, -3.9f),
            Triple(0.2f, -0.98f, -3.1f),
            Triple(0f, 1f, -3.4f),
        )
        for ((x, y, z) in points) {
            val (bx, by) = projectNdc(base, x, y, z)
            val (px, py) = projectNdc(shifted, x, y, z)
            assertEquals(0.36f, px - bx, 1e-5f)
            assertEquals(-0.34f, py - by, 1e-5f)
        }
    }

    @Test
    fun cornerRayFormulaIsConsistentWithShiftedProjection() {
        val base = perspective(1080, 2400)
        val shifted = FloatArray(16)
        val sx = 0.36f
        val sy = -0.41f
        geo.applyFrustumShift(base, shifted, sx, sy)
        for ((nx, ny) in listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)) {
            val rx = (nx - sx) / base[0]
            val ry = (ny - sy) / base[5]
            val (px, py) = projectNdc(shifted, rx, ry, -1f)
            assertEquals(nx, px, 1e-5f)
            assertEquals(ny, py, 1e-5f)
        }
    }

    @Test
    fun cornerCoverageAcrossScalesAndScreens() {
        for (scale in listOf(30, 50, 67, 100, 120, 150)) {
            assertFalse("portrait $scale%", covers(1080, 2400, scale))
            assertFalse("square $scale%", covers(1080, 1080, scale))
        }
        // Extreme zoom: square screen fully covered at 150 % x 1.6 zoom.
        assertTrue(covers(1080, 1080, 150, zoom = 1.6f))
        // Camera very close / inside the opaque sphere covers any portrait screen.
        val p = perspective(1080, 2400)
        assertTrue(geo.doesEarthCoverAllViewportCorners(1.1f, 1f / p[5], p[5] / p[0], 0f, 0f))
        assertTrue(geo.doesEarthCoverAllViewportCorners(0.9f, 1f / p[5], p[5] / p[0], 0.7f, 0.7f))
        // Shifting a covering Earth far into a corner uncovers the opposite corners.
        assertFalse(covers(1080, 1080, 150, offsetX = 1f, offsetY = 1f, zoom = 1.6f))
    }

    @Test
    fun cornerCoverageForPositionPresets() {
        for (preset in EarthPositionPreset.entries) {
            assertFalse(preset.name, covers(1080, 2400, 100, preset.offsetX, preset.offsetY))
        }
        // TOP / BOTTOM are mirror images.
        assertEquals(
            covers(1080, 1080, 150, 0f, 0.1f, zoom = 1.6f),
            covers(1080, 1080, 150, 0f, -0.1f, zoom = 1.6f),
        )
    }

    @Test
    fun skyBackgroundRuleMatchesSpec() {
        // Phase 1 reference: 100 % + CENTER + OFF -> pure #000000.
        assertFalse(
            geo.shouldRenderSkyBackground(CloudMode.OFF, 100f, 0f, 0f, covers(1080, 2400, 100)),
        )
        // 120 % auto-scale with clouds on a 1080x2400 portrait screen: space visible -> stars.
        val portrait120 = covers(1080, 2400, 120)
        assertFalse(portrait120)
        assertTrue(geo.shouldRenderSkyBackground(CloudMode.BASIC_PROCEDURAL, 120f, 0f, 0f, portrait120))
        // 120 % on a square screen is also uncovered -> stars.
        assertTrue(
            geo.shouldRenderSkyBackground(CloudMode.BASIC_PROCEDURAL, 120f, 0f, 0f, covers(1080, 1080, 120)),
        )
        assertTrue(geo.shouldRenderSkyBackground(CloudMode.PRO_SATELLITE, 100f, 0f, 0f, false))
        // Clouds OFF: smaller than 100 % or moved off-center -> stars.
        assertTrue(geo.shouldRenderSkyBackground(CloudMode.OFF, 67f, 0f, 0f, false))
        assertTrue(geo.shouldRenderSkyBackground(CloudMode.OFF, 100f, 0f, -0.52f, false))
        assertTrue(geo.shouldRenderSkyBackground(CloudMode.OFF, 100f, 0.01f, 0f, false))
        assertFalse(geo.shouldRenderSkyBackground(CloudMode.OFF, 100f, 0.005f, -0.005f, false))
        assertFalse(geo.shouldRenderSkyBackground(CloudMode.OFF, 150f, 0f, 0f, false))
        // Fully covered screen never renders stars, even with clouds.
        assertFalse(geo.shouldRenderSkyBackground(CloudMode.BASIC_PROCEDURAL, 150f, 0.3f, 0f, true))
        assertFalse(geo.shouldRenderSkyBackground(CloudMode.OFF, 30f, 0f, 0f, true))
    }

    @Test
    fun starParallaxIsAttenuatedTo028OfEarth() {
        val config = WallpaperConfig(customLatitudeDeg = 30f)
        val still = frame(config, CameraParallaxState(0f, 0f, 0f, 1f, 0f, 0f))
        val moved = frame(config, CameraParallaxState(10f, 8f, 4f, 1f, 0f, 0f))

        val earthAnchor = geo.computeObserverCameraPitchDeg(still)
        assertEquals(earthAnchor, geo.computeSkyPitchDeg(still), 1e-5f)

        val earthPitchDelta = geo.computeObserverCameraPitchDeg(moved) - earthAnchor
        val skyPitchDelta = geo.computeSkyPitchDeg(moved) - earthAnchor
        assertEquals(10f, earthPitchDelta, 1e-4f)
        assertEquals(10f * 0.28f, skyPitchDelta, 1e-4f)

        val earthLon = geo.computeCameraOrbitLonDeg(moved.parallax)
        val skyLon = geo.computeSkyOrbitLonDeg(moved.parallax)
        assertEquals(12f, earthLon, 1e-5f)
        assertEquals(12f * 0.28f, skyLon, 1e-5f)
        assertTrue(abs(skyLon) < abs(earthLon))
        assertEquals(0f, geo.computeSkyOrbitLonDeg(still.parallax), 0f)
        // EarthRenderer keeps the 1.00x Phase 1 response.
        assertEquals(geo.computeObserverCameraPitchDeg(moved), EarthRenderer.computeObserverCameraPitchDeg(moved), 0f)
    }

    @Test
    fun smoothedPoseSnapsFirstFrameThenDampsMonotonicallyWithoutOvershoot() {
        val pose = EarthCompositeGeometry.SmoothedPoseState()
        pose.update(0.30f, 0f, 0f, 0.5f)
        assertTrue(pose.initialized)
        assertEquals(0.30f, pose.currentScale, 0f)

        var prevScale = pose.currentScale
        var prevY = pose.currentOffsetY
        var prevStep = Float.MAX_VALUE
        repeat(240) {
            pose.update(1.50f, 0f, -0.52f, 1f / 60f)
            val step = pose.currentScale - prevScale
            assertTrue("scale must not decrease", step >= 0f)
            assertTrue("no overshoot", pose.currentScale <= 1.50f)
            // Steps shrink geometrically; only the final sub-0.1 % snap may exceed the previous step.
            val snapSlack = EarthCompositeGeometry.SmoothedPoseState.SNAP_EPSILON * 1.5f
            assertTrue("steps shrink (no jerk)", step <= prevStep + snapSlack)
            assertTrue(pose.currentOffsetY <= prevY && pose.currentOffsetY >= -0.52f)
            prevStep = step
            prevScale = pose.currentScale
            prevY = pose.currentOffsetY
        }
        // Settles exactly on the target (snap) so 100 % / center predicates are reachable.
        assertEquals(1.50f, pose.currentScale, 0f)
        assertEquals(-0.52f, pose.currentOffsetY, 0f)
    }

    @Test
    fun smoothedPoseAlphaIsFrameRateIndependentAndSanitized() {
        val a = EarthCompositeGeometry.SmoothedPoseState()
        val b = EarthCompositeGeometry.SmoothedPoseState()
        a.update(1f, 0f, 0f, 0f)
        b.update(1f, 0f, 0f, 0f)
        a.update(0.5f, 0.4f, 0f, 0.06f)
        b.update(0.5f, 0.4f, 0f, 0.03f)
        b.update(0.5f, 0.4f, 0f, 0.03f)
        assertEquals(a.currentScale, b.currentScale, 1e-5f)
        assertEquals(a.currentOffsetX, b.currentOffsetX, 1e-5f)
        // One step at dt = tau moves 1 - 1/e of the way.
        val c = EarthCompositeGeometry.SmoothedPoseState()
        c.update(1f, 0f, 0f, 0f)
        c.update(1.5f, 0f, 0f, 0.12f)
        assertEquals(1f + 0.5f * (1f - kotlin.math.exp(-1f)), c.currentScale, 1e-5f)
        // dt = 0 freezes; NaN targets are sanitized.
        val frozen = c.currentScale
        c.update(0.3f, 0f, 0f, 0f)
        assertEquals(frozen, c.currentScale, 0f)
        val d = EarthCompositeGeometry.SmoothedPoseState()
        d.update(Float.NaN, Float.NaN, 5f, Float.NaN)
        assertEquals(1f, d.currentScale, 0f)
        assertEquals(0f, d.currentOffsetX, 0f)
        assertEquals(1f, d.currentOffsetY, 0f)
        d.reset()
        assertFalse(d.initialized)
    }

    @Test
    fun compositeTelephotoOpticsHonors500RFloorAndKeepsMoonUnclippedAcrossScales() {
        val baseFovDeg = 46.0
        val scenicOuterMoonPlusNear = 2.35f * 1.08f + 0.273f + 0.20f // 3.011 R
        val scalesPercent = listOf(30, 100, 150, 225, 260)
        val zooms = listOf(1.0f, 1.08f)
        val locks = listOf(1.0f, EarthRenderer.LOCK_SCREEN_SCALE)

        for (baseDistance in listOf(5.85f, 6.20f)) {
            for (zoom in zooms) {
                for (lock in locks) {
                    var prevFov = Double.MAX_VALUE
                    for (pct in scalesPercent) {
                        val optics = geo.computeCompositeOptics(
                            scale = pct / 100f,
                            safeZoom = zoom,
                            lockScale = lock,
                            baseDistance = baseDistance,
                            baseFovDeg = baseFovDeg,
                        )
                        assertTrue(
                            "cameraDistance (${optics.cameraDistance}) must stay >= 5.00 R",
                            optics.cameraDistance >= EarthCompositeGeometry.COMPOSITE_MIN_CAMERA_DISTANCE,
                        )
                        assertTrue(
                            "cameraDistance must safely clear Moon near transit ($scenicOuterMoonPlusNear)",
                            optics.cameraDistance > scenicOuterMoonPlusNear,
                        )
                        assertTrue(
                            "minAxisFovDeg (${optics.minAxisFovDeg}) must stay within [18, 46]",
                            optics.minAxisFovDeg in EarthCompositeGeometry.COMPOSITE_MIN_TELEPHOTO_FOV_DEG..baseFovDeg,
                        )
                        assertTrue(
                            "FOV must not increase as scale grows ($prevFov -> ${optics.minAxisFovDeg})",
                            optics.minAxisFovDeg <= prevFov + 1e-9,
                        )
                        prevFov = optics.minAxisFovDeg
                    }
                }
            }
        }

        // SCENIC at 100% stays at base distance 5.85 R and full 46 deg FOV.
        val scenic100 = geo.computeCompositeOptics(1.00f, 1.0f, 1.0f, 5.85f, baseFovDeg)
        assertEquals(5.85f, scenic100.cameraDistance, 1e-5f)
        assertEquals(46.0, scenic100.minAxisFovDeg, 1e-6)

        // SCENIC at 260% pins camera at 5.00 R and narrows minAxisFovDeg to ~21.6 deg.
        val scenic260 = geo.computeCompositeOptics(2.60f, 1.0f, 1.0f, 5.85f, baseFovDeg)
        assertEquals(5.00f, scenic260.cameraDistance, 1e-6f)
        assertEquals(21.63, scenic260.minAxisFovDeg, 0.15)

        // Near-transit Moon angular diameter at 5.00 R (with max 1.08x eccentricity) stays < 60% of Earth's.
        val nearTransitMoonDist = EarthCompositeGeometry.COMPOSITE_MIN_CAMERA_DISTANCE - 2.35 * 1.08 // 2.462 R
        val moonToEarthAngularRatio =
            asin(0.273 / nearTransitMoonDist) / asin(1.0 / EarthCompositeGeometry.COMPOSITE_MIN_CAMERA_DISTANCE.toDouble())
        assertTrue(
            "Moon angular ratio ($moonToEarthAngularRatio) must stay < 0.60 so transits never clip",
            moonToEarthAngularRatio < 0.60 && moonToEarthAngularRatio > 0.50,
        )

        // Landscape / LivePreviewSurface (aspect = 1.5) must NOT clamp ~21.6 deg back up to 24.0 deg.
        val landscapeProj = FloatArray(16)
        EarthRenderer.computeAdaptivePerspective(
            outProjection = landscapeProj,
            width = 1500,
            height = 1000,
            minAxisFovDeg = scenic260.minAxisFovDeg,
            nearPlane = 0.2f,
            farPlane = 180.0f,
        )
        val appliedFovyDeg = Math.toDegrees(2.0 * atan(1.0 / landscapeProj[5].toDouble()))
        assertEquals(scenic260.minAxisFovDeg, appliedFovyDeg, 1e-2)
        assertTrue("Expected telephoto FOV < 22 deg on aspect 1.5, got $appliedFovyDeg", appliedFovyDeg < 22.0)

        // Lower clamp is 16.0 deg on landscape.
        EarthRenderer.computeAdaptivePerspective(landscapeProj, 1500, 1000, 10.0, 0.2f, 180.0f)
        val clampedFovyDeg = Math.toDegrees(2.0 * atan(1.0 / landscapeProj[5].toDouble()))
        assertEquals(16.0, clampedFovyDeg, 1e-2)
    }

    @Test
    fun scaleLockOffsetForOpticsPreservesInvariantNdcShiftAndMaxScaleReaches260Percent() {
        val baseFovDeg = 46.0
        for (baseDistance in listOf(5.85f, 6.20f)) {
            for (baseOffset in listOf(0.22f, 0.10f)) {
                val expectedNdcFactor = baseOffset / (baseDistance * tan(Math.toRadians(baseFovDeg * 0.5)))
                for (pct in listOf(30, 80, 100, 120, 180, 225, 260)) {
                    val optics = geo.computeCompositeOptics(
                        scale = pct / 100f,
                        safeZoom = 1.08f,
                        lockScale = EarthRenderer.LOCK_SCREEN_SCALE,
                        baseDistance = baseDistance,
                        baseFovDeg = baseFovDeg,
                    )
                    val scaledOffset = geo.scaleLockOffsetForOptics(baseOffset, optics, baseDistance, baseFovDeg)
                    val actualNdcFactor =
                        scaledOffset / (optics.cameraDistance * tan(Math.toRadians(optics.minAxisFovDeg * 0.5)))
                    assertEquals("scale=$pct%", expectedNdcFactor, actualNdcFactor, 1e-5)
                }
            }
        }
        assertEquals(
            0f,
            geo.scaleLockOffsetForOptics(0f, EarthCompositeGeometry.CompositeCameraOptics(5.0f, 21.6), 5.85f, 46.0),
            0f,
        )

        // SmoothedPoseState(maxScale = 2.60f) reaches 2.60f; default SmoothedPoseState() clamps at 1.50f.
        val earthMoonPose = EarthCompositeGeometry.SmoothedPoseState(
            maxScale = EarthCompositeGeometry.MAX_EARTH_MOON_SCALE,
        )
        earthMoonPose.update(1.20f, 0f, 0f, 0f)
        repeat(240) { earthMoonPose.update(3.00f, 0f, 0f, 1f / 60f) }
        assertEquals(2.60f, earthMoonPose.currentScale, 0f)

        val earthOnlyPose = EarthCompositeGeometry.SmoothedPoseState()
        earthOnlyPose.update(1.00f, 0f, 0f, 0f)
        repeat(240) { earthOnlyPose.update(2.60f, 0f, 0f, 1f / 60f) }
        assertEquals(1.50f, earthOnlyPose.currentScale, 0f)
    }
}
