package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import android.opengl.Matrix
import android.util.Log
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.CameraAnchor
import com.ecosystem.earthwallpaper.settings.SyncMode
import com.ecosystem.earthwallpaper.settings.WowLabelMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mode 4 (`MARS`) 3D renderer:
 * - Uses strictly `config.mars*` pose/highlight/moon/sky settings (completely isolated from Earth).
 * - Zero cloud passes; pure `#000000` OLED clear; optional Phase 2 star backdrop (0.28x parallax)
 *   culled and released whenever Mars covers all 4 viewport corners.
 * - `SphereMesh(stacks = 80, slices = 160)` with MOLA vertex displacement (`textureLod(..., 2.0)`).
 * - Olympus Mons highlight (12x tangent normal boost, warm dust rim light, localized RU/EN label).
 * - Hosts [MarsMoonsRenderer] (1.25x foreground parallax) and optional [roverOverlayLayer].
 */
class MarsRenderer(
    context: Context,
    private val loadSingleKtxTexture: (Context, String, Int, Int) -> Int = KtxTextureLoader::loadTexture,
    private val skyBackdrop: SkyBackgroundBackdrop? = null,
    private val roverOverlayLayer: MarsOverlayLayer? = null,
) : SceneRenderer {

    private val appContext: Context = context.applicationContext
    private val moonsRenderer = MarsMoonsRenderer(appContext)
    private val olympusAtlas = GlLabelAtlas()

    private var sphereMesh: SphereMesh? = null
    private var marsProgram: ShaderProgram? = null
    private var labelProgram: ShaderProgram? = null
    private var marsTextures: GlMarsTextureBundle? = null
    private var labelQuadVao: Int = 0
    private var labelQuadVbo: Int = 0

    private var skyBackdropActive: Boolean = false
    private var initialized: Boolean = false
    private var lastRequestedMipSkip: Int = -1
    private var viewportWidth: Int = 0
    private var viewportHeight: Int = 0
    private var lastFrameNanos: Long = 0L

    private val poseState = EarthCompositeGeometry.SmoothedPoseState()

    // Pre-allocated matrices & scratch vectors to avoid per-frame GC allocations.
    private val projectionMatrix = FloatArray(16)
    private val marsProjectionMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val skyViewMatrix = FloatArray(16)
    private val moonViewMatrix = FloatArray(16)
    private val viewProjMatrix = FloatArray(16)
    private val moonViewProjMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val cameraPos = FloatArray(3)
    private val skyCameraPos = FloatArray(3)
    private val moonCameraPos = FloatArray(3)
    private val olympusLocalUnit = MarsCoordinates.planetocentricToUnitSphere(OLYMPUS_LAT_DEG, OLYMPUS_LON_EAST_DEG)
    private val olympusWorldPos = FloatArray(4)
    private val olympusWorldNormal = FloatArray(4)
    private val olympusClip = FloatArray(4)
    private val olympusAnchor = FloatArray(4)
    private val density: Float = appContext.resources.displayMetrics.density.coerceAtLeast(1.0f)

    override fun onSurfaceChanged(width: Int, height: Int) {
        if (width <= 0 || height <= 0) {
            viewportWidth = 0
            viewportHeight = 0
            return
        }
        viewportWidth = width
        viewportHeight = height
        EarthRenderer.computeAdaptivePerspective(
            outProjection = projectionMatrix,
            width = width,
            height = height,
            minAxisFovDeg = BASE_MIN_AXIS_FOV_DEG,
            nearPlane = NEAR_PLANE,
            farPlane = FAR_PLANE,
        )
        skyBackdrop?.onSurfaceChanged(width, height)
        roverOverlayLayer?.onSurfaceChanged(width, height)
    }

    override fun drawFrame(frame: WallpaperFrameContext) {
        if (viewportWidth <= 0 || viewportHeight <= 0) return

        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES30.glDepthMask(true)
        GLES30.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val config = frame.config
        poseState.update(
            targetScale = config.marsScalePercent / 100f,
            targetOffsetX = config.marsOffsetX,
            targetOffsetY = config.marsOffsetY,
            dtSec = consumeFrameDtSec(),
        )

        val parallax = frame.parallax
        val safeZoom = parallax.zoomFactor.takeIf { it.isFinite() && it > 0.1f } ?: 1.0f
        val lockScale = if (frame.isLockScreen) EarthRenderer.LOCK_SCREEN_SCALE else 1.0f
        val cameraDistance = EarthCompositeGeometry.computeCameraDistance(
            scale = poseState.currentScale,
            safeZoom = safeZoom,
            lockScale = lockScale,
        )
        val lockOffsetY = EarthRenderer.computeLockScreenOffsetY(
            isLockScreen = frame.isLockScreen,
            width = viewportWidth,
            height = viewportHeight,
        )

        val basePitchDeg = computeMarsCameraPitchDeg(frame, factor = MarsMoonsGeometry.MARS_PARALLAX_FACTOR)
        val baseOrbitLonDeg = EarthCompositeGeometry.computeCameraOrbitLonDeg(
            parallax,
            factor = MarsMoonsGeometry.MARS_PARALLAX_FACTOR,
        )

        EarthRenderer.setOrbitLookAt(
            outView = viewMatrix,
            outCameraPos = cameraPos,
            distance = cameraDistance,
            pitchDeg = basePitchDeg,
            orbitLonDeg = baseOrbitLonDeg,
            lockOffsetY = lockOffsetY,
        )

        val shiftNdcX = EarthCompositeGeometry.offsetToNdcShift(poseState.currentOffsetX)
        val shiftNdcY = EarthCompositeGeometry.offsetToNdcShift(poseState.currentOffsetY)
        EarthCompositeGeometry.applyFrustumShift(projectionMatrix, marsProjectionMatrix, shiftNdcX, shiftNdcY)
        Matrix.multiplyMM(viewProjMatrix, 0, marsProjectionMatrix, 0, viewMatrix, 0)

        val invProjX = 1.0f / projectionMatrix[0]
        val invProjY = 1.0f / projectionMatrix[5]

        // 1. Optional Phase 2 starfield background (0.28x parallax), strictly isolated via toMarsSkyProjectedConfig()
        skyBackdrop?.let { backdrop ->
            val coversAllCorners = EarthCompositeGeometry.doesSphereCoverAllViewportCorners(
                centerX = viewMatrix[12],
                centerY = viewMatrix[13],
                centerZ = viewMatrix[14],
                invProjX = invProjX,
                invProjY = invProjY,
                shiftNdcX = shiftNdcX,
                shiftNdcY = shiftNdcY,
            )
            if (!coversAllCorners) {
                val skyPitch = computeMarsCameraPitchDeg(frame, factor = MarsMoonsGeometry.STAR_PARALLAX_FACTOR)
                val skyLon = EarthCompositeGeometry.computeCameraOrbitLonDeg(
                    parallax,
                    factor = MarsMoonsGeometry.STAR_PARALLAX_FACTOR,
                )
                EarthRenderer.setOrbitLookAt(
                    outView = skyViewMatrix,
                    outCameraPos = skyCameraPos,
                    distance = cameraDistance,
                    pitchDeg = skyPitch,
                    orbitLonDeg = skyLon,
                    lockOffsetY = lockOffsetY,
                )
                val marsProjectedFrame = frame.copy(
                    config = frame.config.toMarsSkyProjectedConfig(),
                    celestial = if (frame.celestial.areocentricPlanets.isNotEmpty()) {
                        frame.celestial.copy(planets = frame.celestial.areocentricPlanets)
                    } else {
                        frame.celestial
                    },
                )
                backdrop.drawBackground(marsProjectedFrame, projectionMatrix, skyViewMatrix)
                skyBackdropActive = true
            } else if (skyBackdropActive) {
                backdrop.release(contextLost = false)
                skyBackdropActive = false
            }
        }

        // 2. Opaque Mars globe (r = 1.0 + MOLA displacement)
        ensureResourcesLoaded(config.textureQuality.mipSkip)
        val mesh = sphereMesh ?: return
        val prog = marsProgram ?: return
        val textures = marsTextures

        val marsState = frame.celestial.marsState
        val (sunX, sunY, sunZ) = normalizeVec3(
            marsState.sunDirX,
            marsState.sunDirY,
            marsState.sunDirZ,
            0.85f,
            0.25f,
            0.46f,
        )
        val marsYawDeg = Math.toDegrees(sanitizeFinite(marsState.marsRotationRad).toDouble()).toFloat()

        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.rotateM(modelMatrix, 0, marsYawDeg, 0.0f, 1.0f, 0.0f)
        Matrix.multiplyMM(mvpMatrix, 0, viewProjMatrix, 0, modelMatrix, 0)

        if (textures != null) {
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthFunc(GLES30.GL_LEQUAL)
            GLES30.glDepthMask(true)
            GLES30.glEnable(GLES30.GL_CULL_FACE)
            GLES30.glCullFace(GLES30.GL_BACK)
            GLES30.glDisable(GLES30.GL_BLEND)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures.albedoTexId)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures.normDispTexId)

            val olympusActive = if (config.marsOlympusHighlightEnabled) 1 else 0
            prog.use()
            prog.setMat4("uMvpMatrix", mvpMatrix)
            prog.setMat4("uModelMatrix", modelMatrix)
            prog.setInt("uAlbedoTex", 0)
            prog.setInt("uNormDispTex", 1)
            prog.setVec3("uSunDir", sunX, sunY, sunZ)
            prog.setVec3("uCameraPos", cameraPos[0], cameraPos[1], cameraPos[2])
            prog.setFloat("uBaseDispScale", BASE_DISP_SCALE)
            prog.setFloat("uOlympusDispBoost", if (olympusActive == 1) OLYMPUS_DISP_BOOST else 0.0f)
            prog.setInt("uOlympusHighlight", olympusActive)
            mesh.draw()
        }

        // 3. Phobos & Deimos with foreground 1.25x parallax (or release immediately when disabled)
        if (config.marsMoonsEnabled) {
            val moonPitch = computeMarsCameraPitchDeg(frame, factor = MarsMoonsGeometry.MOON_PARALLAX_FACTOR)
            val moonLon = EarthCompositeGeometry.computeCameraOrbitLonDeg(
                parallax,
                factor = MarsMoonsGeometry.MOON_PARALLAX_FACTOR,
            )
            EarthRenderer.setOrbitLookAt(
                outView = moonViewMatrix,
                outCameraPos = moonCameraPos,
                distance = cameraDistance,
                pitchDeg = moonPitch,
                orbitLonDeg = moonLon,
                lockOffsetY = lockOffsetY,
            )
            Matrix.multiplyMM(moonViewProjMatrix, 0, marsProjectionMatrix, 0, moonViewMatrix, 0)
            moonsRenderer.draw(
                frame = frame,
                moonViewMatrix = moonViewMatrix,
                moonProjMatrix = marsProjectionMatrix,
                moonViewProjMatrix = moonViewProjMatrix,
                camX = moonCameraPos[0],
                camY = moonCameraPos[1],
                camZ = moonCameraPos[2],
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                tanHalfFovY = invProjY,
                marsCenterX = 0f,
                marsCenterY = 0f,
                marsCenterZ = 0f,
            )
        } else {
            moonsRenderer.release(contextLost = false)
        }

        // 4. Optional Rover overlay layer (Stage 4)
        roverOverlayLayer?.drawOnMars(
            frame = frame,
            modelMatrix = modelMatrix,
            viewMatrix = viewMatrix,
            projMatrix = marsProjectionMatrix,
            viewProjMatrix = viewProjMatrix,
            camX = cameraPos[0],
            camY = cameraPos[1],
            camZ = cameraPos[2],
            marsCenterX = 0f,
            marsCenterY = 0f,
            marsCenterZ = 0f,
        )

        // 5. Localized Olympus Mons label when highlight is enabled and facing camera
        if (config.marsOlympusHighlightEnabled) {
            drawOlympusLabel(frame)
        }
    }

    private fun drawOlympusLabel(frame: WallpaperFrameContext) {
        val prog = labelProgram ?: return
        if (labelQuadVao == 0) return

        // Transform Olympus Mons unit sphere point by Mars model matrix.
        olympusWorldNormal[0] = olympusLocalUnit[0]
        olympusWorldNormal[1] = olympusLocalUnit[1]
        olympusWorldNormal[2] = olympusLocalUnit[2]
        olympusWorldNormal[3] = 0.0f
        Matrix.multiplyMV(olympusWorldNormal, 0, modelMatrix, 0, olympusWorldNormal, 0)

        olympusWorldPos[0] = olympusLocalUnit[0] * OLYMPUS_LABEL_RADIUS
        olympusWorldPos[1] = olympusLocalUnit[1] * OLYMPUS_LABEL_RADIUS
        olympusWorldPos[2] = olympusLocalUnit[2] * OLYMPUS_LABEL_RADIUS
        olympusWorldPos[3] = 1.0f
        Matrix.multiplyMV(olympusWorldPos, 0, modelMatrix, 0, olympusWorldPos, 0)

        val vx = cameraPos[0] - olympusWorldPos[0]
        val vy = cameraPos[1] - olympusWorldPos[1]
        val vz = cameraPos[2] - olympusWorldPos[2]
        val vLen = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1e-5f)
        val nDotV = (olympusWorldNormal[0] * vx + olympusWorldNormal[1] * vy + olympusWorldNormal[2] * vz) / vLen
        if (nDotV <= OLYMPUS_VISIBLE_DOT_MIN) return

        val viewFade = ((nDotV - OLYMPUS_VISIBLE_DOT_MIN) / 0.30f).coerceIn(0f, 1f)
        val modeAlpha = when (frame.config.marsWowLabelMode) {
            WowLabelMode.ALWAYS -> 1.0f
            WowLabelMode.ON_AIM -> ((nDotV - 0.35f) / 0.35f).coerceIn(0.25f, 1.0f)
            WowLabelMode.TIMED_PULSE -> {
                val pulse = 0.5f + 0.5f * sin(sanitizeFinite(frame.elapsedTimeSec).toDouble() * 0.6).toFloat()
                0.35f + 0.65f * pulse
            }
        }
        val alpha = (viewFade * modeAlpha * OLYMPUS_LABEL_MAX_ALPHA).coerceIn(0f, OLYMPUS_LABEL_MAX_ALPHA)
        if (alpha < 0.02f) return

        val atlasTexId = olympusAtlas.ensureEntries(OLYMPUS_LABEL_ENTRIES)
        if (atlasTexId == 0) return
        val region = olympusAtlas.regionFor(OLYMPUS_LABEL_ID) ?: return

        // Project to NDC and shift capsule off the caldera shield (right-up, flip left near edge).
        for (i in 0..3) {
            olympusClip[i] = viewProjMatrix[i] * olympusWorldPos[0] + viewProjMatrix[4 + i] * olympusWorldPos[1] +
                viewProjMatrix[8 + i] * olympusWorldPos[2] + viewProjMatrix[12 + i]
        }
        if (olympusClip[3] <= 0.001f) return
        computeOlympusLabelAnchorNdc(
            ndcX = olympusClip[0] / olympusClip[3],
            ndcY = olympusClip[1] / olympusClip[3],
            aspectWidthToHeight = region.aspectWidthToHeight,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            density = density,
            out = olympusAnchor,
        )
        val halfW = olympusAnchor[2]
        val halfH = olympusAnchor[3]

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTexId)

        prog.use()
        prog.setInt("uAtlasTex", 0)
        prog.setMat4("uSkyViewProjMatrix", IDENTITY_MATRIX)
        prog.setVec3("uAnchorEq", olympusAnchor[0], olympusAnchor[1], 0.0f)
        prog.setVec2("uHalfSizeNdc", halfW, halfH)
        val locUvRect = prog.uniformLocation("uUvRect")
        if (locUvRect >= 0) {
            GLES30.glUniform4f(locUvRect, region.u0, region.v0, region.u1, region.v1)
        }
        prog.setFloat("uAlpha", alpha)

        GLES30.glBindVertexArray(labelQuadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)

        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    private fun ensureResourcesLoaded(requestedMipSkip: Int) {
        if (!initialized) {
            marsProgram = ShaderProgram.fromAssets(
                context = appContext,
                vertexAssetPath = "shaders/mars.vert",
                fragmentAssetPath = "shaders/mars.frag",
            )
            labelProgram = ShaderProgram.fromAssets(
                context = appContext,
                vertexAssetPath = "shaders/gl_label.vert",
                fragmentAssetPath = "shaders/gl_label.frag",
            )
            sphereMesh = SphereMesh(stacks = MARS_STACKS, slices = MARS_SLICES).also { it.upload() }
            initLabelQuad()
            marsTextures = loadMarsTexturesSafe(requestedMipSkip)
            lastRequestedMipSkip = requestedMipSkip
            initialized = true
        } else if (requestedMipSkip != lastRequestedMipSkip || marsTextures == null) {
            // Strictly delete old Mars textures BEFORE loading new mip tier to avoid 2x VRAM spikes.
            deleteMarsTextures()
            marsTextures = loadMarsTexturesSafe(requestedMipSkip)
            lastRequestedMipSkip = requestedMipSkip
        }
    }

    private fun initLabelQuad() {
        val quadVerts = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val quadBuf = ByteBuffer.allocateDirect(quadVerts.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(quadVerts); position(0) }
        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        labelQuadVao = vaos[0]
        labelQuadVbo = vbos[0]
        GLES30.glBindVertexArray(labelQuadVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, labelQuadVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quadVerts.size * 4, quadBuf, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun loadMarsTexturesSafe(mipSkip: Int): GlMarsTextureBundle? =
        runCatching {
            val albedoId = loadSingleKtxTexture(appContext, ASSET_MARS_ALBEDO, 0, mipSkip)
            val normDispId = loadSingleKtxTexture(appContext, ASSET_MARS_NORM_DISP, 1, mipSkip)
            GlMarsTextureBundle(
                albedoTexId = albedoId,
                normDispTexId = normDispId,
                loadedMipSkip = mipSkip,
            )
        }.onFailure { t ->
            Log.w(TAG, "Mars KTX textures unavailable (mipSkip=$mipSkip)", t)
        }.getOrNull()

    private fun deleteMarsTextures() {
        val bundle = marsTextures ?: return
        val ids = intArrayOf(bundle.albedoTexId, bundle.normDispTexId).filter { it > 0 }.toIntArray()
        if (ids.isNotEmpty()) {
            GLES30.glDeleteTextures(ids.size, ids, 0)
        }
        marsTextures = null
    }

    override fun release(contextLost: Boolean) {
        if (!contextLost) {
            deleteMarsTextures()
            if (labelQuadVao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(labelQuadVao), 0)
            if (labelQuadVbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(labelQuadVbo), 0)
        }
        marsTextures = null
        lastRequestedMipSkip = -1
        labelQuadVao = 0
        labelQuadVbo = 0

        moonsRenderer.release(contextLost)
        roverOverlayLayer?.release(contextLost)
        olympusAtlas.release(contextLost)

        skyBackdrop?.release(contextLost)
        skyBackdropActive = false

        sphereMesh?.release(contextLost)
        sphereMesh = null

        marsProgram?.release(contextLost)
        marsProgram = null
        labelProgram?.release(contextLost)
        labelProgram = null

        poseState.reset()
        lastFrameNanos = 0L
        initialized = false
    }

    private fun consumeFrameDtSec(): Float {
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0f else (now - lastFrameNanos) / 1_000_000_000f
        lastFrameNanos = now
        return dt
    }

    private fun computeMarsCameraPitchDeg(frame: WallpaperFrameContext, factor: Float): Float {
        val baseLat = if (
            frame.config.marsSyncMode == SyncMode.REAL_TIME_UTC &&
            frame.config.marsCameraAnchor == CameraAnchor.TERMINATOR_VIEW
        ) {
            16.0f
        } else {
            12.0f
        }
        val pitchOffset = sanitizeFinite(frame.parallax.pitchDeg).coerceIn(-25f, 25f)
        return (baseLat + pitchOffset * factor).coerceIn(-82f, 82f)
    }

    private fun normalizeVec3(x: Float, y: Float, z: Float, fx: Float, fy: Float, fz: Float): Triple<Float, Float, Float> {
        val sx = sanitizeFinite(x, fx)
        val sy = sanitizeFinite(y, fy)
        val sz = sanitizeFinite(z, fz)
        val len = sqrt(sx * sx + sy * sy + sz * sz)
        return if (len > 1e-4f) Triple(sx / len, sy / len, sz / len) else Triple(fx, fy, fz)
    }

    private fun sanitizeFinite(value: Float, default: Float = 0f): Float =
        if (value.isFinite()) value else default

    companion object {
        private const val TAG = "EarthWallpaper"

        const val ASSET_MARS_ALBEDO: String = "textures/mars_albedo.ktx"
        const val ASSET_MARS_NORM_DISP: String = "textures/mars_norm_disp.ktx"

        const val MARS_STACKS: Int = 80
        const val MARS_SLICES: Int = 160

        const val BASE_DISP_SCALE: Float = 0.014f
        const val OLYMPUS_DISP_BOOST: Float = 0.022f

        const val OLYMPUS_LAT_DEG: Float = 18.65f
        const val OLYMPUS_LON_EAST_DEG: Float = 226.2f
        const val OLYMPUS_LABEL_RADIUS: Float = 1.028f
        const val OLYMPUS_VISIBLE_DOT_MIN: Float = 0.22f

        private const val BASE_MIN_AXIS_FOV_DEG: Double = 44.0
        const val OLYMPUS_LABEL_MAX_ALPHA: Float = 0.52f
        private const val OLYMPUS_LABEL_SAFE_EDGE_NDC: Float = 0.92f
        private val IDENTITY_MATRIX = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )

        /**
         * Pure NDC placement of the Olympus Mons capsule: shifted right-up of the caldera shield,
         * flipped left-up when the right edge would cross [OLYMPUS_LABEL_SAFE_EDGE_NDC].
         * Writes [anchorX, anchorY, halfW, halfH] into [out].
         */
        fun computeOlympusLabelAnchorNdc(
            ndcX: Float,
            ndcY: Float,
            aspectWidthToHeight: Float,
            viewportWidth: Int,
            viewportHeight: Int,
            density: Float,
            out: FloatArray = FloatArray(4),
        ): FloatArray {
            val vw = viewportWidth.coerceAtLeast(1).toFloat()
            val vh = viewportHeight.coerceAtLeast(1).toFloat()
            val halfH = (24.0f / vh).coerceIn(0.022f, 0.054f)
            val halfW = halfH * aspectWidthToHeight * (vh / vw)
            val clearanceX = (32.0f * density / vw) * 2.0f
            val clearanceY = (10.0f * density / vh) * 2.0f
            var anchorX = ndcX + clearanceX + halfW
            if (anchorX + halfW > OLYMPUS_LABEL_SAFE_EDGE_NDC) anchorX = ndcX - clearanceX - halfW
            out[0] = anchorX
            out[1] = (ndcY + clearanceY + halfH * 0.35f).coerceIn(-0.90f, 0.90f)
            out[2] = halfW
            out[3] = halfH
            return out
        }
        private const val NEAR_PLANE: Float = 0.2f
        private const val FAR_PLANE: Float = 24.0f

        private const val OLYMPUS_LABEL_ID = "olympus_mons"
        private val OLYMPUS_LABEL_ENTRIES = listOf(
            GlLabelEntry(
                id = OLYMPUS_LABEL_ID,
                titleRu = "Вулкан Олимп",
                titleEn = "Olympus Mons",
                dotR = 0.80f,
                dotG = 0.58f,
                dotB = 0.44f,
            ),
        )
    }
}
