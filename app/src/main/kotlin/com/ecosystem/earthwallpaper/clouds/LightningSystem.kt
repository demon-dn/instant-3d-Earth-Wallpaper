package com.ecosystem.earthwallpaper.clouds

import android.util.Log
import com.ecosystem.earthwallpaper.BuildConfig
import com.ecosystem.earthwallpaper.gl.EarthCloudUniforms
import com.ecosystem.earthwallpaper.gl.LightningEvent
import com.ecosystem.earthwallpaper.gl.LightningGpuFeed
import com.ecosystem.earthwallpaper.gl.LightningSimulation
import com.ecosystem.earthwallpaper.gl.LightningStrokeDrawItem
import com.ecosystem.earthwallpaper.gl.MAX_LIGHTNING_LIGHTS
import com.ecosystem.earthwallpaper.gl.MAX_STROKES_PER_EVENT
import com.ecosystem.earthwallpaper.gl.Stroke
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Isolated per-renderer discrete night-lightning controller.
 *
 * Uses a Poisson arrival process, Vose Alias `O(1)` spatial sampling from [LightningField],
 * `2..4` decaying return strokes, anti-stacking (`maxPerCell = 1` + angular separation),
 * exact inverse cloud-drift mapping, visible night-hemisphere gating, and a fixed `16`-slot
 * pre-allocated pool so the hot [update] / [forEachActiveStroke] path performs zero heap
 * allocations per frame.
 */
