package com.ecosystem.earthwallpaper.gl

import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.sqrt
import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarsGeometryTest {

    @Test
    fun moonHypertrophyIsMonotonicAndRespectsMinFloorAndCap() {
        val scales = listOf(1.0f, 1.5f, 2.5f, 4.0f, 5.0f)
        val radii = scales.map { scale ->
            MarsMoonsGeometry.computeHypertrophiedRadius(
                physicalRadius = MarsCelestialState.DEFAULT.phobos.meanRadiusMarsRadii,
                distToCam = 4.0f,
                viewportHeight = 2400,
                scaleMultiplier = scale,
            )
        }

        for (i in 0 until radii.lastIndex) {
            assertTrue(
                "Expected radius at scale ${scales[i]} (${radii[i]}) < radius at ${scales[i + 1]} (${radii[i + 1]})",
                radii[i] < radii[i + 1],
            )
        }

        // Tiny physical radius at far distance still honors minimum angular pixel floor (or MIN_BASE_WORLD_RADIUS).
        val farTiny = MarsMoonsGeometry.computeHypertrophiedRadius(
            physicalRadius = 0.0001f,
            distToCam = 12.0f,
            viewportHeight = 1080,
            scaleMultiplier = 1.0f,
            minPx = 12.0f,
        )
        assertTrue(
            "Expected far tiny moon to hit at least MIN_BASE_WORLD_RADIUS",
            farTiny >= MarsMoonsGeometry.MIN_BASE_WORLD_RADIUS,
        )

        // Huge physical radius gets capped by MAX_BASE_WORLD_RADIUS * scaleMultiplier.
        val cappedAt1x = MarsMoonsGeometry.computeHypertrophiedRadius(
            physicalRadius = 10.0f,
            distToCam = 4.0f,
            viewportHeight = 2400,
            scaleMultiplier = 1.0f,
        )
        assertEquals(MarsMoonsGeometry.MAX_BASE_WORLD_RADIUS, cappedAt1x, 1e-6f)

        val cappedAtMax = MarsMoonsGeometry.computeHypertrophiedRadius(
            physicalRadius = 10.0f,
            distToCam = 4.0f,
            viewportHeight = 2400,
            scaleMultiplier = WallpaperConfig.MAX_MARS_MOONS_SCALE,
        )
        assertEquals(
            MarsMoonsGeometry.MAX_BASE_WORLD_RADIUS * WallpaperConfig.MAX_MARS_MOONS_SCALE,
            cappedAtMax,
            1e-5f,
        )
    }

    @Test
    fun phobosAndDeimosTriaxialMeshesAreValidAndOrdered() {
        val phobos = MarsMoonsGeometry.buildTriaxialMoonGeometry(
            axisX = MarsMoonsGeometry.PHOBOS_AXIS_X,
            axisY = MarsMoonsGeometry.PHOBOS_AXIS_Y,
            axisZ = MarsMoonsGeometry.PHOBOS_AXIS_Z,
            includeStickneyCrater = true,
        )
        val deimos = MarsMoonsGeometry.buildTriaxialMoonGeometry(
            axisX = MarsMoonsGeometry.DEIMOS_AXIS_X,
            axisY = MarsMoonsGeometry.DEIMOS_AXIS_Y,
            axisZ = MarsMoonsGeometry.DEIMOS_AXIS_Z,
            includeStickneyCrater = false,
        )

        for ((name, mesh) in listOf("Phobos" to phobos, "Deimos" to deimos)) {
            assertTrue("$name vertexCount must fit GL_UNSIGNED_SHORT", mesh.vertexCount < 65_535)
            assertTrue("$name must have non-empty indices", mesh.indexCount > 0)

            var maxAbsX = 0f
            var maxAbsY = 0f
            var maxAbsZ = 0f
            val stride = SphereMesh.FLOATS_PER_VERTEX
            for (v in 0 until mesh.vertexCount) {
                val base = v * stride
                for (f in 0 until stride) {
                    val value = mesh.vertices[base + f]
                    assertTrue("$name vertex[$v][$f] is not finite: $value", value.isFinite())
                }
                val x = abs(mesh.vertices[base])
                val y = abs(mesh.vertices[base + 1])
                val z = abs(mesh.vertices[base + 2])
                if (x > maxAbsX) maxAbsX = x
                if (y > maxAbsY) maxAbsY = y
                if (z > maxAbsZ) maxAbsZ = z

                val nx = mesh.vertices[base + 3]
                val ny = mesh.vertices[base + 4]
                val nz = mesh.vertices[base + 5]
                val nLen = sqrt(nx * nx + ny * ny + nz * nz)
                assertEquals("$name normal[$v] must be unit length", 1.0f, nLen, 1e-3f)
            }

            assertTrue(
                "$name semi-axes must satisfy Rx > Ry > Rz (got $maxAbsX, $maxAbsY, $maxAbsZ)",
                maxAbsX > maxAbsY && maxAbsY > maxAbsZ,
            )

            for (idx in mesh.indices) {
                val uIdx = idx.toInt() and 0xFFFF
                assertTrue("$name index out of bounds: $uIdx", uIdx in 0 until mesh.vertexCount)
            }
        }
    }

    @Test
    fun marsGlobeMeshFitsUnsignedShortIndexLimit() {
        val mars = buildSphereGeometry(stacks = MarsRenderer.MARS_STACKS, slices = MarsRenderer.MARS_SLICES)
        assertEquals((80 + 1) * (160 + 1), mars.vertexCount)
        assertTrue(mars.vertexCount < 65_535)
    }

    @Test
    fun orbitLoopVerticesAreFiniteAndMatchSemiMajorRadius() {
        val r = MarsCelestialState.DEFAULT.phobos.orbitSemiMajorMarsRadii
        val verts = MarsMoonsGeometry.buildOrbitLoopVertices(
            semiMajorMarsRadii = r,
            inclinationRad = MarsCelestialState.DEFAULT.phobos.orbitInclinationRad,
            nodeRad = 0.42f,
        )
        assertEquals(MarsMoonsGeometry.ORBIT_SEGMENTS * 3, verts.size)
        for (k in 0 until MarsMoonsGeometry.ORBIT_SEGMENTS) {
            val x = verts[k * 3]
            val y = verts[k * 3 + 1]
            val z = verts[k * 3 + 2]
            assertTrue(x.isFinite() && y.isFinite() && z.isFinite())
            val dist = sqrt(x * x + y * y + z * z)
            assertEquals(r, dist, 1e-4f)
        }
    }

    @Test
    fun parallaxOrderingMoonsGreaterThanMarsGreaterThanStars() {
        assertEquals(1.25f, MarsMoonsGeometry.MOON_PARALLAX_FACTOR, 1e-6f)
        assertEquals(1.00f, MarsMoonsGeometry.MARS_PARALLAX_FACTOR, 1e-6f)
        assertEquals(0.28f, MarsMoonsGeometry.STAR_PARALLAX_FACTOR, 1e-6f)
        assertTrue(MarsMoonsGeometry.MOON_PARALLAX_FACTOR > MarsMoonsGeometry.MARS_PARALLAX_FACTOR)
        assertTrue(MarsMoonsGeometry.MARS_PARALLAX_FACTOR > MarsMoonsGeometry.STAR_PARALLAX_FACTOR)
    }

    @Test
    fun fourCornerOcclusionCullsStarsOnlyWhenMarsFillsViewport() {
        val width = 1080
        val height = 2400
        val aspect = width.toFloat() / height.toFloat()
        val minHalfTan = tan(Math.toRadians(44.0 * 0.5))
        val fovyRad = 2.0 * atan(minHalfTan / aspect)
        val tanHalfFovY = tan(fovyRad * 0.5).toFloat()

        // Default Mars scale (85%) centered leaves corners open -> stars stay visible.
        val dist85 = EarthCompositeGeometry.computeCameraDistance(
            scale = WallpaperConfig.DEFAULT_MARS_SCALE_PERCENT / 100f,
            safeZoom = 1f,
            lockScale = 1f,
        )
        assertFalse(
            EarthCompositeGeometry.doesEarthCoverAllViewportCorners(
                cameraDistance = dist85,
                tanHalfFovY = tanHalfFovY,
                aspect = aspect,
                shiftNdcX = 0f,
                shiftNdcY = 0f,
            ),
        )

        // Very close view with Mars centered fills all 4 corners on a 1080x1920 screen -> stars culled.
        val squareAspect = 1080f / 1920f
        val fovy169 = 2.0 * atan(minHalfTan / squareAspect)
        val tanHalfFovY169 = tan(fovy169 * 0.5).toFloat()
        val distZoomed = EarthCompositeGeometry.computeCameraDistance(
            scale = WallpaperConfig.MAX_MARS_SCALE_PERCENT / 100f,
            safeZoom = 2.2f,
            lockScale = 1f,
        )
        assertTrue(
            EarthCompositeGeometry.doesEarthCoverAllViewportCorners(
                cameraDistance = distZoomed,
                tanHalfFovY = tanHalfFovY169,
                aspect = squareAspect,
                shiftNdcX = 0f,
                shiftNdcY = 0f,
            ),
        )

        // Same close zoom shifted heavily off-center opens at least one corner again.
        assertFalse(
            EarthCompositeGeometry.doesEarthCoverAllViewportCorners(
                cameraDistance = distZoomed,
                tanHalfFovY = tanHalfFovY169,
                aspect = squareAspect,
                shiftNdcX = EarthCompositeGeometry.offsetToNdcShift(1.0f),
                shiftNdcY = 0f,
            ),
        )
    }

    @Test
    fun olympusLabelAnchorNeverOverlapsVolcanoCenterAndFlipsNearRightEdge() {
        val aspect = 3.8f
        val vw = 1080
        val vh = 2400
        val density = 3.0f

        fun capsuleContains(anchor: FloatArray, x: Float, y: Float): Boolean {
            val ax = anchor[0]
            val ay = anchor[1]
            val halfW = anchor[2]
            val halfH = anchor[3]
            return x in (ax - halfW)..(ax + halfW) && y in (ay - halfH)..(ay + halfH)
        }

        // Center of screen: shifted right-up, never overlapping caldera center (0, 0).
        val center = MarsRenderer.computeOlympusLabelAnchorNdc(
            ndcX = 0.0f,
            ndcY = 0.0f,
            aspectWidthToHeight = aspect,
            viewportWidth = vw,
            viewportHeight = vh,
            density = density,
        )
        assertTrue("Expected right-side shift at center", center[0] > 0.0f)
        assertFalse("Capsule must not overlap caldera center", capsuleContains(center, 0.0f, 0.0f))

        // Near right edge (ndcX = 0.78f): flips left-up, stays within safe edge, never overlaps caldera.
        val rightEdge = MarsRenderer.computeOlympusLabelAnchorNdc(
            ndcX = 0.78f,
            ndcY = 0.15f,
            aspectWidthToHeight = aspect,
            viewportWidth = vw,
            viewportHeight = vh,
            density = density,
        )
        assertTrue("Expected left flip near right edge", rightEdge[0] < 0.78f)
        assertTrue("Capsule right edge must stay within safe bound", rightEdge[0] + rightEdge[2] <= 0.92f)
        assertFalse("Flipped capsule must not overlap caldera center", capsuleContains(rightEdge, 0.78f, 0.15f))
    }
}
