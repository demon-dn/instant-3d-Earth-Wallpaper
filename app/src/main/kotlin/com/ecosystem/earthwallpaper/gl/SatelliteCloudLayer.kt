package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import android.os.SystemClock
import com.ecosystem.earthwallpaper.clouds.CloudLuminanceFrame
import com.ecosystem.earthwallpaper.clouds.CloudStateSource
import com.ecosystem.earthwallpaper.clouds.CloudTexturePairSnapshot
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.WallpaperConfig

/**
 * Rev 0002 "Pro" clouds: real satellite rasters as two `GL_R8` textures cross-faded on the cloud
 * shell (`clouds_satellite.{vert,frag}`) with Variant A UV wind drift.
 *
 * Texture units (P0-3): new frames are uploaded and `GL_TEXTURE4` (previous) / `GL_TEXTURE5`
 * (current) are bound inside [prepareShadowBinding], which runs BEFORE Earth Pass 1, so
 * `earth.frag` never samples an empty unit. Until the first raster is on the GPU every call is
 * delegated to the internal [fallback] procedural layer.
 */
class SatelliteCloudLayer(
    context: Context,
    private val cloudStateSource: CloudStateSource,
    private val fallback: ProceduralCloudLayer = ProceduralCloudLayer(context),
) : CloudLayer {

    private val appContext: Context = context.applicationContext

    private var program: ShaderProgram? = null

    private var prevTexId: Int = 0
    private var currTexId: Int = 0
    private var prevGenerationId: Long = NO_GENERATION
    private var currGenerationId: Long = NO_GENERATION
    private var crossfadeAlpha: Float = 1.0f
    private var lastElapsedSec: Float = Float.NaN
    private var flowPhase: Double = 0.0
    private var lightningFeed: LightningGpuFeed = LightningGpuFeed.EMPTY

    override fun prepareShadowBinding(frame: WallpaperFrameContext): CloudEarthShadowBinding {
        val snapshot = cloudStateSource.latestSnapshot()
        syncTextures(snapshot)
        if (currTexId == 0) {
            lastElapsedSec = Float.NaN
            return fallback.prepareShadowBinding(frame)
        }

        val now = frame.elapsedTimeSec
        val dt = if (now.isFinite() && lastElapsedSec.isFinite()) {
            (now - lastElapsedSec).coerceIn(0f, MAX_FRAME_DT_SEC)
        } else {
            0f
        }
        lastElapsedSec = if (now.isFinite()) now else Float.NaN

        val effectiveDynamics = frame.config.cloudDynamicsEnabled && !frame.isBatterySaver
        val effectiveStormClouds = frame.config.cloudStormCloudsEnabled
        if (effectiveDynamics) {
            val rawSpeed = frame.config.cloudSpeedMultiplier
            val speed = (if (rawSpeed.isFinite()) rawSpeed else WallpaperConfig.DEFAULT_CLOUD_SPEED)
                .coerceIn(WallpaperConfig.MIN_CLOUD_SPEED, WallpaperConfig.MAX_CLOUD_SPEED)
            flowPhase = (flowPhase + dt * speed / FLOW_CYCLE_SEC) % 1.0
        }

        crossfadeAlpha = computeCrossfadeAlpha(snapshot)
        bindTextureUnits()
        return CloudEarthShadowBinding(
            shaderMode = EarthCloudUniforms.SHADER_MODE_SATELLITE_R8,
            texPrevUnit = PREV_TEXTURE_UNIT,
            texCurrUnit = CURR_TEXTURE_UNIT,
            crossfadeAlpha = crossfadeAlpha,
            coverage = cloudCoverageOf(frame.config),
            dynamicsEnabled = effectiveDynamics,
            stormsEnabled = effectiveStormClouds,
            flowPhase = flowPhase.toFloat(),
        )
    }

    override fun setLightningFeed(feed: LightningGpuFeed) {
        lightningFeed = feed
        fallback.setLightningFeed(feed)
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
        if (currTexId == 0) {
            fallback.drawCloudShell(
                frame, mesh, cloudsModelMatrix, cloudsMvpMatrix, sunX, sunY, sunZ, camX, camY, camZ,
            )
            return
        }

        val prog = program ?: ShaderProgram.fromAssets(
            context = appContext,
            vertexAssetPath = VERTEX_ASSET,
            fragmentAssetPath = FRAGMENT_ASSET,
        ).also { program = it }

        // Re-bind: passes between Pass 1 and Pass 2 (e.g. the Moon) may have touched units 4/5.
        bindTextureUnits()
        applyCloudShellBlendState()
        prog.use()
        prog.setMat4("uMvpMatrix", cloudsMvpMatrix)
        prog.setMat4("uModelMatrix", cloudsModelMatrix)
        prog.setInt("uCloudTexPrev", PREV_TEXTURE_UNIT)
        prog.setInt("uCloudTexCurr", CURR_TEXTURE_UNIT)
        prog.setFloat("uCloudCrossfadeAlpha", crossfadeAlpha)
        prog.setFloat("uCloudCoverage", cloudCoverageOf(frame.config))
        prog.setFloat(
            "uCloudDriftRad",
            frame.solar.cloudDriftRad.takeIf { it.isFinite() } ?: 0f,
        )
        prog.setVec3("uSunDir", sunX, sunY, sunZ)
        prog.setVec3("uCameraPos", camX, camY, camZ)
        val effectiveDynamics = frame.config.cloudDynamicsEnabled && !frame.isBatterySaver
        val effectiveStormClouds = frame.config.cloudStormCloudsEnabled
        prog.setInt(EarthCloudUniforms.U_CLOUD_DYNAMICS_ENABLED, if (effectiveDynamics) 1 else 0)
        prog.setInt(EarthCloudUniforms.U_CLOUD_STORMS_ENABLED, if (effectiveStormClouds) 1 else 0)
        prog.setFloat(EarthCloudUniforms.U_CLOUD_FLOW_PHASE, flowPhase.toFloat())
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

    /** Cheap no-op when nothing is allocated (called every frame while Pro clouds are off). */
    override fun release(contextLost: Boolean) {
        if (!contextLost && (prevTexId != 0 || currTexId != 0)) {
            deleteTextures(intArrayOf(prevTexId, currTexId))
        }
        prevTexId = 0
        currTexId = 0
        prevGenerationId = NO_GENERATION
        currGenerationId = NO_GENERATION
        crossfadeAlpha = 1.0f
        lastElapsedSec = Float.NaN
        flowPhase = 0.0
        lightningFeed = LightningGpuFeed.EMPTY

        program?.release(contextLost)
        program = null
        fallback.release(contextLost)
    }

    private fun syncTextures(snapshot: CloudTexturePairSnapshot) {
        val wantCurrGen = snapshot.current?.generationId ?: NO_GENERATION
        val wantPrevGen = snapshot.previous?.generationId ?: NO_GENERATION
        if (wantCurrGen == currGenerationId && wantPrevGen == prevGenerationId) return

        // Typical rotation: old `current` becomes `previous` and is reused without re-upload.
        val newCurr = resolveTexture(snapshot.current)
        val newPrev = resolveTexture(snapshot.previous)
        deleteTextures(
            intArrayOf(prevTexId, currTexId).filter { it != newCurr && it != newPrev }.toIntArray(),
        )
        currTexId = newCurr
        prevTexId = newPrev
        currGenerationId = wantCurrGen
        prevGenerationId = wantPrevGen
    }

    private fun resolveTexture(frame: CloudLuminanceFrame?): Int = when {
        frame == null -> 0
        frame.generationId == currGenerationId -> currTexId
        frame.generationId == prevGenerationId -> prevTexId
        else -> uploadR8(frame)
    }

    /** Returns `0` for a malformed frame; its generation is still recorded, so it is never retried. */
    private fun uploadR8(frame: CloudLuminanceFrame): Int {
        val width = frame.width
        val height = frame.height
        if (width <= 0 || height <= 0) return 0
        val pixels = frame.luminanceBuffer.duplicate()
        pixels.position(0)
        if (pixels.limit() < width * height) return 0

        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return 0

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + CURR_TEXTURE_UNIT)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_R8,
            width,
            height,
            0,
            GLES30.GL_RED,
            GLES30.GL_UNSIGNED_BYTE,
            pixels,
        )
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, DEFAULT_UNPACK_ALIGNMENT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        return texId
    }

    /** With no previous raster, `currTexId` goes to BOTH units so no sampler reads an empty unit. */
    private fun bindTextureUnits() {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + PREV_TEXTURE_UNIT)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, if (prevTexId != 0) prevTexId else currTexId)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + CURR_TEXTURE_UNIT)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currTexId)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun computeCrossfadeAlpha(snapshot: CloudTexturePairSnapshot): Float {
        if (prevTexId == 0 || snapshot.previous == null) return 1.0f
        val durationMs = snapshot.transitionDurationMs
        if (durationMs <= 0L) return 1.0f
        val elapsedMs = SystemClock.elapsedRealtime() - snapshot.transitionStartRealtimeMs
        return (elapsedMs / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    private fun deleteTextures(ids: IntArray) {
        val live = ids.filter { it != 0 }.distinct().toIntArray()
        if (live.isNotEmpty()) {
            GLES30.glDeleteTextures(live.size, live, 0)
        }
    }

    private companion object {
        const val VERTEX_ASSET = "shaders/clouds_satellite.vert"
        const val FRAGMENT_ASSET = "shaders/clouds_satellite.frag"
        const val PREV_TEXTURE_UNIT = 4
        const val CURR_TEXTURE_UNIT = 5
        const val DEFAULT_UNPACK_ALIGNMENT = 4
        const val NO_GENERATION = Long.MIN_VALUE
        const val MAX_FRAME_DT_SEC = 0.1f
        const val FLOW_CYCLE_SEC = 26.0
    }
}

/** Production suite: Basic procedural layer + Pro satellite layer with its own procedural fallback. */
object DefaultCloudLayerSuiteFactory : CloudLayerSuiteFactory {
    override fun invoke(context: Context, cloudStateSource: CloudStateSource): CloudLayerSuite =
        CloudLayerSuite(
            procedural = ProceduralCloudLayer(context),
            satellite = SatelliteCloudLayer(context, cloudStateSource, ProceduralCloudLayer(context)),
        )
}
