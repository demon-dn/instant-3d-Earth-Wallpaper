package com.ecosystem.earthwallpaper.clouds

import com.ecosystem.earthwallpaper.gl.EarthCloudUniforms
import com.ecosystem.earthwallpaper.gl.LightningStrokeDrawItem
import com.ecosystem.earthwallpaper.model.CameraParallaxState
import com.ecosystem.earthwallpaper.model.SolarState
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.LightningFlashSizePreset
import com.ecosystem.earthwallpaper.settings.LightningIntensityPreset
import com.ecosystem.earthwallpaper.settings.ProCloudSource
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LightningSystemTest {

    private fun identityMatrix(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun frameContext(
        config: WallpaperConfig,
        elapsedTimeSec: Float,
        isBatterySaver: Boolean = false,
        cloudDriftRad: Float = 0f,
        sunX: Float = 0f,
        sunY: Float = 0f,
        sunZ: Float = -1f,
    ): WallpaperFrameContext = WallpaperFrameContext(
        config = config,
        solar = SolarState(
            subsolarLonDeg = 0f,
            declinationDeg = 0f,
            earthYawRad = 0f,
            cloudDriftRad = cloudDriftRad,
            sunDirX = sunX,
            sunDirY = sunY,
            sunDirZ = sunZ,
            utcLabel = "00:00 UTC",
        ),
        parallax = CameraParallaxState(
            pitchDeg = 0f,
            rollDeg = 0f,
            swipeOffsetLonDeg = 0f,
            zoomFactor = 1f,
            starParallaxX = 0f,
            starParallaxY = 0f,
        ),
        elapsedTimeSec = elapsedTimeSec,
        isBatterySaver = isBatterySaver,
    )

    private fun uniformSatelliteFrame(
        generationId: Long = 1L,
        luminanceByte: Int = 255,
        width: Int = 128,
        height: Int = 64,
    ): CloudLuminanceFrame {
        val bytes = ByteArray(width * height) { luminanceByte.toByte() }
        return CloudLuminanceFrame(
            generationId = generationId,
            width = width,
            height = height,
            fetchedAtEpochMs = 1_000L,
            source = ProCloudSource.MATTEASON_EUMETSAT,
            luminanceBuffer = ByteBuffer.wrap(bytes),
        )
    }

    /** Satellite raster with a dense storm patch centered on the +Z night face (`u ~ 0.5, v ~ 0.5`). */
    private fun localizedNightStormFrame(
        generationId: Long = 1L,
        halfWidthCells: Int = 6,
        halfHeightCells: Int = 4,
    ): CloudLuminanceFrame {
        val w = 128
        val h = 64
        val bytes = ByteArray(w * h)
        val cx = w / 2
        val cy = h / 2
        for (y in (cy - halfHeightCells)..(cy + halfHeightCells)) {
            for (x in (cx - halfWidthCells)..(cx + halfWidthCells)) {
                bytes[y * w + x] = 255.toByte()
            }
        }
        return CloudLuminanceFrame(
            generationId = generationId,
            width = w,
            height = h,
            fetchedAtEpochMs = 1_000L,
            source = ProCloudSource.MATTEASON_EUMETSAT,
            luminanceBuffer = ByteBuffer.wrap(bytes),
        )
    }

    private fun satelliteConfig(
        intensity: LightningIntensityPreset = LightningIntensityPreset.HIGH,
        size: LightningFlashSizePreset = LightningFlashSizePreset.MEDIUM,
        branching: Boolean = true,
        cloudGlow: Boolean = true,
        fallbackRandom: Boolean = false,
    ): WallpaperConfig = WallpaperConfig(
        cloudMode = CloudMode.PRO_SATELLITE,
        proCloudNetworkConsentGranted = true,
        cloudLightningEnabled = true,
        cloudLightningIntensityPreset = intensity,
        cloudLightningSizePreset = size,
        cloudLightningBranchingEnabled = branching,
        cloudLightningCloudGlowEnabled = cloudGlow,
        cloudLightningFallbackRandomEnabled = fallbackRandom,
    )

    @Test
    fun voseAliasSamplesProportionalToHotCellsAndNeverZeroCells() {
        val w = 8
        val h = 4
        val n = w * h
        val weights = DoubleArray(n)
        val rawIntensities = FloatArray(n)
        // 3 hot cells + 29 zero cells
        weights[3] = 5.0
        weights[11] = 3.0
        weights[22] = 2.0
        rawIntensities[3] = 1.0f
        rawIntensities[11] = 0.6f
        rawIntensities[22] = 0.4f

        val field = LightningField.buildFromWeights(
            width = w,
            height = h,
            weights = weights,
            rawIntensities = rawIntensities,
            sourceKind = LightningFieldSourceKind.SATELLITE_RASTER,
        )
        assertEquals(10.0, field.totalWeight, 1e-9)

        val counts = IntArray(n)
        val rng = Random(42)
        val samples = 20_000
        for (i in 0 until samples) {
            val cell = field.sampleCell(rng.nextDouble(), rng.nextDouble())
            assertTrue("Sampled cell must be valid", cell in 0 until n)
            counts[cell]++
        }

        // Zero-weight cells must have strictly 0 samples.
        for (k in 0 until n) {
            if (weights[k] == 0.0) {
                assertEquals("Zero-weight cell $k must never be sampled", 0, counts[k])
            }
        }
        assertEquals(0.50, counts[3].toDouble() / samples, 0.03)
        assertEquals(0.30, counts[11].toDouble() / samples, 0.03)
        assertEquals(0.20, counts[22].toDouble() / samples, 0.03)

        // Verify cos(lat) solid-angle weighting + polar suppression on uniform satellite raster.
        val satFrame = uniformSatelliteFrame(luminanceByte = 255)
        val initialPos = satFrame.luminanceBuffer.position()
        val initialLim = satFrame.luminanceBuffer.limit()
        val satField = LightningField.buildFromSatellite(satFrame, coverage = 0.70f)
        assertEquals(initialPos, satFrame.luminanceBuffer.position())
        assertEquals(initialLim, satFrame.luminanceBuffer.limit())

        var eqBandHits = 0
        var eqBandRows = 0
        var midBandHits = 0
        var midBandRows = 0
        var polarHits = 0
        for (gy in 0 until satField.height) {
            val latDeg = abs((0.5 - (gy + 0.5) / satField.height) * 180.0)
            if (latDeg < 12.0) eqBandRows++
            if (latDeg in 30.0..42.0) midBandRows++
        }
        for (i in 0 until samples) {
            val cell = satField.sampleCell(rng.nextDouble(), rng.nextDouble())
            val gy = cell / satField.width
            val latDeg = abs((0.5 - (gy + 0.5) / satField.height) * 180.0)
            when {
                latDeg < 12.0 -> eqBandHits++
                latDeg in 30.0..42.0 -> midBandHits++
                latDeg > 65.0 -> polarHits++
            }
        }
        assertEquals("Polar cells (>65 deg) must never be sampled", 0, polarHits)
        val eqPerRow = eqBandHits.toDouble() / eqBandRows
        val midPerRow = midBandHits.toDouble() / midBandRows
        assertTrue(
            "Solid-angle cos(lat) correction must favor equator ($eqPerRow) over mid-lat ($midPerRow)",
            eqPerRow > midPerRow * 1.15,
        )
    }

    @Test
    fun emptyFieldEmitsZeroEventsWhenFallbackDisabled() {
        val model = identityMatrix()
        val cfg = satelliteConfig(fallbackRandom = false)

        // Case A: PRO_SATELLITE with no cached raster (EMPTY snapshot).
        val simNoCache = LightningSystem(random = Random(7))
        for (step in 0 until 200) {
            simNoCache.update(
                frame = frameContext(cfg, elapsedTimeSec = step * 0.033f),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                cloudCoverage = 0.65f,
                cloudMorphTimeSec = 0f,
                cloudDriftRad = 0f,
                cloudDynamicsEnabled = false,
                satelliteSnapshot = CloudTexturePairSnapshot.EMPTY,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = -1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
            assertEquals(0, simNoCache.activeEventCount)
            assertEquals(0, simNoCache.gpuFeed.count)
        }

        // Case B: Satellite raster with all-zero cloud luminance (Sigma I == 0).
        val zeroSnapshot = CloudTexturePairSnapshot(current = uniformSatelliteFrame(luminanceByte = 0))
        val simZeroCloud = LightningSystem(random = Random(11))
        for (step in 0 until 200) {
            simZeroCloud.update(
                frame = frameContext(cfg, elapsedTimeSec = step * 0.033f),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                cloudCoverage = 0.65f,
                cloudMorphTimeSec = 0f,
                cloudDriftRad = 0f,
                cloudDynamicsEnabled = false,
                satelliteSnapshot = zeroSnapshot,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = -1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
            assertEquals(0, simZeroCloud.activeEventCount)
            assertEquals(0, simZeroCloud.gpuFeed.count)
        }
    }

    @Test
    fun fallbackFieldEmitsRareNightEventsOnlyWhenToggleEnabled() {
        val model = identityMatrix()
        val cfg = satelliteConfig(intensity = LightningIntensityPreset.HIGH, fallbackRandom = true)
        val sim = LightningSystem(random = Random(123))
        val seenEvents = mutableListOf<Pair<Float, Float>>() // (latDeg, ndotl)
        val seenStartTimes = HashSet<Long>()

        for (step in 0 until 900) {
            sim.update(
                frame = frameContext(cfg, elapsedTimeSec = step * 0.033f),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                cloudCoverage = 0.55f,
                cloudMorphTimeSec = 0f,
                cloudDriftRad = 0f,
                cloudDynamicsEnabled = false,
                satelliteSnapshot = CloudTexturePairSnapshot.EMPTY,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = -1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
            assertEquals(LightningFieldSourceKind.FALLBACK_TROPICAL, sim.currentFieldSourceKind)
            for (ev in sim.toActiveEventSnapshots()) {
                val key = ev.startTimeMs * 100_000L + ev.cellId
                if (seenStartTimes.add(key)) {
                    val latDeg = abs(Math.toDegrees(ev.latRad.toDouble())).toFloat()
                    // Identity earthModelMatrix & sunDir=(0,0,-1): ndotl = -nz = -(cos(lat)*cos(lon))
                    val nz = (cos(ev.latRad.toDouble()) * cos(ev.lonRad.toDouble())).toFloat()
                    val ndotl = -nz
                    seenEvents.add(latDeg to ndotl)
                }
            }
        }

        assertTrue("Fallback toggle enabled should emit night events", seenEvents.size >= 5)
        for ((latDeg, ndotl) in seenEvents) {
            assertTrue("Fallback latitude $latDeg must stay strictly < 55 deg", latDeg < 55.0f)
            assertTrue("Fallback flash must stay strictly on night side (ndotl=$ndotl)", ndotl < -0.05f)
        }
    }

    @Test
    fun globalConcurrencyCapStrictlyEnforcedAcrossAllPresets() {
        val model = identityMatrix()
        val snapshot = CloudTexturePairSnapshot(current = uniformSatelliteFrame(luminanceByte = 255))

        for (preset in LightningIntensityPreset.entries) {
            val cfg = satelliteConfig(intensity = preset)
            val sim = LightningSystem(random = Random(100 + preset.ordinal))
            var maxObserved = 0
            for (step in 0 until 1_000) {
                sim.update(
                    frame = frameContext(cfg, elapsedTimeSec = step * 0.033f),
                    cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                    cloudCoverage = 0.85f,
                    cloudMorphTimeSec = 0f,
                    cloudDriftRad = 0f,
                    cloudDynamicsEnabled = false,
                    satelliteSnapshot = snapshot,
                    earthModelMatrix = model,
                    sunX = 0f, sunY = 0f, sunZ = -1f,
                    camX = 0f, camY = 0f, camZ = 3.2f,
                )
                assertTrue(
                    "Preset $preset exceeded maxConcurrent=${preset.maxConcurrent}: got ${sim.activeEventCount}",
                    sim.activeEventCount <= preset.maxConcurrent,
                )
                if (sim.activeEventCount > maxObserved) maxObserved = sim.activeEventCount
            }
            assertTrue("Preset $preset should have spawned events", maxObserved >= 1)
        }
    }

    @Test
    fun batterySaverCapsConcurrencyAndDisablesBranchingAndCloudGlow() {
        val model = identityMatrix()
        val snapshot = CloudTexturePairSnapshot(current = uniformSatelliteFrame(luminanceByte = 255))
        val cfg = satelliteConfig(
            intensity = LightningIntensityPreset.HIGH,
            branching = true,
            cloudGlow = true,
        )
        val sim = LightningSystem(random = Random(555))
        val scratch = LightningStrokeDrawItem()
        var strokeVisits = 0
        var feedFrames = 0

        for (step in 0 until 600) {
            sim.update(
                frame = frameContext(cfg, elapsedTimeSec = step * 0.033f, isBatterySaver = true),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                cloudCoverage = 0.85f,
                cloudMorphTimeSec = 0f,
                cloudDriftRad = 0f,
                cloudDynamicsEnabled = false,
                satelliteSnapshot = snapshot,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = -1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
            assertTrue("Battery saver must cap activeEventCount <= 2", sim.activeEventCount <= 2)
            sim.forEachActiveStroke(scratch) { item ->
                strokeVisits++
                assertFalse("Battery saver must disable branching", item.branchingEnabled)
            }
            val feed = sim.gpuFeed
            if (feed.count > 0) {
                feedFrames++
                for (i in 0 until feed.count) {
                    assertEquals(
                        "Battery saver must force cloudGlowWeight == 0f",
                        0f,
                        feed.intensityVec4[i * 4 + 1],
                        1e-6f,
                    )
                }
            }
        }

        assertTrue("Expected active strokes under Battery Saver", strokeVisits > 0)
        assertTrue("Expected non-empty gpuFeed frames under Battery Saver", feedFrames > 0)
    }

    @Test
    fun antiStackingPreventsDuplicateCellsAndCloseNeighbors() {
        val model = identityMatrix()
        // Concentrated storm patch guarantees frequent collision checks.
        val snapshot = CloudTexturePairSnapshot(current = localizedNightStormFrame(halfWidthCells = 4, halfHeightCells = 3))
        val cfg = satelliteConfig(intensity = LightningIntensityPreset.HIGH)
        val sim = LightningSystem(random = Random(909))
        var multiEventFrames = 0

        for (step in 0 until 1_200) {
            sim.update(
                frame = frameContext(cfg, elapsedTimeSec = step * 0.033f),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                cloudCoverage = 0.85f,
                cloudMorphTimeSec = 0f,
                cloudDriftRad = 0f,
                cloudDynamicsEnabled = false,
                satelliteSnapshot = snapshot,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = -1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
            val active = sim.toActiveEventSnapshots()
            if (active.size >= 2) {
                multiEventFrames++
                val uniqueCells = active.map { it.cellId }.toSet()
                assertEquals("Duplicate cellId detected among simultaneous flashes", active.size, uniqueCells.size)

                for (a in active.indices) {
                    for (b in (a + 1) until active.size) {
                        val ea = active[a]
                        val eb = active[b]
                        val ax = cos(ea.latRad.toDouble()) * sin(ea.lonRad.toDouble())
                        val ay = sin(ea.latRad.toDouble())
                        val az = cos(ea.latRad.toDouble()) * cos(ea.lonRad.toDouble())
                        val bx = cos(eb.latRad.toDouble()) * sin(eb.lonRad.toDouble())
                        val by = sin(eb.latRad.toDouble())
                        val bz = cos(eb.latRad.toDouble()) * cos(eb.lonRad.toDouble())
                        val dot = (ax * bx + ay * by + az * bz).coerceIn(-1.0, 1.0)
                        val angleRad = acos(dot)
                        assertTrue(
                            "Simultaneous flashes too close: $angleRad rad < 0.045 rad",
                            angleRad >= LightningSystem.MIN_ANGULAR_SEPARATION_RAD.toDouble(),
                        )
                    }
                }
            }
        }

        assertTrue("Expected frames with >=2 concurrent flashes to verify anti-stacking", multiEventFrames > 0)
        assertTrue(
            "Dense storm patch should exercise cell/proximity anti-stacking rejections",
            sim.rejectedCellCollisions + sim.rejectedProximityCollisions > 0L,
        )
    }

    @Test
    fun nightOnlyAndVisibleHemisphereGateRejectsDaySide() {
        val model = identityMatrix()
        val snapshot = CloudTexturePairSnapshot(current = uniformSatelliteFrame(luminanceByte = 255))
        val cfg = satelliteConfig(intensity = LightningIntensityPreset.HIGH)
        val sim = LightningSystem(random = Random(314))

        // Camera looks straight from the Sun side (+Z): entire visible hemisphere is sunlit day.
        for (step in 0 until 500) {
            sim.update(
                frame = frameContext(cfg, elapsedTimeSec = step * 0.033f, sunX = 0f, sunY = 0f, sunZ = 1f),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                cloudCoverage = 0.85f,
                cloudMorphTimeSec = 0f,
                cloudDriftRad = 0f,
                cloudDynamicsEnabled = false,
                satelliteSnapshot = snapshot,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = 1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
            assertEquals(0, sim.activeEventCount)
            assertEquals(0, sim.gpuFeed.count)
        }
        assertEquals(0L, sim.totalSpawns)
    }

    @Test
    fun poissonInterArrivalIsStochasticNotPeriodic() {
        val model = identityMatrix()
        val snapshot = CloudTexturePairSnapshot(current = uniformSatelliteFrame(luminanceByte = 255))
        val cfg = satelliteConfig(intensity = LightningIntensityPreset.MEDIUM)
        val sim = LightningSystem(random = Random(2026))

        val spawnTimesSec = mutableListOf<Double>()
        var prevSpawns = 0L
        val dt = 0.02f
        for (step in 0 until 6_000) { // 120 simulated seconds -> ~125 spawns
            val t = step * dt
            sim.update(
                frame = frameContext(cfg, elapsedTimeSec = t),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                cloudCoverage = 0.85f,
                cloudMorphTimeSec = 0f,
                cloudDriftRad = 0f,
                cloudDynamicsEnabled = false,
                satelliteSnapshot = snapshot,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = -1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
            val deltaSpawns = (sim.totalSpawns - prevSpawns).toInt()
            repeat(deltaSpawns) { spawnTimesSec.add(t.toDouble()) }
            prevSpawns = sim.totalSpawns
        }

        assertTrue("Expected >= 60 spawns for CV statistics, got ${spawnTimesSec.size}", spawnTimesSec.size >= 60)
        val intervals = DoubleArray(spawnTimesSec.size - 1) { i ->
            spawnTimesSec[i + 1] - spawnTimesSec[i]
        }
        val mean = intervals.average()
        val variance = intervals.sumOf { d -> val diff = d - mean; diff * diff } / intervals.size
        val cv = sqrt(variance) / mean

        assertTrue("Poisson inter-arrival CV must be in 0.65..1.45 (got $cv)", cv in 0.65..1.45)
    }

    @Test
    fun returnStrokesCountTwoToFourWithMonotonicDecay() {
        val model = identityMatrix()
        val snapshot = CloudTexturePairSnapshot(current = uniformSatelliteFrame(luminanceByte = 255))
        val cfg = satelliteConfig(intensity = LightningIntensityPreset.HIGH)
        val sim = LightningSystem(random = Random(777))
        val inspectedKeys = HashSet<String>()
        var count2 = 0
        var count3 = 0
        var count4 = 0

        for (step in 0 until 1_500) {
            sim.update(
                frame = frameContext(cfg, elapsedTimeSec = step * 0.033f),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                cloudCoverage = 0.85f,
                cloudMorphTimeSec = 0f,
                cloudDriftRad = 0f,
                cloudDynamicsEnabled = false,
                satelliteSnapshot = snapshot,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = -1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
            for (ev in sim.toActiveEventSnapshots()) {
                val key = "${ev.startTimeMs}:${ev.cellId}:${ev.branchSeed}"
                if (!inspectedKeys.add(key)) continue

                val strokes = ev.strokes
                assertTrue("Stroke count must be 2..4, got ${strokes.size}", strokes.size in 2..4)
                when (strokes.size) {
                    2 -> count2++
                    3 -> count3++
                    4 -> count4++
                }
                assertEquals(0, strokes[0].offsetMs)
                assertEquals(1.0f, strokes[0].intensityMul, 1e-6f)
                assertTrue(strokes[0].durationMs in 45..85)

                for (s in 1 until strokes.size) {
                    val gap = strokes[s].offsetMs - strokes[s - 1].offsetMs
                    assertTrue("Return-stroke offset gap $gap must be in 30..90 ms", gap in 30..90)
                    assertTrue("Return-stroke duration ${strokes[s].durationMs} must be in 40..81 ms", strokes[s].durationMs in 40..81)
                    assertTrue(
                        "Stroke intensity must strictly decay: ${strokes[s].intensityMul} < ${strokes[s - 1].intensityMul}",
                        strokes[s].intensityMul < strokes[s - 1].intensityMul,
                    )
                }
                val expectedDur = strokes.last().offsetMs + strokes.last().durationMs
                assertEquals(expectedDur, ev.durationMs)
            }
        }

        assertTrue("Expected >= 30 inspected events, got ${inspectedKeys.size}", inspectedKeys.size >= 30)
        assertTrue("Expected mix of 2-, 3-, and 4-stroke events ($count2/$count3/$count4)", count2 > 0 && count3 > 0 && count4 > 0)
    }

    @Test
    fun satelliteFieldUpdateAndLargeFrameDtNeverCauseBurst() {
        val model = identityMatrix()
        val snap1 = CloudTexturePairSnapshot(current = uniformSatelliteFrame(generationId = 1L, luminanceByte = 255))
        val snap2 = CloudTexturePairSnapshot(current = uniformSatelliteFrame(generationId = 2L, luminanceByte = 255))
        val cfg = satelliteConfig(intensity = LightningIntensityPreset.MEDIUM)
        val sim = LightningSystem(random = Random(808))

        // Advance until at least one fresh event just spawned (`ageMs == 0` -> guaranteed >= 70ms left).
        var t = 0f
        var spawnedStep = -1
        for (step in 0 until 500) {
            t = step * 0.016f
            val before = sim.totalSpawns
            sim.update(
                frame = frameContext(cfg, elapsedTimeSec = t),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                cloudCoverage = 0.85f,
                cloudMorphTimeSec = 0f,
                cloudDriftRad = 0f,
                cloudDynamicsEnabled = false,
                satelliteSnapshot = snap1,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = -1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
            if (sim.totalSpawns > before && sim.activeEventCount > 0) {
                spawnedStep = step
                break
            }
        }
        assertTrue("Expected at least one active flash before jump", spawnedStep >= 0)
        val activeBeforeJump = sim.toActiveEventSnapshots()
        val spawnsBeforeJump = sim.totalSpawns

        // Simulate AOD wake-up (+30.0s dt jump) AND simultaneous satellite frame generation swap.
        sim.update(
            frame = frameContext(cfg, elapsedTimeSec = t + 30.0f),
            cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
            cloudCoverage = 0.85f,
            cloudMorphTimeSec = 0f,
            cloudDriftRad = 0f,
            cloudDynamicsEnabled = false,
            satelliteSnapshot = snap2,
            earthModelMatrix = model,
            sunX = 0f, sunY = 0f, sunZ = -1f,
            camX = 0f, camY = 0f, camZ = 3.2f,
        )

        val spawnsDuringJump = sim.totalSpawns - spawnsBeforeJump
        assertTrue("30s dt jump + generation swap must never cause burst (spawns=$spawnsDuringJump)", spawnsDuringJump <= 2L)
        assertTrue("Active count must remain within preset cap", sim.activeEventCount <= cfg.cloudLightningIntensityPreset.maxConcurrent)

        val activeAfterJump = sim.toActiveEventSnapshots()
        val survivingCellIds = activeAfterJump.map { it.cellId }.toSet()
        assertTrue(
            "Existing freshly spawned flash must survive smooth field swap + clamped 50ms dt",
            activeBeforeJump.any { it.cellId in survivingCellIds },
        )
    }

    @Test
    fun proceduralModeFieldBuildsAndMapsInverseDriftWithoutNaN() {
        val model = identityMatrix()
        val cfg = WallpaperConfig(
            cloudMode = CloudMode.BASIC_PROCEDURAL,
            cloudCoverage = 0.72f,
            cloudDynamicsEnabled = true,
            cloudLightningEnabled = true,
            cloudLightningIntensityPreset = LightningIntensityPreset.HIGH,
        )
        val sim = LightningSystem(random = Random(404))
        val scratch = LightningStrokeDrawItem()
        var nonEmptyFeedFrames = 0
        var drawnStrokes = 0

        for (step in 0 until 600) {
            val t = step * 0.033f
            val drift = ((t * 0.35f) % (2.0 * PI).toFloat())
            val morph = t * 0.04f
            sim.update(
                frame = frameContext(cfg, elapsedTimeSec = t, cloudDriftRad = drift),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_PROCEDURAL_3D,
                cloudCoverage = cfg.cloudCoverage,
                cloudMorphTimeSec = morph,
                cloudDriftRad = drift,
                cloudDynamicsEnabled = true,
                satelliteSnapshot = CloudTexturePairSnapshot.EMPTY,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = -1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
            assertEquals(LightningFieldSourceKind.PROCEDURAL_FBM, sim.currentFieldSourceKind)

            val feed = sim.gpuFeed
            if (feed.count > 0) {
                nonEmptyFeedFrames++
                for (i in 0 until feed.count) {
                    val base = i * 4
                    val nx = feed.posRadiusVec4[base]
                    val ny = feed.posRadiusVec4[base + 1]
                    val nz = feed.posRadiusVec4[base + 2]
                    val radius = feed.posRadiusVec4[base + 3]
                    val bright = feed.intensityVec4[base]
                    assertTrue(nx.isFinite() && ny.isFinite() && nz.isFinite() && radius.isFinite() && bright.isFinite())
                    val normLen = sqrt(nx * nx + ny * ny + nz * nz)
                    assertEquals("Feed worldNormal must be unit length", 1.0f, normLen, 1e-4f)
                    assertTrue("Glow radius must be in 0.045..0.13", radius in 0.045f..0.13f)
                    assertTrue("Feed brightness must be positive", bright > 0f)
                }
            }

            sim.forEachActiveStroke(scratch) { item ->
                drawnStrokes++
                assertTrue(item.worldPosX.isFinite() && item.worldPosY.isFinite() && item.worldPosZ.isFinite())
                assertTrue(item.halfSizeWorld.isFinite() && item.halfSizeWorld > 0f)
                assertTrue(item.nightLimbMask.isFinite() && item.nightLimbMask in 0f..1f)
                val shellLen = sqrt(
                    item.worldPosX * item.worldPosX +
                        item.worldPosY * item.worldPosY +
                        item.worldPosZ * item.worldPosZ,
                )
                assertEquals(LightningSystem.LIGHTNING_SHELL_RADIUS, shellLen, 1e-4f)
            }
        }

        assertTrue("Procedural mode must produce non-empty gpuFeed frames", nonEmptyFeedFrames > 0)
        assertTrue("Procedural mode must produce active strokes", drawnStrokes > 0)
    }

    @Test
    fun disablingLightningOrCloudModeOffResetsStateAndDebugTelemetryLogs() {
        val model = identityMatrix()
        val snapshot = CloudTexturePairSnapshot(current = uniformSatelliteFrame(luminanceByte = 255))
        val logs = mutableListOf<String>()
        val cfgOn = satelliteConfig(intensity = LightningIntensityPreset.HIGH)
        val sim = LightningSystem(random = Random(612), debugLog = { logs.add(it) })

        for (step in 0 until 240) { // ~8 seconds -> triggers >= 1 debug telemetry line + active events
            sim.update(
                frame = frameContext(cfgOn, elapsedTimeSec = step * 0.033f),
                cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
                cloudCoverage = 0.85f,
                cloudMorphTimeSec = 0f,
                cloudDriftRad = 0.75f,
                cloudDynamicsEnabled = false,
                satelliteSnapshot = snapshot,
                earthModelMatrix = model,
                sunX = 0f, sunY = 0f, sunZ = -1f,
                camX = 0f, camY = 0f, camZ = 3.2f,
            )
        }
        assertTrue("Expected debug telemetry log in debug unit tests", logs.isNotEmpty())
        assertTrue("Expected spawns before disable", sim.totalSpawns > 0L)

        // Turning lightning off clears all active slots and GPU feed immediately.
        sim.update(
            frame = frameContext(cfgOn.copy(cloudLightningEnabled = false), elapsedTimeSec = 9.0f),
            cloudShaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
            cloudCoverage = 0.85f,
            cloudMorphTimeSec = 0f,
            cloudDriftRad = 0.75f,
            cloudDynamicsEnabled = false,
            satelliteSnapshot = snapshot,
            earthModelMatrix = model,
            sunX = 0f, sunY = 0f, sunZ = -1f,
            camX = 0f, camY = 0f, camZ = 3.2f,
        )
        assertEquals(0, sim.activeEventCount)
        assertEquals(0, sim.gpuFeed.count)
        assertTrue(sim.toActiveEventSnapshots().isEmpty())
    }
}
