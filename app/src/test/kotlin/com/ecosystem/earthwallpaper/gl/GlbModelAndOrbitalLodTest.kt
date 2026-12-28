package com.ecosystem.earthwallpaper.gl

import com.ecosystem.earthwallpaper.satellites.StationId
import com.ecosystem.earthwallpaper.settings.OrbitStationSizePreset
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlbModelAndOrbitalLodTest {

    private fun resolveAssetFile(relativeAssetPath: String): File {
        val candidates = listOf(
            File("src/main/assets/$relativeAssetPath"),
            File("app/src/main/assets/$relativeAssetPath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Asset not found: $relativeAssetPath (cwd=${File(".").absolutePath})")
    }

    private fun perspective1080x2400(shiftNdcX: Float = 0.0f, shiftNdcY: Float = 0.0f): FloatArray {
        val width = 1080
        val height = 2400
        val aspect = width.toFloat() / height.toFloat()
        val minHalfTan = tan(Math.toRadians(22.0))
        val fovyRad = 2.0 * atan(minHalfTan / aspect)
        val f = (1.0 / tan(fovyRad / 2.0)).toFloat()
        val near = 0.2f
        val far = 20.0f
        return FloatArray(16).also { m ->
            m[0] = f / aspect
            m[5] = f
            m[8] = -shiftNdcX
            m[9] = -shiftNdcY
            m[10] = (far + near) / (near - far)
            m[11] = -1.0f
            m[14] = 2.0f * far * near / (near - far)
        }
    }

    private fun simpleLookAtZ(cameraDistance: Float): FloatArray = FloatArray(16).also { v ->
        v[0] = 1.0f
        v[5] = 1.0f
        v[10] = 1.0f
        v[14] = -cameraDistance
        v[15] = 1.0f
    }

    private fun assertMeshIntegrity(mesh: CpuStationMesh, label: String) {
        assertTrue("$label vertexCount > 0", mesh.vertexCount > 0)
        assertTrue("$label indexCount divisible by 3", mesh.indexCount > 0 && mesh.indexCount % 3 == 0)
        assertEquals(mesh.vertexCount * GlbModelLoader.FLOATS_PER_VERTEX, mesh.interleavedVertices.size)

        for (i in mesh.interleavedVertices.indices) {
            assertTrue("$label float[$i] must be finite", mesh.interleavedVertices[i].isFinite())
        }
        for (v in 0 until mesh.vertexCount) {
            val base = v * GlbModelLoader.FLOATS_PER_VERTEX
            val nx = mesh.interleavedVertices[base + 3]
            val ny = mesh.interleavedVertices[base + 4]
            val nz = mesh.interleavedVertices[base + 5]
            val nLen = sqrt(nx * nx + ny * ny + nz * nz)
            assertEquals("$label normal[$v] unit length", 1.0f, nLen, 1e-3f)
        }
        for (i in 0 until mesh.indexCount) {
            val idx = mesh.indices[i].toInt() and 0xFFFF
            assertTrue("$label index[$i]=$idx out of bounds", idx in 0 until mesh.vertexCount)
        }

        val maxHalfExtent = listOf(
            abs(mesh.minX),
            abs(mesh.maxX),
            abs(mesh.minY),
            abs(mesh.maxY),
            abs(mesh.minZ),
            abs(mesh.maxZ),
        ).maxOrNull() ?: 0.0f
        assertEquals("$label normalized max half-extent == 1.0", 1.0f, maxHalfExtent, 1e-3f)
        assertTrue("$label boundingRadius in 1.0..1.75", mesh.boundingRadius in 1.0f..1.75f)
    }

    @Test
    fun issAndTianheGlbAssetsStayUnder100KbAndParseWithExpectedBudgets() {
        val issFile = resolveAssetFile(OrbitalSatellitesLayer.ASSET_ISS_GLB)
        val tianheFile = resolveAssetFile(OrbitalSatellitesLayer.ASSET_TIANHE_GLB)
        val issBytes = issFile.readBytes()
        val tianheBytes = tianheFile.readBytes()

        val combinedBytes = issBytes.size + tianheBytes.size
        assertTrue("Combined GLB weight ($combinedBytes B) must be < 100 KB", combinedBytes < 100_000)

        val issMesh = GlbModelLoader.parseGlbBytes(issBytes)
        val tianheMesh = GlbModelLoader.parseGlbBytes(tianheBytes)

        assertMeshIntegrity(issMesh, "iss.glb")
        assertMeshIntegrity(tianheMesh, "tianhe.glb")

        assertTrue(
            "iss.glb triangle count (${issMesh.triangleCount}) must be in 900..1700",
            issMesh.triangleCount in 900..1700,
        )
        assertTrue(
            "tianhe.glb triangle count (${tianheMesh.triangleCount}) must be in 600..1100",
            tianheMesh.triangleCount in 600..1100,
        )

        // ISS proportions: 109 m truss along X (span ~2.0) x 73 m solar wings along Z (span ~1.34)
        val issSpanX = issMesh.maxX - issMesh.minX
        val issSpanY = issMesh.maxY - issMesh.minY
        val issSpanZ = issMesh.maxZ - issMesh.minZ
        assertEquals(2.0f, issSpanX, 0.02f)
        assertTrue("ISS Z/X ratio (${issSpanZ / issSpanX}) ~ 73/109", (issSpanZ / issSpanX) in 0.60f..0.74f)
        assertTrue("ISS vertical thickness compact", issSpanY in 0.20f..0.60f)

        // Verify ISS carries matte white modules, metallic radiators/masts, and glossy solar panels
        var hasMatteModule = false
        var hasMetalOrRadiator = false
        var hasSolarPanel = false
        for (v in 0 until issMesh.vertexCount) {
            val matA = issMesh.interleavedVertices[v * GlbModelLoader.FLOATS_PER_VERTEX + 9]
            when {
                matA < 0.25f -> hasMatteModule = true
                matA in 0.35f..0.60f -> hasMetalOrRadiator = true
                matA > 0.75f -> hasSolarPanel = true
            }
        }
        assertTrue("ISS must include matte pressurized modules", hasMatteModule)
        assertTrue("ISS must include radiators / copper masts", hasMetalOrRadiator)
        assertTrue("ISS must include glossy solar panels (a > 0.75)", hasSolarPanel)
    }

    @Test
    fun tianheGlbHasClearTShapeModuleSilhouette() {
        val tianheBytes = resolveAssetFile(OrbitalSatellitesLayer.ASSET_TIANHE_GLB).readBytes()
        val mesh = GlbModelLoader.parseGlbBytes(tianheBytes)

        val spanX = mesh.maxX - mesh.minX
        val spanZ = mesh.maxZ - mesh.minZ
        assertEquals(2.0f, spanX, 0.02f)
        assertTrue("Tiangong Z/X ratio (${spanZ / spanX}) ~ 39/55", (spanZ / spanX) in 0.64f..0.78f)

        // White pressurized modules (a < 0.22): wide T-bar in forward +Z (Wentian + Mengtian),
        // narrow single-cylinder Tianhe stem in aft -Z.
        var maxForwardModuleAbsX = 0.0f
        var maxAftModuleAbsX = 0.0f
        for (v in 0 until mesh.vertexCount) {
            val base = v * GlbModelLoader.FLOATS_PER_VERTEX
            val x = mesh.interleavedVertices[base]
            val z = mesh.interleavedVertices[base + 2]
            val matA = mesh.interleavedVertices[base + 9]
            if (matA < 0.22f) {
                if (z > 0.15f) {
                    maxForwardModuleAbsX = max(maxForwardModuleAbsX, abs(x))
                } else if (z < -0.12f) {
                    maxAftModuleAbsX = max(maxAftModuleAbsX, abs(x))
                }
            }
        }
        assertTrue("Forward Wentian/Mengtian T-bar must span wide ($maxForwardModuleAbsX)", maxForwardModuleAbsX > 0.50f)
        assertTrue("Aft Tianhe stem must stay narrow ($maxAftModuleAbsX)", maxAftModuleAbsX < 0.15f)
    }

    @Test
    fun glbLoaderRejectsMalformedHeadersAndTruncatedChunks() {
        val badMagic = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x12345678).putInt(2).putInt(24).array()
        assertThrowsIllegalArg { GlbModelLoader.parseGlbBytes(badMagic) }

        val badVersion = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x46546C67).putInt(1).putInt(24).array()
        assertThrowsIllegalArg { GlbModelLoader.parseGlbBytes(badVersion) }

        val truncatedChunk = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x46546C67).putInt(2).putInt(24).putInt(9999).putInt(0x4E4F534A).array()
        assertThrowsIllegalArg { GlbModelLoader.parseGlbBytes(truncatedChunk) }
    }

    @Test
    fun lodHysteresisAndScreenSizingAcrossScalesAndPresets() {
        // Hysteresis band [5.5 * uiScale, 6.5 * uiScale)
        var lod = OrbitalLodLevel.BILLBOARD
        lod = OrbitalSatellitesMath.selectLodWithHysteresis(5.2f, lod, uiScale = 1.0f)
        assertEquals(OrbitalLodLevel.BILLBOARD, lod)
        lod = OrbitalSatellitesMath.selectLodWithHysteresis(6.1f, lod, uiScale = 1.0f)
        assertEquals("Must remain BILLBOARD inside hysteresis band", OrbitalLodLevel.BILLBOARD, lod)
        lod = OrbitalSatellitesMath.selectLodWithHysteresis(6.5f, lod, uiScale = 1.0f)
        assertEquals("Must enter MESH_3D at >= 6.5 px", OrbitalLodLevel.MESH_3D, lod)
        lod = OrbitalSatellitesMath.selectLodWithHysteresis(5.6f, lod, uiScale = 1.0f)
        assertEquals("Must stay MESH_3D down to 5.5 px", OrbitalLodLevel.MESH_3D, lod)
        lod = OrbitalSatellitesMath.selectLodWithHysteresis(5.45f, lod, uiScale = 1.0f)
        assertEquals("Must return to BILLBOARD below 5.5 px", OrbitalLodLevel.BILLBOARD, lod)

        // Focal length extraction stays invariant under asymmetric frustum shift
        val projShifted = perspective1080x2400(shiftNdcX = 0.36f, shiftNdcY = -0.40f)
        val viewProj100 = FloatArray(16)
        OrbitalSatellitesMath.multiplyMat4(viewProj100, projShifted, simpleLookAtZ(3.40f))
        val focalPx = OrbitalSatellitesMath.extractFocalLengthPx(viewProj100, 1080, 2400)
        assertEquals(540.0f / tan(Math.toRadians(22.0)).toFloat(), focalPx, 0.5f)

        val uiScale = OrbitalSatellitesMath.computeUiScale(1080, 2400)
        assertEquals(1.0f, uiScale, 1e-6f)

        // 100% scale, MEDIUM preset, sub-camera ISS (z = +1.066 -> clipW = 2.334)
        val clipW100 = OrbitalSatellitesMath.computeClipW(viewProj100, 0.0f, 0.0f, 1.066f)
        val iss100Med = OrbitalSatellitesMath.computeScreenAndWorldSizing(
            StationId.ISS, OrbitStationSizePreset.MEDIUM, clipW100, focalPx, uiScale,
        )
        val css100Med = OrbitalSatellitesMath.computeScreenAndWorldSizing(
            StationId.TIANGONG, OrbitStationSizePreset.MEDIUM, clipW100, focalPx, uiScale,
        )
        assertEquals(36.0f, iss100Med.projectedMajorPx, 0.5f)
        assertEquals(28.0f, css100Med.projectedMajorPx, 0.5f)
        // Verify worldHalfExtent back-projects to exact projectedMajorPx
        assertEquals(
            iss100Med.projectedMajorPx,
            (2.0f * iss100Med.worldHalfExtent * focalPx) / clipW100,
            1e-3f,
        )

        // 30% scale + SMALL preset -> ~5.2 px (< 5.5 px -> BILLBOARD, 0 3D mesh upload!)
        val dist30 = EarthCompositeGeometry.computeCameraDistance(0.30f, 1.0f, 1.0f)
        val clipW30 = dist30 - 1.066f
        val iss30Small = OrbitalSatellitesMath.computeScreenAndWorldSizing(
            StationId.ISS, OrbitStationSizePreset.SMALL, clipW30, focalPx, uiScale,
        )
        val css30Small = OrbitalSatellitesMath.computeScreenAndWorldSizing(
            StationId.TIANGONG, OrbitStationSizePreset.SMALL, clipW30, focalPx, uiScale,
        )
        assertEquals(5.2f, iss30Small.projectedMajorPx, 0.25f)
        assertEquals(
            OrbitalLodLevel.BILLBOARD,
            OrbitalSatellitesMath.selectLodWithHysteresis(iss30Small.projectedMajorPx, OrbitalLodLevel.MESH_3D, uiScale),
        )
        assertEquals(
            OrbitalLodLevel.BILLBOARD,
            OrbitalSatellitesMath.selectLodWithHysteresis(css30Small.projectedMajorPx, OrbitalLodLevel.MESH_3D, uiScale),
        )

        // 50% scale + MEDIUM -> crisp 3D mesh
        val clipW50 = EarthCompositeGeometry.computeCameraDistance(0.50f, 1.0f, 1.0f) - 1.066f
        val iss50Med = OrbitalSatellitesMath.computeScreenAndWorldSizing(
            StationId.ISS, OrbitStationSizePreset.MEDIUM, clipW50, focalPx, uiScale,
        )
        assertEquals(
            OrbitalLodLevel.MESH_3D,
            OrbitalSatellitesMath.selectLodWithHysteresis(iss50Med.projectedMajorPx, OrbitalLodLevel.BILLBOARD, uiScale),
        )

        // 150% scale -> strictly clamped at maxMajorPx = 54f * preset.scaleFactor * uiScale
        val clipW150 = EarthCompositeGeometry.computeCameraDistance(1.50f, 1.0f, 1.0f) - 1.066f
        for (preset in OrbitStationSizePreset.entries) {
            val expectedCap = 54.0f * preset.scaleFactor * uiScale
            val sized = OrbitalSatellitesMath.computeScreenAndWorldSizing(
                StationId.ISS, preset, clipW150, focalPx, uiScale,
            )
            assertEquals(expectedCap, sized.projectedMajorPx, 1e-4f)
        }
    }

    @Test
    fun lvlhBasisIsOrthonormalDetPlusOneAndSolarRollNeverFlips180Degrees() {
        val incRad = Math.toRadians(51.64)
        val cosInc = cos(incRad).toFloat()
        val sinInc = sin(incRad).toFloat()
        val rOrbit = 1.066f

        val basis = FloatArray(9)
        var prevBasis: FloatArray? = null
        var roll = 0.0f
        var initialized = false

        // Sweep full 360-degree inclined orbit through daylight & night eclipse
        val steps = 360
        for (step in 0 until steps) {
            val u = Math.toRadians(step.toDouble())
            val cu = cos(u).toFloat()
            val su = sin(u).toFloat()

            val px = rOrbit * cu
            val py = rOrbit * su * sinInc
            val pz = rOrbit * su * cosInc

            val vx = -su
            val vy = cu * sinInc
            val vz = cu * cosInc

            val targetRoll = OrbitalSatellitesMath.computeTargetSolarRollRad(
                localPosX = px,
                localPosY = py,
                localPosZ = pz,
                localVelX = vx,
                localVelY = vy,
                localVelZ = vz,
                sunLocalX = 0.35f,
                sunLocalY = 0.25f,
                sunLocalZ = -0.90f,
            )
            assertTrue(
                "Target roll must stay within +-38 deg",
                abs(targetRoll) <= OrbitalSatellitesMath.MAX_PANEL_ROLL_RAD + 1e-5f,
            )

            roll = OrbitalSatellitesMath.dampSolarRollRad(
                currentRollRad = roll,
                targetRollRad = targetRoll,
                dtSec = 1.0f / 60.0f,
                initialized = initialized,
            )
            initialized = true

            OrbitalSatellitesMath.buildStationLocalBasis(px, py, pz, vx, vy, vz, roll, basis)
            assertOrthonormalRightHanded(basis, "step=$step")

            prevBasis?.let { prev ->
                // Check Y-axis (solar panel normal) never flips abruptly between consecutive frames
                val dotY = (prev[3] * basis[3] + prev[4] * basis[4] + prev[5] * basis[5]).coerceIn(-1.0f, 1.0f)
                val stepAngleDeg = Math.toDegrees(acos(dotY.toDouble())).toFloat()
                assertTrue("Panel normal jumped $stepAngleDeg deg at step $step", stepAngleDeg < 4.0f)
            }
            prevBasis = basis.copyOf()
        }

        // Degenerate velocity parallel to position still yields det == +1 and zero NaNs
        OrbitalSatellitesMath.buildStationLocalBasis(0.0f, 1.06f, 0.0f, 0.0f, 2.0f, 0.0f, 0.0f, basis)
        assertOrthonormalRightHanded(basis, "degenerate-parallel")
    }

    @Test
    fun earthOcclusionHidesLabelsBehindPlanetAndBatterySaverDisablesPulse() {
        // Camera at (0, 0, +3.40) looking at Earth at (0, 0, 0)
        val frontFocused = OrbitalSatellitesMath.evaluateOcclusionAndFocus(
            worldX = 0.05f, worldY = 0.04f, worldZ = 1.065f,
            camX = 0.0f, camY = 0.0f, camZ = 3.40f,
        )
        assertFalse(frontFocused.occludedBehindEarth)
        assertTrue(frontFocused.targetLabelAlpha > 0.95f)

        val offAxisVisible = OrbitalSatellitesMath.evaluateOcclusionAndFocus(
            worldX = 0.85f, worldY = 0.0f, worldZ = 0.64f,
            camX = 0.0f, camY = 0.0f, camZ = 3.40f,
        )
        assertFalse(offAxisVisible.occludedBehindEarth)
        assertEquals(0.0f, offAxisVisible.targetLabelAlpha, 1e-5f)

        val behindEarth = OrbitalSatellitesMath.evaluateOcclusionAndFocus(
            worldX = 0.0f, worldY = 0.0f, worldZ = -1.065f,
            camX = 0.0f, camY = 0.0f, camZ = 3.40f,
        )
        assertTrue("Station behind Earth must be marked occluded", behindEarth.occludedBehindEarth)
        assertEquals(0.0f, behindEarth.targetLabelAlpha, 0.0f)

        // Battery Saver strictly freezes halo pulse at 1.0f
        assertEquals(1.0f, OrbitalSatellitesMath.computeHaloPulse(1.23f, 0.0f, isBatterySaver = true), 0.0f)
        assertEquals(1.0f, OrbitalSatellitesMath.computeHaloPulse(7.89f, 1.85f, isBatterySaver = true), 0.0f)
    }

    private fun assertOrthonormalRightHanded(m: FloatArray, tag: String) {
        for (v in m) assertTrue("$tag finite component", v.isFinite())
        val x0 = m[0]; val x1 = m[1]; val x2 = m[2]
        val y0 = m[3]; val y1 = m[4]; val y2 = m[5]
        val z0 = m[6]; val z1 = m[7]; val z2 = m[8]

        assertEquals("$tag |X|==1", 1.0f, sqrt(x0 * x0 + x1 * x1 + x2 * x2), 1e-4f)
        assertEquals("$tag |Y|==1", 1.0f, sqrt(y0 * y0 + y1 * y1 + y2 * y2), 1e-4f)
        assertEquals("$tag |Z|==1", 1.0f, sqrt(z0 * z0 + z1 * z1 + z2 * z2), 1e-4f)

        assertEquals("$tag X.Y==0", 0.0f, x0 * y0 + x1 * y1 + x2 * y2, 1e-4f)
        assertEquals("$tag X.Z==0", 0.0f, x0 * z0 + x1 * z1 + x2 * z2, 1e-4f)
        assertEquals("$tag Y.Z==0", 0.0f, y0 * z0 + y1 * z1 + y2 * z2, 1e-4f)

        val det = x0 * (y1 * z2 - y2 * z1) - x1 * (y0 * z2 - y2 * z0) + x2 * (y0 * z1 - y1 * z0)
        assertEquals("$tag det==+1", 1.0f, det, 1e-4f)
    }

    private fun assertThrowsIllegalArg(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException", threw)
    }
}
