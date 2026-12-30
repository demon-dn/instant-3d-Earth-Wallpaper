package com.ecosystem.earthwallpaper.gl

import android.content.Context
import com.ecosystem.earthwallpaper.clouds.CloudStateSource
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext

/**
 * Single source of truth for the Rev 0002 cloud `uniform` names in `earth.frag`.
 * Shaders (Stage 3) and `EarthRenderer` (Stage 4) must both use these exact strings.
 */
object EarthCloudUniforms {
    const val U_CLOUD_SHADER_MODE: String = "uCloudShaderMode"
    const val U_CLOUD_COVERAGE: String = "uCloudCoverage"
    const val U_CLOUD_MORPH_TIME: String = "uCloudMorphTime"
    const val U_CLOUD_OCTAVES: String = "uCloudOctaves"
    const val U_SAT_CLOUD_PREV_TEX: String = "uSatCloudPrevTex"
    const val U_SAT_CLOUD_CURR_TEX: String = "uSatCloudCurrTex"
    const val U_CLOUD_CROSSFADE_ALPHA: String = "uCloudCrossfadeAlpha"
    const val U_CLOUD_SHADOW_ENABLED: String = "uCloudShadowEnabled"
    const val U_CLOUD_DRIFT_RAD: String = "uCloudDriftRad"
    const val U_CLOUD_DYNAMICS_ENABLED: String = "uCloudDynamicsEnabled"
    const val U_CLOUD_STORMS_ENABLED: String = "uCloudStormsEnabled"
    const val U_CLOUD_LIGHTNING_ENABLED: String = "uCloudLightningEnabled"
    const val U_CLOUD_FLOW_PHASE: String = "uCloudFlowPhase"

    // Revision 2912-2 — discrete lightning GPU feed uniforms
    const val U_LIGHTNING_COUNT: String = "uLightningCount"
    const val U_LIGHTNING_POS_RADIUS: String = "uLightningPosRadius"
    const val U_LIGHTNING_INTENSITY: String = "uLightningIntensity"

    /** Values of [U_CLOUD_SHADER_MODE]. */
    const val SHADER_MODE_OFF: Int = 0
    const val SHADER_MODE_PROCEDURAL_3D: Int = 1
    const val SHADER_MODE_SATELLITE_R8: Int = 2
}

/**
 * Cloud parameters for `earth.frag` Pass 1 (shadows + city-light occlusion).
 * For `SHADER_MODE_SATELLITE_R8` both texture units are already bound when this is returned.
 */
data class CloudEarthShadowBinding(
    val shaderMode: Int,
    val texPrevUnit: Int = 4,
    val texCurrUnit: Int = 5,
    val crossfadeAlpha: Float = 1.0f,
    val coverage: Float = 0.55f,
    val morphTimeSec: Float = 0.0f,
    val octaves: Int = 3,
    val dynamicsEnabled: Boolean = false,
    val stormsEnabled: Boolean = false,
    val flowPhase: Float = 0.0f,
)

/** One cloud renderer (procedural or satellite). All methods run on the owning GL thread. */
interface CloudLayer {
    /**
     * Called BEFORE Earth Pass 1. Satellite layers upload new `GL_R8` frames and bind
     * `GL_TEXTURE4`/`GL_TEXTURE5` here so `earth.frag` never samples an empty unit.
     */
    fun prepareShadowBinding(frame: WallpaperFrameContext): CloudEarthShadowBinding

    /** Pass 2 sub-cloud illumination feed (zero-GC reference updated before [drawCloudShell]). */
    fun setLightningFeed(feed: LightningGpuFeed) = Unit

    /** Pass 2: translucent cloud shell (`r = 1.012`, alpha blend, depth write OFF). */
    fun drawCloudShell(
        frame: WallpaperFrameContext,
        mesh: SphereMesh,
        cloudsModelMatrix: FloatArray,
        cloudsMvpMatrix: FloatArray,
        sunX: Float,
        sunY: Float,
        sunZ: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
    )

    fun release(contextLost: Boolean)
}

class CloudLayerSuite(
    val procedural: CloudLayer,
    val satellite: CloudLayer,
)

typealias CloudLayerSuiteFactory = (Context, CloudStateSource) -> CloudLayerSuite

/** Draws nothing and requests `SHADER_MODE_OFF`; lets renderers compile before Stage 3 lands. */
object NoOpCloudLayer : CloudLayer {
    private val offBinding = CloudEarthShadowBinding(shaderMode = EarthCloudUniforms.SHADER_MODE_OFF)

    override fun prepareShadowBinding(frame: WallpaperFrameContext): CloudEarthShadowBinding = offBinding

    override fun drawCloudShell(
        frame: WallpaperFrameContext,
        mesh: SphereMesh,
        cloudsModelMatrix: FloatArray,
        cloudsMvpMatrix: FloatArray,
        sunX: Float,
        sunY: Float,
        sunZ: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
    ) = Unit

    override fun release(contextLost: Boolean) = Unit
}

object NoOpCloudLayerSuiteFactory : CloudLayerSuiteFactory {
    override fun invoke(context: Context, cloudStateSource: CloudStateSource): CloudLayerSuite =
        CloudLayerSuite(procedural = NoOpCloudLayer, satellite = NoOpCloudLayer)
}