class LightningSystem(
    private val random: Random = Random.Default,
    private val debugLog: ((String) -> Unit)? = null,
) : LightningSimulation {

    private class MutableLightningSlot {
        var active: Boolean = false
        var cellId: Int = -1
        var uTex: Float = 0f
        var vTex: Float = 0f
        var sourceKind: LightningFieldSourceKind = LightningFieldSourceKind.EMPTY
        var startTimeMs: Long = 0L
        var ageMs: Float = 0f
        var durationMs: Float = 0f
        var intensity: Float = 0f
        var angularRadiusRad: Float = 0f
        var aspect: Float = 1.5f
        var angleRad: Float = 0f
        var branchSeed: Float = 0f
        var strokeCount: Int = 0
        val strokeOffsetMs: IntArray = IntArray(MAX_STROKES_PER_EVENT)
        val strokeDurationMs: IntArray = IntArray(MAX_STROKES_PER_EVENT)
        val strokeIntensityMul: FloatArray = FloatArray(MAX_STROKES_PER_EVENT)

        // Cached per-frame spherical/world transform (zero allocations during draw and proximity checks)
        var localDirX: Float = 0f
        var localDirY: Float = 0f
        var localDirZ: Float = 1f
        var worldNormalX: Float = 0f
        var worldNormalY: Float = 0f
        var worldNormalZ: Float = 1f
        var worldPosX: Float = 0f
        var worldPosY: Float = 0f
        var worldPosZ: Float = LIGHTNING_SHELL_RADIUS
        var nightMask: Float = 0f
        var limbFade: Float = 0f
    }

    override val gpuFeed: LightningGpuFeed = LightningGpuFeed(MAX_LIGHTNING_LIGHTS)

    override var activeEventCount: Int = 0
        private set

    var totalSpawns: Long = 0L
        private set

    var rejectedCellCollisions: Long = 0L
        private set

    var rejectedProximityCollisions: Long = 0L
        private set

    val currentFieldSourceKind: LightningFieldSourceKind
        get() = currentField.sourceKind

    private val slots: Array<MutableLightningSlot> = Array(MAX_POOL_SLOTS) { MutableLightningSlot() }

    // Scratch output buffer for transform evaluation: [lx, ly, lz, wnx, wny, wnz, wpx, wpy, wpz]
    private val evalBuf: FloatArray = FloatArray(9)

    private var currentField: LightningField = LightningField.EMPTY
    private var cachedFallbackField: LightningField? = null
    private var hasBuiltField: Boolean = false
    private var builtSatelliteMode: Boolean = false
    private var builtGenerationId: Long = NO_GENERATION_ID
    private var builtCoverage: Float = Float.NaN
    private var builtMorphTimeSec: Float = Float.NaN
    private var builtFallbackEnabled: Boolean = false

    private var lastElapsedSec: Float = Float.NaN
    private var simulatedTimeMs: Double = 0.0
    private var nextSpawnCountdownSec: Float = Float.NaN
    private var currentBranchingEnabled: Boolean = true

    private var debugTelemetryElapsedSec: Float = 0f
    private var lastLoggedSpawns: Long = 0L

    override fun update(
        frame: WallpaperFrameContext,
        cloudShaderMode: Int,
        cloudCoverage: Float,
        cloudMorphTimeSec: Float,
        cloudDriftRad: Float,
        cloudDynamicsEnabled: Boolean,
        satelliteSnapshot: CloudTexturePairSnapshot,
        earthModelMatrix: FloatArray,
        sunX: Float,
        sunY: Float,
        sunZ: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
    ) {
        val config = frame.config
        if (
            !config.cloudLightningEnabled ||
            config.cloudMode == CloudMode.OFF ||
            cloudShaderMode == EarthCloudUniforms.SHADER_MODE_OFF
        ) {
            reset()
            return
        }

        // Strict dt clamp (<= 50 ms): waking from AOD/pause/rotation never triggers a burst.
        val nowSec = frame.elapsedTimeSec
        val dtSec = if (nowSec.isFinite() && lastElapsedSec.isFinite()) {
            (nowSec - lastElapsedSec).coerceIn(0f, MAX_FRAME_DT_SEC)
        } else {
            0f
        }
        if (nowSec.isFinite()) {
            lastElapsedSec = nowSec
        }
        simulatedTimeMs += dtSec.toDouble() * 1000.0

        val safeCoverage = sanitizeFinite(cloudCoverage, WallpaperConfig.DEFAULT_CLOUD_COVERAGE)
            .coerceIn(0f, 1f)
        val safeMorph = sanitizeFinite(cloudMorphTimeSec, 0f)
        val safeDriftRad = sanitizeFinite(cloudDriftRad, 0f)
        val safeCamX = sanitizeFinite(camX, 0f)
        val safeCamY = sanitizeFinite(camY, 0f)
        val safeCamZ = sanitizeFinite(camZ, 3f)

        val rawSx = sanitizeFinite(sunX, 0f)
        val rawSy = sanitizeFinite(sunY, 0f)
        val rawSz = sanitizeFinite(sunZ, 1f)
        val sunLen = sqrt(rawSx * rawSx + rawSy * rawSy + rawSz * rawSz)
        val snx = if (sunLen > 1e-6f) rawSx / sunLen else 0f
        val sny = if (sunLen > 1e-6f) rawSy / sunLen else 0f
        val snz = if (sunLen > 1e-6f) rawSz / sunLen else 1f

        currentBranchingEnabled = config.cloudLightningBranchingEnabled && !frame.isBatterySaver

        // Smoothly rebuild probability field when inputs change without wiping active flashes or timer.
        syncFieldIfNeeded(
            config = config,
            cloudShaderMode = cloudShaderMode,
            coverage = safeCoverage,
            morphTimeSec = safeMorph,
            satelliteSnapshot = satelliteSnapshot,
        )

        // Advance active events and retire expired ones.
        val dtMs = dtSec * 1000f
        var alive = 0
        for (i in 0 until MAX_POOL_SLOTS) {
            val slot = slots[i]
            if (!slot.active) continue
            slot.ageMs += dtMs
            if (slot.ageMs >= slot.durationMs) {
                slot.active = false
            } else {
                alive++
            }
        }
        activeEventCount = alive

        val preset = config.cloudLightningIntensityPreset
        val effectiveMaxConcurrent = if (frame.isBatterySaver) {
            min(preset.maxConcurrent, preset.batterySaverMaxConcurrent)
        } else {
            preset.maxConcurrent
        }.coerceIn(0, MAX_POOL_SLOTS)

        // Enforce immediate cap reduction if Battery Saver toggles ON or preset lowers mid-flight.
        if (activeEventCount > effectiveMaxConcurrent) {
            trimOldestSlotsToCap(effectiveMaxConcurrent)
        }

        // Refresh world positions and visibility gates for surviving active slots before proximity checks.
        for (i in 0 until MAX_POOL_SLOTS) {
            val slot = slots[i]
            if (!slot.active) continue
            updateSlotTransformAndMasks(
                slot = slot,
                cloudMorphTimeSec = safeMorph,
                cloudDriftRad = safeDriftRad,
                cloudDynamicsEnabled = cloudDynamicsEnabled,
                earthModelMatrix = earthModelMatrix,
                snx = snx,
                sny = sny,
                snz = snz,
                camX = safeCamX,
                camY = safeCamY,
                camZ = safeCamZ,
            )
        }

        // Poisson arrival loop (bounded to <= 2 steps per frame so bursts can never occur).
        val batteryRateMul = if (frame.isBatterySaver) BATTERY_SAVER_LAMBDA_MUL else 1.0f
        val fallbackRateMul = if (currentField.sourceKind == LightningFieldSourceKind.FALLBACK_TROPICAL) {
            FALLBACK_LAMBDA_MUL
        } else {
            1.0f
        }
        val effectiveLambda = (preset.lambdaPerSec * batteryRateMul * fallbackRateMul)
            .coerceAtLeast(MIN_LAMBDA_PER_SEC)

        if (!nextSpawnCountdownSec.isFinite()) {
            nextSpawnCountdownSec = sampleExponentialInterval(effectiveLambda)
        }
        nextSpawnCountdownSec -= dtSec

        var spawnSteps = 0
        while (nextSpawnCountdownSec <= 0f && spawnSteps < MAX_SPAWNS_PER_FRAME) {
            nextSpawnCountdownSec += sampleExponentialInterval(effectiveLambda)
            spawnSteps++
            if (activeEventCount < effectiveMaxConcurrent && currentField.totalWeight > 0.0) {
                trySpawnOne(
                    config = config,
                    cloudMorphTimeSec = safeMorph,
                    cloudDriftRad = safeDriftRad,
                    cloudDynamicsEnabled = cloudDynamicsEnabled,
                    earthModelMatrix = earthModelMatrix,
                    snx = snx,
                    sny = sny,
                    snz = snz,
                    camX = safeCamX,
                    camY = safeCamY,
                    camZ = safeCamZ,
                )
            }
        }
        if (nextSpawnCountdownSec < 0f) {
            nextSpawnCountdownSec = sampleExponentialInterval(effectiveLambda)
        }

        // Populate zero-GC GPU uniform feed (up to MAX_LIGHTNING_LIGHTS = 8).
        val cloudGlowWeight = if (config.cloudLightningCloudGlowEnabled && !frame.isBatterySaver) 1.0f else 0.0f
        val oceanGlowWeight = 1.0f
        val posRadius = gpuFeed.posRadiusVec4
        val intensityBuf = gpuFeed.intensityVec4
        var feedCount = 0

        for (i in 0 until MAX_POOL_SLOTS) {
            if (feedCount >= gpuFeed.maxLights) break
            val slot = slots[i]
            if (!slot.active) continue
            if (slot.nightMask <= VISIBILITY_EPSILON || slot.limbFade <= VISIBILITY_EPSILON) continue

            val eventProgress = (slot.ageMs / slot.durationMs.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val eventEnv = eventEnvelope(eventProgress)
            var strokeSum = 0f
            for (s in 0 until slot.strokeCount) {
                val localAge = slot.ageMs - slot.strokeOffsetMs[s]
                val strokeDur = slot.strokeDurationMs[s].toFloat()
                if (localAge >= 0f && localAge < strokeDur && strokeDur > 0f) {
                    val p = (localAge / strokeDur).coerceIn(0f, 1f)
                    strokeSum += slot.intensity * slot.strokeIntensityMul[s] * strokeEnvelope(p) * eventEnv
                }
            }
            val instantBright = strokeSum * slot.nightMask
            if (instantBright <= BRIGHTNESS_EPSILON) continue

            val base = feedCount * 4
            posRadius[base] = slot.worldNormalX
            posRadius[base + 1] = slot.worldNormalY
            posRadius[base + 2] = slot.worldNormalZ
            posRadius[base + 3] = (slot.angularRadiusRad * GLOW_RADIUS_MULTIPLIER)
                .coerceIn(MIN_GLOW_RADIUS_RAD, MAX_GLOW_RADIUS_RAD)

            intensityBuf[base] = instantBright
            intensityBuf[base + 1] = cloudGlowWeight
            intensityBuf[base + 2] = oceanGlowWeight
            intensityBuf[base + 3] = 0f
            feedCount++
        }
        gpuFeed.count = feedCount

        if (BuildConfig.DEBUG) {
            debugTelemetryElapsedSec += dtSec
            if (debugTelemetryElapsedSec >= DEBUG_LOG_INTERVAL_SEC) {
                debugTelemetryElapsedSec = 0f
                if (activeEventCount > 0 || totalSpawns > lastLoggedSpawns) {
                    lastLoggedSpawns = totalSpawns
                    val msg = "active=$activeEventCount feed=$feedCount spawns=$totalSpawns " +
                        "cellRej=$rejectedCellCollisions proxRej=$rejectedProximityCollisions " +
                        "src=${currentField.sourceKind}"
                    val logger = debugLog
                    if (logger != null) {
                        logger(msg)
                    } else {
                        runCatching { Log.d(TAG, msg) }
                    }
                }
            }
        }
    }

    override fun forEachActiveStroke(
        scratch: LightningStrokeDrawItem,
        visitor: (LightningStrokeDrawItem) -> Unit,
    ) {
        if (activeEventCount <= 0) return
        for (i in 0 until MAX_POOL_SLOTS) {
            val slot = slots[i]
            if (!slot.active) continue
            if (slot.nightMask <= VISIBILITY_EPSILON || slot.limbFade <= VISIBILITY_EPSILON) continue

            val eventProgress = (slot.ageMs / slot.durationMs.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val halfSizeWorld = slot.angularRadiusRad * LIGHTNING_SHELL_RADIUS
            val nightLimbMask = slot.nightMask * slot.limbFade

            for (s in 0 until slot.strokeCount) {
                val localAge = slot.ageMs - slot.strokeOffsetMs[s]
                val strokeDur = slot.strokeDurationMs[s].toFloat()
                if (localAge >= 0f && localAge < strokeDur && strokeDur > 0f) {
                    scratch.worldPosX = slot.worldPosX
                    scratch.worldPosY = slot.worldPosY
                    scratch.worldPosZ = slot.worldPosZ
                    scratch.halfSizeWorld = halfSizeWorld
                    scratch.eventProgress = eventProgress
                    scratch.strokeProgress = (localAge / strokeDur).coerceIn(0f, 1f)
                    scratch.intensity = slot.intensity * slot.strokeIntensityMul[s]
                    scratch.branchSeed = slot.branchSeed
                    scratch.aspect = slot.aspect
                    scratch.angleRad = slot.angleRad
                    scratch.branchingEnabled = currentBranchingEnabled
                    scratch.nightLimbMask = nightLimbMask
                    visitor(scratch)
                }
            }
        }
    }

    override fun reset() {
        for (i in 0 until MAX_POOL_SLOTS) {
            slots[i].active = false
        }
        activeEventCount = 0
        gpuFeed.clear()
        currentField = LightningField.EMPTY
        hasBuiltField = false
        builtGenerationId = NO_GENERATION_ID
        builtCoverage = Float.NaN
        builtMorphTimeSec = Float.NaN
        lastElapsedSec = Float.NaN
        nextSpawnCountdownSec = Float.NaN
        debugTelemetryElapsedSec = 0f
    }

    /**
     * Diagnostic/test-only snapshot of active events. Never call from the GL render loop.
     */
    fun toActiveEventSnapshots(): List<LightningEvent> {
        if (activeEventCount <= 0) return emptyList()
        val result = ArrayList<LightningEvent>(activeEventCount)
        for (i in 0 until MAX_POOL_SLOTS) {
            val slot = slots[i]
            if (!slot.active) continue
            val strokes = ArrayList<Stroke>(slot.strokeCount)
            for (s in 0 until slot.strokeCount) {
                strokes.add(
                    Stroke(
                        offsetMs = slot.strokeOffsetMs[s],
                        durationMs = slot.strokeDurationMs[s],
                        intensityMul = slot.strokeIntensityMul[s],
                    ),
                )
            }
            val latRad = asin(slot.localDirY.coerceIn(-1f, 1f))
            val lonRad = atan2(slot.localDirX, slot.localDirZ)
            result.add(
                LightningEvent(
                    cellId = slot.cellId,
                    latRad = latRad,
                    lonRad = lonRad,
                    startTimeMs = slot.startTimeMs,
                    durationMs = slot.durationMs.toInt(),
                    intensity = slot.intensity,
                    angularRadiusRad = slot.angularRadiusRad,
                    aspect = slot.aspect,
                    angleRad = slot.angleRad,
                    strokes = strokes,
                    branchSeed = slot.branchSeed,
                ),
            )
        }
        return result
    }

    private fun syncFieldIfNeeded(
        config: WallpaperConfig,
        cloudShaderMode: Int,
        coverage: Float,
        morphTimeSec: Float,
        satelliteSnapshot: CloudTexturePairSnapshot,
    ) {
        val satelliteMode = cloudShaderMode == EarthCloudUniforms.SHADER_MODE_SATELLITE_R8 ||
            (config.cloudMode == CloudMode.PRO_SATELLITE && config.proCloudNetworkConsentGranted)
        val fallbackEnabled = config.cloudLightningFallbackRandomEnabled
        val satFrame = satelliteSnapshot.current
        val satGenId = satFrame?.generationId ?: NO_GENERATION_ID

        val needsRebuild = when {
            !hasBuiltField -> true
            satelliteMode != builtSatelliteMode -> true
            fallbackEnabled != builtFallbackEnabled -> true
            satelliteMode -> satGenId != builtGenerationId ||
                !builtCoverage.isFinite() ||
                abs(coverage - builtCoverage) >= COVERAGE_REBUILD_EPSILON
            else -> !builtCoverage.isFinite() ||
                !builtMorphTimeSec.isFinite() ||
                abs(coverage - builtCoverage) >= COVERAGE_REBUILD_EPSILON ||
                abs(morphTimeSec - builtMorphTimeSec) >= PROCEDURAL_MORPH_REBUILD_EPSILON
        }
        if (!needsRebuild) return

        val primary = if (satelliteMode) {
            if (satFrame != null) {
                LightningField.buildFromSatellite(satFrame, coverage)
            } else {
                LightningField.EMPTY
            }
        } else {
            LightningField.buildFromProcedural(morphTimeSec, coverage)
        }

        currentField = if (primary.totalWeight > 0.0) {
            primary
        } else if (fallbackEnabled) {
            cachedFallbackField ?: LightningField.buildFallbackTropical().also { cachedFallbackField = it }
        } else {
            LightningField.EMPTY
        }

        hasBuiltField = true
        builtSatelliteMode = satelliteMode
        builtGenerationId = satGenId
        builtCoverage = coverage
        builtMorphTimeSec = morphTimeSec
        builtFallbackEnabled = fallbackEnabled
    }

    private fun trySpawnOne(
        config: WallpaperConfig,
        cloudMorphTimeSec: Float,
        cloudDriftRad: Float,
        cloudDynamicsEnabled: Boolean,
        earthModelMatrix: FloatArray,
        snx: Float,
        sny: Float,
        snz: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
    ): Boolean {
        val field = currentField
        if (field.isEmpty) return false

        val freeSlot = findFreeSlot() ?: return false
        val gridW = field.width
        val gridH = field.height

        for (attempt in 0 until MAX_SPAWN_ATTEMPTS) {
            val cellId = field.sampleCell(random.nextDouble(), random.nextDouble())
            if (cellId < 0) return false

            if (isCellActive(cellId)) {
                rejectedCellCollisions++
                continue
            }

            val gx = cellId % gridW
            val gy = cellId / gridW
            val jx = LightningField.irwinHallJitter(random.nextDouble(), random.nextDouble(), random.nextDouble())
            val jy = LightningField.irwinHallJitter(random.nextDouble(), random.nextDouble(), random.nextDouble())
            val uTex = ((gx + jx) / gridW.toDouble()).toFloat()
            val vTex = ((gy + jy) / gridH.toDouble()).toFloat()

            evaluateWorldTransform(
                uTex = uTex,
                vTex = vTex,
                sourceKind = field.sourceKind,
                cloudMorphTimeSec = cloudMorphTimeSec,
                cloudDriftRad = cloudDriftRad,
                cloudDynamicsEnabled = cloudDynamicsEnabled,
                earthModelMatrix = earthModelMatrix,
                out = evalBuf,
            )

            val wnx = evalBuf[3]
            val wny = evalBuf[4]
            val wnz = evalBuf[5]
            val wpx = evalBuf[6]
            val wpy = evalBuf[7]
            val wpz = evalBuf[8]

            val ndotl = wnx * snx + wny * sny + wnz * snz
            if (ndotl >= NIGHT_SPAWN_NDOTL_MAX) continue

            val toCamX = camX - wpx
            val toCamY = camY - wpy
            val toCamZ = camZ - wpz
            val toCamLen = sqrt(toCamX * toCamX + toCamY * toCamY + toCamZ * toCamZ)
            if (toCamLen <= 1e-6f) continue
            val ndv = (wnx * toCamX + wny * toCamY + wnz * toCamZ) / toCamLen
            if (ndv <= VISIBLE_SPAWN_NDV_MIN) continue

            if (isTooCloseToActiveSlot(wnx, wny, wnz)) {
                rejectedProximityCollisions++
                continue
            }

            initializeSlot(
                slot = freeSlot,
                cellId = cellId,
                uTex = uTex,
                vTex = vTex,
                sourceKind = field.sourceKind,
                cellNorm = field.cellNormalizedIntensity[cellId],
                sizeScaleFactor = config.cloudLightningSizePreset.scaleFactor,
                ndotl = ndotl,
                ndv = ndv,
            )
            activeEventCount++
            totalSpawns++
            return true
        }
        return false
    }

    private fun initializeSlot(
        slot: MutableLightningSlot,
        cellId: Int,
        uTex: Float,
        vTex: Float,
        sourceKind: LightningFieldSourceKind,
        cellNorm: Float,
        sizeScaleFactor: Float,
        ndotl: Float,
        ndv: Float,
    ) {
        slot.active = true
        slot.cellId = cellId
        slot.uTex = uTex
        slot.vTex = vTex
        slot.sourceKind = sourceKind
        slot.startTimeMs = simulatedTimeMs.toLong()
        slot.ageMs = 0f

        val strokes = random.nextInt(MIN_STROKES_PER_EVENT, MAX_STROKES_PER_EVENT + 1)
        slot.strokeCount = strokes
        slot.strokeOffsetMs[0] = 0
        slot.strokeDurationMs[0] = random.nextInt(45, 86)
        slot.strokeIntensityMul[0] = 1.0f

        for (s in 1 until strokes) {
            slot.strokeOffsetMs[s] = slot.strokeOffsetMs[s - 1] + random.nextInt(30, 91)
            slot.strokeDurationMs[s] = random.nextInt(40, 82)
            val baseMul = when (s) {
                1 -> 0.72f
                2 -> 0.50f
                else -> 0.35f
            }
            val prevMul = slot.strokeIntensityMul[s - 1]
            val upperBound = (prevMul - 0.05f).coerceAtLeast(0.18f)
            slot.strokeIntensityMul[s] = (baseMul + randomFloat(-0.08f, 0.08f)).coerceIn(0.18f, upperBound)
        }

        val lastIdx = strokes - 1
        slot.durationMs = (slot.strokeOffsetMs[lastIdx] + slot.strokeDurationMs[lastIdx]).toFloat()

        val clampedNorm = cellNorm.coerceIn(0f, 1f)
        slot.intensity = (0.58f + 0.24f * clampedNorm + randomFloat(-0.10f, 0.18f)).coerceIn(0.55f, 1.0f)
        slot.angularRadiusRad = (randomFloat(0.022f, 0.048f) * sizeScaleFactor).coerceIn(0.015f, 0.072f)
        slot.aspect = randomFloat(1.25f, 2.00f)
        slot.angleRad = randomFloat(0f, TWO_PI_F)
        slot.branchSeed = randomFloat(0f, 1f)

        slot.localDirX = evalBuf[0]
        slot.localDirY = evalBuf[1]
        slot.localDirZ = evalBuf[2]
        slot.worldNormalX = evalBuf[3]
        slot.worldNormalY = evalBuf[4]
        slot.worldNormalZ = evalBuf[5]
        slot.worldPosX = evalBuf[6]
        slot.worldPosY = evalBuf[7]
        slot.worldPosZ = evalBuf[8]
        slot.nightMask = 1.0f - LightningField.smoothstep(-0.18f, -0.02f, ndotl)
        slot.limbFade = LightningField.smoothstep(0.04f, 0.24f, ndv)
    }

    private fun updateSlotTransformAndMasks(
        slot: MutableLightningSlot,
        cloudMorphTimeSec: Float,
        cloudDriftRad: Float,
        cloudDynamicsEnabled: Boolean,
        earthModelMatrix: FloatArray,
        snx: Float,
        sny: Float,
        snz: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
    ) {
        evaluateWorldTransform(
            uTex = slot.uTex,
            vTex = slot.vTex,
            sourceKind = slot.sourceKind,
            cloudMorphTimeSec = cloudMorphTimeSec,
            cloudDriftRad = cloudDriftRad,
            cloudDynamicsEnabled = cloudDynamicsEnabled,
            earthModelMatrix = earthModelMatrix,
            out = evalBuf,
        )
        val wnx = evalBuf[3]
        val wny = evalBuf[4]
        val wnz = evalBuf[5]
        val wpx = evalBuf[6]
        val wpy = evalBuf[7]
        val wpz = evalBuf[8]

        slot.localDirX = evalBuf[0]
        slot.localDirY = evalBuf[1]
        slot.localDirZ = evalBuf[2]
        slot.worldNormalX = wnx
        slot.worldNormalY = wny
        slot.worldNormalZ = wnz
        slot.worldPosX = wpx
        slot.worldPosY = wpy
        slot.worldPosZ = wpz

        val ndotl = wnx * snx + wny * sny + wnz * snz
        val toCamX = camX - wpx
        val toCamY = camY - wpy
        val toCamZ = camZ - wpz
        val toCamLen = sqrt(toCamX * toCamX + toCamY * toCamY + toCamZ * toCamZ)
        val ndv = if (toCamLen > 1e-6f) (wnx * toCamX + wny * toCamY + wnz * toCamZ) / toCamLen else 0f

        slot.nightMask = 1.0f - LightningField.smoothstep(-0.18f, -0.02f, ndotl)
        slot.limbFade = LightningField.smoothstep(0.04f, 0.24f, ndv)
    }

    /**
     * Exact inverse of cloud drift/swirl followed by `earthModelMatrix` linear transform.
     * Writes `[lx, ly, lz, wnx, wny, wnz, wpx, wpy, wpz]` into [out] without allocations.
     */
    private fun evaluateWorldTransform(
        uTex: Float,
        vTex: Float,
        sourceKind: LightningFieldSourceKind,
        cloudMorphTimeSec: Float,
        cloudDriftRad: Float,
        cloudDynamicsEnabled: Boolean,
        earthModelMatrix: FloatArray,
        out: FloatArray,
    ) {
        var lx: Double
        var ly: Double
        var lz: Double

        when (sourceKind) {
            LightningFieldSourceKind.SATELLITE_RASTER -> {
                val vSphere = vTex.toDouble().coerceIn(0.001, 0.999)
                val drift = cloudDriftRad.toDouble()
                val latFactor = 0.85 + 0.30 * cos((vSphere - 0.5) * PI)
                val shiftX = -INV_TAU_D * (drift + (latFactor - 1.0) * sin(drift))
                val uSphere = positiveFract(uTex.toDouble() - shiftX)
                val phi = PI * vSphere
                val lambda = (uSphere - 0.5) * TWO_PI_D
                val sinPhi = sin(phi)
                lx = sinPhi * sin(lambda)
                ly = cos(phi)
                lz = sinPhi * cos(lambda)
            }

            LightningFieldSourceKind.PROCEDURAL_FBM -> {
                val vClamped = vTex.toDouble().coerceIn(0.001, 0.999)
                val phi = PI * vClamped
                val lambda = (uTex.toDouble() - 0.5) * TWO_PI_D
                val sinPhi = sin(phi)
                val px = sinPhi * sin(lambda)
                val py = cos(phi)
                val pz = sinPhi * cos(lambda)

                // Step 1: Invert applyProceduralSwirl (`h(a) = a - ang(rotateY(p, -a)) = 0`)
                // via 2 secant steps: strictly monotonic for |d(ang)/da| < 1, zero allocations.
                var qx = px
                var qz = pz
                if (cloudDynamicsEnabled) {
                    val polarMask = sqrt((1.0 - py * py).coerceAtLeast(0.0))
                    val morph = cloudMorphTimeSec.toDouble()
                    var a0 = 0.0
                    val f0 = proceduralSwirlAngle(px, pz, polarMask, morph)
                    var h0 = a0 - f0
                    var a1 = f0.coerceIn(-SWIRL_MAX_RAD, SWIRL_MAX_RAD)
                    for (iter in 0 until 2) {
                        val c1 = cos(-a1)
                        val s1 = sin(-a1)
                        val rx = px * c1 + pz * s1
                        val rz = -px * s1 + pz * c1
                        val h1 = a1 - proceduralSwirlAngle(rx, rz, polarMask, morph)
                        val denom = h1 - h0
                        val nextA = if (abs(denom) > 1e-7) {
                            (a1 - h1 * (a1 - a0) / denom).coerceIn(-SWIRL_MAX_RAD, SWIRL_MAX_RAD)
                        } else {
                            a1
                        }
                        a0 = a1
                        h0 = h1
                        a1 = nextA
                    }
                    val cs = cos(-a1)
                    val sn = sin(-a1)
                    qx = px * cs + pz * sn
                    qz = -px * sn + pz * cs
                }

                // Step 2: Invert cloudDriftRotate around +Y by -a.
                val drift = cloudDriftRad.toDouble()
                val a = -drift + 0.22 * cos(py * PI) * sin(drift)
                val negA = -a
                val ca = cos(negA)
                val sa = sin(negA)
                lx = qx * ca + qz * sa
                ly = py
                lz = -qx * sa + qz * ca
            }

            LightningFieldSourceKind.FALLBACK_TROPICAL,
            LightningFieldSourceKind.EMPTY,
            -> {
                val vClamped = vTex.toDouble().coerceIn(0.001, 0.999)
                val phi = PI * vClamped
                val lambda = (uTex.toDouble() - 0.5) * TWO_PI_D
                val sinPhi = sin(phi)
                lx = sinPhi * sin(lambda)
                ly = cos(phi)
                lz = sinPhi * cos(lambda)
            }
        }

        val lLen = sqrt((lx * lx + ly * ly + lz * lz).coerceAtLeast(1e-12))
        val nlx = (lx / lLen).toFloat()
        val nly = (ly / lLen).toFloat()
        val nlz = (lz / lLen).toFloat()

        val wx: Float
        val wy: Float
        val wz: Float
        val tx: Float
        val ty: Float
        val tz: Float
        if (earthModelMatrix.size >= 16) {
            wx = earthModelMatrix[0] * nlx + earthModelMatrix[4] * nly + earthModelMatrix[8] * nlz
            wy = earthModelMatrix[1] * nlx + earthModelMatrix[5] * nly + earthModelMatrix[9] * nlz
            wz = earthModelMatrix[2] * nlx + earthModelMatrix[6] * nly + earthModelMatrix[10] * nlz
            tx = sanitizeFinite(earthModelMatrix[12], 0f)
            ty = sanitizeFinite(earthModelMatrix[13], 0f)
            tz = sanitizeFinite(earthModelMatrix[14], 0f)
        } else {
            wx = nlx
            wy = nly
            wz = nlz
            tx = 0f
            ty = 0f
            tz = 0f
        }

        val wLen = sqrt((wx * wx + wy * wy + wz * wz).coerceAtLeast(1e-12f))
        val wnx = wx / wLen
        val wny = wy / wLen
        val wnz = wz / wLen

        out[0] = nlx
        out[1] = nly
        out[2] = nlz
        out[3] = wnx
        out[4] = wny
        out[5] = wnz
        out[6] = wnx * LIGHTNING_SHELL_RADIUS + tx
        out[7] = wny * LIGHTNING_SHELL_RADIUS + ty
        out[8] = wnz * LIGHTNING_SHELL_RADIUS + tz
    }

    private fun trimOldestSlotsToCap(cap: Int) {
        while (activeEventCount > cap) {
            var oldestIdx = -1
            var maxAge = -1f
            for (i in 0 until MAX_POOL_SLOTS) {
                val slot = slots[i]
                if (slot.active && slot.ageMs > maxAge) {
                    maxAge = slot.ageMs
                    oldestIdx = i
                }
            }
            if (oldestIdx < 0) break
            slots[oldestIdx].active = false
            activeEventCount--
        }
    }

    private fun findFreeSlot(): MutableLightningSlot? {
        for (i in 0 until MAX_POOL_SLOTS) {
            val slot = slots[i]
            if (!slot.active) return slot
        }
        return null
    }

    private fun isCellActive(cellId: Int): Boolean {
        for (i in 0 until MAX_POOL_SLOTS) {
            val slot = slots[i]
            if (slot.active && slot.cellId == cellId) return true
        }
        return false
    }

    private fun isTooCloseToActiveSlot(wnx: Float, wny: Float, wnz: Float): Boolean {
        val dx = wnx.toDouble()
        val dy = wny.toDouble()
        val dz = wnz.toDouble()
        for (i in 0 until MAX_POOL_SLOTS) {
            val slot = slots[i]
            if (!slot.active) continue
            val cosAngle = dx * slot.worldNormalX.toDouble() +
                dy * slot.worldNormalY.toDouble() +
                dz * slot.worldNormalZ.toDouble()
            if (cosAngle > COS_MIN_ANGULAR_SEPARATION) return true
        }
        return false
    }

    private fun sampleExponentialInterval(lambdaPerSec: Float): Float {
        val u = random.nextDouble().coerceAtLeast(1e-6)
        return (-ln(u) / lambdaPerSec.toDouble()).toFloat()
    }

    private fun randomFloat(minVal: Float, maxVal: Float): Float =
        minVal + (maxVal - minVal) * random.nextFloat()

    companion object {
        private const val TAG: String = "LightningSystem"

        const val MAX_POOL_SLOTS: Int = 16
        const val LIGHTNING_SHELL_RADIUS: Float = 1.014f
        const val MIN_ANGULAR_SEPARATION_RAD: Float = 0.045f

        private const val MIN_STROKES_PER_EVENT: Int = 2
        private const val MAX_FRAME_DT_SEC: Float = 0.05f
        private const val MAX_SPAWNS_PER_FRAME: Int = 2
        private const val MAX_SPAWN_ATTEMPTS: Int = 12

        private const val COVERAGE_REBUILD_EPSILON: Float = 0.03f
        private const val PROCEDURAL_MORPH_REBUILD_EPSILON: Float = 0.08f

        private const val BATTERY_SAVER_LAMBDA_MUL: Float = 0.60f
        private const val FALLBACK_LAMBDA_MUL: Float = 0.45f
        private const val MIN_LAMBDA_PER_SEC: Float = 1e-4f

        private const val NIGHT_SPAWN_NDOTL_MAX: Float = -0.05f
        private const val VISIBLE_SPAWN_NDV_MIN: Float = 0.04f
        private const val VISIBILITY_EPSILON: Float = 0.001f
        private const val BRIGHTNESS_EPSILON: Float = 0.001f

        private const val GLOW_RADIUS_MULTIPLIER: Float = 2.5f
        private const val MIN_GLOW_RADIUS_RAD: Float = 0.045f
        private const val MAX_GLOW_RADIUS_RAD: Float = 0.13f

        private const val DEBUG_LOG_INTERVAL_SEC: Float = 5.0f
        private const val NO_GENERATION_ID: Long = Long.MIN_VALUE

        private const val TWO_PI_D: Double = 2.0 * PI
        private const val TWO_PI_F: Float = (2.0 * PI).toFloat()
        private const val INV_TAU_D: Double = 1.0 / (2.0 * PI)
        private const val SWIRL_MAX_RAD: Double = 0.14

        private fun proceduralSwirlAngle(x: Double, z: Double, polarMask: Double, morph: Double): Double =
            SWIRL_MAX_RAD * sin(x * 5.0 + morph * 1.4) * cos(z * 5.0 - morph * 1.1) * polarMask

        // Slight 0.0001 rad safety cushion over 0.045 rad absorbs Float unit-vector rounding.
        private val COS_MIN_ANGULAR_SEPARATION: Double = cos(MIN_ANGULAR_SEPARATION_RAD.toDouble() + 0.0001)

        /** Synchronized with `lightning_flash.frag`: fast rise, exponential tail, zero at stroke end. */
        internal fun strokeEnvelope(p: Float): Float {
            val c = p.coerceIn(0f, 1f)
            return LightningField.smoothstep(0f, 0.07f, c) * exp(-c * 4.2f) * (1f - c)
        }

        /** Synchronized with `lightning_flash.frag`: smooth taper only in the last 15% of the event. */
        internal fun eventEnvelope(u: Float): Float {
            val c = u.coerceIn(0f, 1f)
            return 1f - LightningField.smoothstep(0.85f, 1.0f, c)
        }

        private fun positiveFract(x: Double): Double = x - floor(x)

        private fun sanitizeFinite(value: Float, fallback: Float): Float =
            if (value.isFinite()) value else fallback
    }
}
