package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.TextureQuality
import com.ecosystem.earthwallpaper.settings.WallpaperConfig

/**
 * Rev 0002 "Basic" clouds: seamless 3D domain-warped FBM on the cloud shell
 * (`clouds_procedural.{vert,frag}`). Uses no textures; `earth.frag` mode 1 reproduces the same
 * cloud field for shadows and city-light occlusion from the returned [CloudEarthShadowBinding].
 */
class ProceduralCloudLayer(context: Context) : CloudLayer {

    private val appContext: Context = context.applicationContext

    private var program: ShaderProgram? = null

    // Accumulated (not derived from absolute time) so speed changes never make the shapes jump.
    private var morphPhase: Double = 0.0
    private var lastElapsedSec: Float = Float.NaN
    private var lightningFeed: LightningGpuFeed = LightningGpuFeed.EMPTY

    override fun prepareShadowBinding(frame: WallpaperFrameContext): CloudEarthShadowBinding {
        advanceTime(frame)
        val effectiveDynamics = frame.config.cloudDynamicsEnabled && !frame.isBatterySaver
        val effectiveStormClouds = frame.config.cloudStormCloudsEnabled
        return CloudEarthShadowBinding(
            shaderMode = EarthCloudUniforms.SHADER_MODE_PROCEDURAL_3D,
            coverage = cloudCoverageOf(frame.config),
            morphTimeSec = morphPhase.toFloat(),
            octaves = octavesFor(frame),
            dynamicsEnabled = effectiveDynamics,
            stormsEnabled = effectiveStormClouds,
        )
    }

    override fun setLightningFeed(feed: LightningGpuFeed) {
        lightningFeed = feed
    }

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
    ) {
        val prog = program ?: ShaderProgram.fromAssets(
            context = appContext,
            vertexAssetPath = VERTEX_ASSET,
            fragmentAssetPath = FRAGMENT_ASSET,
        ).also { program = it }

        val effectiveDynamics = frame.config.cloudDynamicsEnabled && !frame.isBatterySaver
        val effectiveStormClouds = frame.config.cloudStormCloudsEnabled
        applyCloudShellBlendState()
        prog.use()
        prog.setMat4("uMvpMatrix", cloudsMvpMatrix)
        prog.setMat4("uModelMatrix", cloudsModelMatrix)
        prog.setVec3("uSunDir", sunX, sunY, sunZ)
        prog.setVec3("uCameraPos", camX, camY, camZ)
        prog.setFloat("uCloudDriftRad", finiteOr(frame.solar.cloudDriftRad, 0f))
        prog.setFloat("uMorphTime", morphPhase.toFloat())
        prog.setFloat("uCloudCoverage", cloudCoverageOf(frame.config))
        prog.setInt("uOctaves", octavesFor(frame))
        prog.setInt(EarthCloudUniforms.U_CLOUD_DYNAMICS_ENABLED, if (effectiveDynamics) 1 else 0)
        prog.setInt(EarthCloudUniforms.U_CLOUD_STORMS_ENABLED, if (effectiveStormClouds) 1 else 0)
        val lightningCount = lightningFeed.count.coerceIn(0, lightningFeed.maxLights)
        prog.setInt(EarthCloudUniforms.U_LIGHTNING_COUNT, lightningCount)
        if (lightningCount > 0) {
            prog.setVec4Array(
                EarthCloudUniforms.U_LIGHTNING_POS_RADIUS,
                lightningCount,
                lightningFeed.posRadiusVec4,
            )
            prog.setVec4Array(
                EarthCloudUniforms.U_LIGHTNING_INTENSITY,
                lightningCount,
                lightningFeed.intensityVec4,
            )
        }
        mesh.draw()
    }

    override fun release(contextLost: Boolean) {
        program?.release(contextLost)
        program = null
        morphPhase = 0.0
        lastElapsedSec = Float.NaN
        lightningFeed = LightningGpuFeed.EMPTY
    }

    private fun advanceTime(frame: WallpaperFrameContext) {
        val now = frame.elapsedTimeSec
        val prev = lastElapsedSec
        lastElapsedSec = if (now.isFinite()) now else Float.NaN
        if (!now.isFinite() || !prev.isFinite()) return

        // Negative dt = elapsed-time wrap or engine restart: hold the phase for one frame.
        val dt = (now - prev).coerceIn(0f, MAX_FRAME_DT_SEC)
        val effectiveDynamics = frame.config.cloudDynamicsEnabled && !frame.isBatterySaver
        var speed = finiteOr(frame.config.cloudSpeedMultiplier, WallpaperConfig.DEFAULT_CLOUD_SPEED)
            .coerceIn(WallpaperConfig.MIN_CLOUD_SPEED, WallpaperConfig.MAX_CLOUD_SPEED)
        if (frame.isBatterySaver) speed *= BATTERY_SAVER_SPEED_FACTOR
        val dynamicsFactor = if (effectiveDynamics) DYNAMICS_MORPH_MULTIPLIER else 1.0
        morphPhase = (morphPhase + dt * speed * MORPH_UNITS_PER_SEC * dynamicsFactor) % MORPH_WRAP
    }

    private companion object {
        const val VERTEX_ASSET = "shaders/clouds_procedural.vert"
        const val FRAGMENT_ASSET = "shaders/clouds_procedural.frag"

        const val OCTAVES_FULL = 5
        const val OCTAVES_LOW = 3
        const val MORPH_UNITS_PER_SEC = 0.012
        const val DYNAMICS_MORPH_MULTIPLIER = 1.65
        const val MORPH_WRAP = 1024.0
        const val MAX_FRAME_DT_SEC = 0.25f
        const val BATTERY_SAVER_SPEED_FACTOR = 0.5f

        fun octavesFor(frame: WallpaperFrameContext): Int =
            if (frame.isBatterySaver || frame.config.textureQuality == TextureQuality.LOW_1K) {
                OCTAVES_LOW
            } else {
                OCTAVES_FULL
            }
    }
}

/** Coverage slider value (`0.15..0.90`) shared by both cloud layers. */
internal fun cloudCoverageOf(config: WallpaperConfig): Float =
    finiteOr(config.cloudCoverage, WallpaperConfig.DEFAULT_CLOUD_COVERAGE)
        .coerceIn(WallpaperConfig.MIN_CLOUD_COVERAGE, WallpaperConfig.MAX_CLOUD_COVERAGE)

/** Pass 2 state: translucent shell over the opaque Earth, depth test ON, depth write OFF. */
internal fun applyCloudShellBlendState() {
    GLES30.glDepthMask(false)
    GLES30.glEnable(GLES30.GL_CULL_FACE)
    GLES30.glCullFace(GLES30.GL_BACK)
    GLES30.glEnable(GLES30.GL_BLEND)
    GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
}

private fun finiteOr(value: Float, fallback: Float): Float = if (value.isFinite()) value else fallback
