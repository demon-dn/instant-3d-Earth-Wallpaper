package com.ecosystem.earthwallpaper.gl

import com.ecosystem.earthwallpaper.clouds.CloudTexturePairSnapshot
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext

/** Hard upper bound for active discrete lightning lights uploaded as `vec4[8]` shader uniforms. */
const val MAX_LIGHTNING_LIGHTS: Int = 8

/** Maximum return strokes within a single discrete lightning event. */
const val MAX_STROKES_PER_EVENT: Int = 4

/** Immutable stroke timing and amplitude descriptor (used by tests and diagnostics). */
data class Stroke(
    val offsetMs: Int,
    val durationMs: Int,
    val intensityMul: Float,
)

/** Immutable snapshot of a discrete lightning event (used by tests and diagnostics). */
data class LightningEvent(
    val cellId: Int,
    val latRad: Float,
    val lonRad: Float,
    val startTimeMs: Long,
    val durationMs: Int,
    val intensity: Float,
    val angularRadiusRad: Float,
    val aspect: Float,
    val angleRad: Float,
    val strokes: List<Stroke>,
    val branchSeed: Float,
)

/** Pre-allocated uniform buffers uploaded to `earth.frag` and `clouds_*.frag` (0 GC per frame). */
class LightningGpuFeed(val maxLights: Int = MAX_LIGHTNING_LIGHTS) {
    var count: Int = 0

    /** Interleaved `vec4[maxLights]`: `(worldDirX, worldDirY, worldDirZ, glowRadiusRad)`. */
    val posRadiusVec4: FloatArray = FloatArray(maxLights * 4)

    /** Interleaved `vec4[maxLights]`: `(instantBrightness, cloudGlowWeight, oceanGlowWeight, 0f)`. */
    val intensityVec4: FloatArray = FloatArray(maxLights * 4)

    fun clear() {
        count = 0
    }

    companion object {
        val EMPTY: LightningGpuFeed = LightningGpuFeed(MAX_LIGHTNING_LIGHTS)
    }
}

/** Reusable per-stroke billboard draw payload populated by [LightningSimulation.forEachActiveStroke]. */
class LightningStrokeDrawItem {
    var worldPosX: Float = 0f
    var worldPosY: Float = 0f
    var worldPosZ: Float = 0f
    var halfSizeWorld: Float = 0.03f
    var eventProgress: Float = 0f
    var strokeProgress: Float = 0f
    var intensity: Float = 0f
    var branchSeed: Float = 0f
    var aspect: Float = 1.5f
    var angleRad: Float = 0f
    var branchingEnabled: Boolean = true
    var nightLimbMask: Float = 1f
}

/** Isolated per-EarthRenderer discrete lightning controller (never shared statically across Engines). */
interface LightningSimulation {
    val gpuFeed: LightningGpuFeed
    val activeEventCount: Int

    fun update(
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
    )

    /** Iterates currently firing strokes into [scratch] without heap allocations. */
    fun forEachActiveStroke(
        scratch: LightningStrokeDrawItem,
        visitor: (LightningStrokeDrawItem) -> Unit,
    )

    /** Clears active flashes and timing accumulator (e.g. `CloudMode.OFF`, GL release, context loss). */
    fun reset()
}

/** No-op fallback controller so renderers compile and stay silent before `LightningSystem` is wired. */
object NoOpLightningSimulation : LightningSimulation {
    override val gpuFeed: LightningGpuFeed = LightningGpuFeed.EMPTY
    override val activeEventCount: Int = 0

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
    ) = Unit

    override fun forEachActiveStroke(
        scratch: LightningStrokeDrawItem,
        visitor: (LightningStrokeDrawItem) -> Unit,
    ) = Unit

    override fun reset() = Unit
}
