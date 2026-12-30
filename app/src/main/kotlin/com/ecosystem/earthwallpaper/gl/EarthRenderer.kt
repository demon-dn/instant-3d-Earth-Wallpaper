package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import android.opengl.Matrix
import com.ecosystem.earthwallpaper.clouds.CloudStateSource
import com.ecosystem.earthwallpaper.clouds.LightningSystem
import com.ecosystem.earthwallpaper.clouds.NoOpCloudStateSource
import com.ecosystem.earthwallpaper.model.CameraParallaxState
import com.ecosystem.earthwallpaper.model.CelestialFrameState
import com.ecosystem.earthwallpaper.model.GlTextureBundle
import com.ecosystem.earthwallpaper.model.SolarState
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class EarthRenderer(
    context: Context,
    private val loadTextureBundle: (Context, Int) -> GlTextureBundle,
    private val deleteTextureBundle: (GlTextureBundle) -> Unit,
    private val cloudStateSource: CloudStateSource = NoOpCloudStateSource,
    private val cloudLayerSuiteFactory: CloudLayerSuiteFactory = NoOpCloudLayerSuiteFactory,
    private val skyBackdrop: SkyBackgroundBackdrop? = null,
    private val orbitalOverlayLayer: OrbitalOverlayLayer? = null,
    private val lightningSimulation: LightningSimulation = LightningSystem(),
) : SceneRenderer {

    private val appContext: Context = context.applicationContext
    private val lightningRenderer = LightningRenderer(appContext)

    private var sphereMesh: SphereMesh? = null
    private var earthProgram: ShaderProgram? = null
    private var atmosphereProgram: ShaderProgram? = null
    private var textureBundle: GlTextureBundle? = null
    private var cloudSuite: CloudLayerSuite? = null
    private var satelliteMayHoldVram: Boolean = false
    private var skyBackdropActive: Boolean = false

    private var initialized: Boolean = false
    private var lastRequestedMipSkip: Int = -1
    private var viewportWidth: Int = 0
    private var viewportHeight: Int = 0

    private val poseState = EarthCompositeGeometry.SmoothedPoseState()
    private var lastFrameNanos: Long = 0L

    // Pre-allocated matrices to avoid per-frame GC allocations at 60 FPS
    private val projectionMatrix = FloatArray(16)
    private val earthProjectionMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val skyViewMatrix = FloatArray(16)
    private val viewProjMatrix = FloatArray(16)
    private val cameraPos = FloatArray(3)
    private val skyCameraPos = FloatArray(3)
    private val earthModelMatrix = FloatArray(16)
    private val earthMvpMatrix = FloatArray(16)
    private val cloudsModelMatrix = FloatArray(16)
    private val cloudsMvpMatrix = FloatArray(16)
    private val atmosphereModelMatrix = FloatArray(16)
    private val atmosphereMvpMatrix = FloatArray(16)

    override fun onSurfaceChanged(width: Int, height: Int) {
        if (width <= 0 || height <= 0) {
            viewportWidth = 0
            viewportHeight = 0
            return
        }
        viewportWidth = width
        viewportHeight = height
        updateProjectionMatrix(width, height)
        skyBackdrop?.onSurfaceChanged(width, height)
        orbitalOverlayLayer?.onSurfaceChanged(width, height)
    }

    fun ensureResourcesLoaded(requestedMipSkip: Int) {
        if (!initialized) {
            earthProgram = ShaderProgram.fromAssets(
                context = appContext,
                vertexAssetPath = "shaders/earth.vert",
                fragmentAssetPath = "shaders/earth.frag",
            )
            atmosphereProgram = ShaderProgram.fromAssets(
                context = appContext,
                vertexAssetPath = "shaders/atmosphere.vert",
                fragmentAssetPath = "shaders/atmosphere.frag",
            )

            sphereMesh = SphereMesh().also { it.upload() }
            textureBundle = loadTextureBundle(appContext, requestedMipSkip)
            lastRequestedMipSkip = requestedMipSkip
            initialized = true
        } else if (requestedMipSkip != lastRequestedMipSkip || textureBundle == null) {
            // Release old textures before uploading new mip tier to avoid 2x VRAM peak under One UI LMK
            textureBundle?.let { oldBundle ->
                runCatching { deleteTextureBundle(oldBundle) }
            }
            textureBundle = loadTextureBundle(appContext, requestedMipSkip)
            lastRequestedMipSkip = requestedMipSkip
        }
    }

    /**
     * Backward-compatible draw entry point for Rev 0001 callers prior to Stage 6 wiring.
     */
    fun drawFrame(
        config: WallpaperConfig,
        solar: SolarState,
        parallax: CameraParallaxState,
        isLockScreen: Boolean,
        elapsedTimeSec: Float = 0.0f,
    ) {
        drawFrame(
            WallpaperFrameContext(
                config = config,
                solar = solar,
                parallax = parallax,
                celestial = CelestialFrameState.EMPTY,
                isLockScreen = isLockScreen,
                elapsedTimeSec = elapsedTimeSec,
            ),
        )
    }

    override fun drawFrame(frame: WallpaperFrameContext) {
        if (viewportWidth <= 0 || viewportHeight <= 0) return

        // Pure #000000 OLED clear; stars are added only where the Earth leaves open space.
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES30.glDepthMask(true)
        GLES30.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val config = frame.config
        poseState.update(
            targetScale = config.effectiveEarthScalePercent() / 100f,
            targetOffsetX = config.earthOffsetX,
            targetOffsetY = config.earthOffsetY,
            dtSec = consumeFrameDtSec(),
        )

        val parallax = frame.parallax
        val safeZoom = parallax.zoomFactor.takeIf { it.isFinite() && it > 0.1f } ?: 1.0f
        val lockScale = if (frame.isLockScreen) LOCK_SCREEN_SCALE else 1.0f
        val cameraDistance = EarthCompositeGeometry.computeCameraDistance(
            scale = poseState.currentScale,
            safeZoom = safeZoom,
            lockScale = lockScale,
        )
        val lockOffsetY = computeLockScreenOffsetY(
            isLockScreen = frame.isLockScreen,
            width = viewportWidth,
            height = viewportHeight,
        )

        setOrbitLookAt(
            outView = viewMatrix,
            outCameraPos = cameraPos,
            distance = cameraDistance,
            pitchDeg = computeObserverCameraPitchDeg(frame),
            orbitLonDeg = computeCameraOrbitLonDeg(parallax),
            lockOffsetY = lockOffsetY,
        )

        val shiftNdcX = EarthCompositeGeometry.offsetToNdcShift(poseState.currentOffsetX)
        val shiftNdcY = EarthCompositeGeometry.offsetToNdcShift(poseState.currentOffsetY)
        EarthCompositeGeometry.applyFrustumShift(projectionMatrix, earthProjectionMatrix, shiftNdcX, shiftNdcY)
        Matrix.multiplyMM(viewProjMatrix, 0, earthProjectionMatrix, 0, viewMatrix, 0)

        skyBackdrop?.let { backdrop ->
            // Earth center in view space = translation column of the view matrix (exact with lock offset).
            val coversAllCorners = EarthCompositeGeometry.doesSphereCoverAllViewportCorners(
                centerX = viewMatrix[12],
                centerY = viewMatrix[13],
                centerZ = viewMatrix[14],
                invProjX = 1.0f / projectionMatrix[0],
                invProjY = 1.0f / projectionMatrix[5],
                shiftNdcX = shiftNdcX,
                shiftNdcY = shiftNdcY,
            )
            val renderStars = EarthCompositeGeometry.shouldRenderSkyBackground(
                cloudMode = effectiveCloudMode(config),
                effectiveScalePercent = poseState.currentScale * 100f,
                offsetX = poseState.currentOffsetX,
                offsetY = poseState.currentOffsetY,
                coversAllCorners = coversAllCorners,
            )
            if (renderStars) {
                setOrbitLookAt(
                    outView = skyViewMatrix,
                    outCameraPos = skyCameraPos,
                    distance = cameraDistance,
                    pitchDeg = EarthCompositeGeometry.computeSkyPitchDeg(frame),
                    orbitLonDeg = EarthCompositeGeometry.computeSkyOrbitLonDeg(parallax),
                    lockOffsetY = lockOffsetY,
                )
                // Unshifted base projection: stars stay put while the Earth moves (0.28x parallax).
                backdrop.drawBackground(frame, projectionMatrix, skyViewMatrix)
                skyBackdropActive = true
            } else if (skyBackdropActive) {
                backdrop.release(contextLost = false)
                skyBackdropActive = false
            }
        }

        drawEarthPasses(
            frame = frame,
            viewProjMatrix = viewProjMatrix,
            camX = cameraPos[0],
            camY = cameraPos[1],
            camZ = cameraPos[2],
        )
    }

    /**
     * Renders solid Earth (depth write ON), [afterOpaqueEarthPass] (e.g. the opaque Moon), the cloud
     * shell and the Rayleigh limb atmosphere (fading seamlessly to `#000000` black). Shared by
     * Mode 1 (`EARTH`) and Mode 3 (`EARTH_MOON_SPACE`).
     */
    fun drawEarthPasses(
        frame: WallpaperFrameContext,
        viewProjMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        afterOpaqueEarthPass: (() -> Unit)? = null,
    ) {
        ensureResourcesLoaded(frame.config.textureQuality.mipSkip)
        val bundle = textureBundle ?: return
        val mesh = sphereMesh ?: return
        val earthProg = earthProgram ?: return
        val atmoProg = atmosphereProgram ?: return

        val solar = frame.solar
        val (sunX, sunY, sunZ) = normalizeSunDir(solar)
        val earthYawDeg = Math.toDegrees(sanitizeFinite(solar.earthYawRad).toDouble()).toFloat()
        val cloudDriftRad = sanitizeFinite(solar.cloudDriftRad)

        Matrix.setIdentityM(earthModelMatrix, 0)
        Matrix.rotateM(earthModelMatrix, 0, earthYawDeg, 0.0f, 1.0f, 0.0f)
        Matrix.multiplyMM(earthMvpMatrix, 0, viewProjMatrix, 0, earthModelMatrix, 0)

        val cloudMode = effectiveCloudMode(frame.config)
        if (cloudMode != CloudMode.PRO_SATELLITE) releaseSatelliteLayerIfResident()
        val activeCloudLayer: CloudLayer? = when (cloudMode) {
            CloudMode.OFF -> null
            CloudMode.BASIC_PROCEDURAL -> requireCloudSuite().procedural
            CloudMode.PRO_SATELLITE -> {
                satelliteMayHoldVram = true
                requireCloudSuite().satellite
            }
        }

        // Strictly before Pass 1: satellite layers upload frames and bind GL_TEXTURE4/5 here.
        val shadowBinding = activeCloudLayer?.prepareShadowBinding(frame)
        val shaderMode = shadowBinding?.shaderMode ?: EarthCloudUniforms.SHADER_MODE_OFF
        val shadowsEnabled = frame.config.cloudShadowsEnabled && shaderMode != EarthCloudUniforms.SHADER_MODE_OFF

        if (activeCloudLayer != null && frame.config.cloudLightningEnabled) {
            lightningSimulation.update(
                frame = frame,
                cloudShaderMode = shaderMode,
                cloudCoverage = shadowBinding?.coverage ?: cloudCoverageOf(frame.config),
                cloudMorphTimeSec = shadowBinding?.morphTimeSec ?: 0f,
                cloudDriftRad = cloudDriftRad,
                cloudDynamicsEnabled = shadowBinding?.dynamicsEnabled == true,
                satelliteSnapshot = cloudStateSource.latestSnapshot(),
                earthModelMatrix = earthModelMatrix,
                sunX = sunX,
                sunY = sunY,
                sunZ = sunZ,
                camX = camX,
                camY = camY,
                camZ = camZ,
            )
        } else {
            lightningSimulation.reset()
        }
        val lightningFeed = lightningSimulation.gpuFeed

        // Rebind units 0..3 after prepareShadowBinding, which may have touched GL_TEXTURE0 for uploads.
        bindTextures(bundle)

        // Pass 1: Solid Earth surface (r = 1.0, depth test & write ON, GL_BACK culling)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glDisable(GLES30.GL_BLEND)

        earthProg.use()
        earthProg.setMat4("uMvpMatrix", earthMvpMatrix)
        earthProg.setMat4("uModelMatrix", earthModelMatrix)
        earthProg.setInt("uDayTex", 0)
        earthProg.setInt("uNightTex", 1)
        earthProg.setInt("uCloudsTex", 2)
        earthProg.setInt("uNormSpecTex", 3)
        earthProg.setVec3("uSunDir", sunX, sunY, sunZ)
        earthProg.setVec3("uCameraPos", camX, camY, camZ)
        earthProg.setFloat(EarthCloudUniforms.U_CLOUD_DRIFT_RAD, cloudDriftRad)
        earthProg.setInt(EarthCloudUniforms.U_CLOUD_SHADER_MODE, shaderMode)
        earthProg.setInt(EarthCloudUniforms.U_CLOUD_SHADOW_ENABLED, if (shadowsEnabled) 1 else 0)
        earthProg.setInt(
            EarthCloudUniforms.U_CLOUD_DYNAMICS_ENABLED,
            if (shadowBinding?.dynamicsEnabled == true) 1 else 0,
        )
        val lightningCount = lightningFeed.count.coerceIn(0, lightningFeed.maxLights)
        earthProg.setInt(EarthCloudUniforms.U_LIGHTNING_COUNT, lightningCount)
        if (lightningCount > 0) {
            earthProg.setVec4Array(
                EarthCloudUniforms.U_LIGHTNING_POS_RADIUS,
                lightningCount,
                lightningFeed.posRadiusVec4,
            )
            earthProg.setVec4Array(
                EarthCloudUniforms.U_LIGHTNING_INTENSITY,
                lightningCount,
                lightningFeed.intensityVec4,
            )
        }
        if (shadowBinding != null) {
            earthProg.setFloat(EarthCloudUniforms.U_CLOUD_COVERAGE, shadowBinding.coverage)
            earthProg.setFloat(EarthCloudUniforms.U_CLOUD_MORPH_TIME, shadowBinding.morphTimeSec)
            earthProg.setInt(EarthCloudUniforms.U_CLOUD_OCTAVES, shadowBinding.octaves)
            earthProg.setInt(EarthCloudUniforms.U_SAT_CLOUD_PREV_TEX, shadowBinding.texPrevUnit)
            earthProg.setInt(EarthCloudUniforms.U_SAT_CLOUD_CURR_TEX, shadowBinding.texCurrUnit)
            earthProg.setFloat(EarthCloudUniforms.U_CLOUD_CROSSFADE_ALPHA, shadowBinding.crossfadeAlpha)
            earthProg.setFloat(EarthCloudUniforms.U_CLOUD_FLOW_PHASE, shadowBinding.flowPhase)
        }
        mesh.draw()

        // Opaque attachments (Moon) must depth-test against the Earth before translucent shells.
        afterOpaqueEarthPass?.invoke()

        // Pass 2: Cloud shell (r = 1.012, alpha blend, depth write OFF) — skipped when CloudMode.OFF
        if (activeCloudLayer != null) {
            Matrix.scaleM(
                cloudsModelMatrix,
                0,
                earthModelMatrix,
                0,
                CLOUD_SHELL_RADIUS,
                CLOUD_SHELL_RADIUS,
                CLOUD_SHELL_RADIUS,
            )
            Matrix.multiplyMM(cloudsMvpMatrix, 0, viewProjMatrix, 0, cloudsModelMatrix, 0)

            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthMask(false)
            GLES30.glEnable(GLES30.GL_CULL_FACE)
            GLES30.glCullFace(GLES30.GL_BACK)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

            activeCloudLayer.setLightningFeed(lightningFeed)
            activeCloudLayer.drawCloudShell(
                frame = frame,
                mesh = mesh,
                cloudsModelMatrix = cloudsModelMatrix,
                cloudsMvpMatrix = cloudsMvpMatrix,
                sunX = sunX,
                sunY = sunY,
                sunZ = sunZ,
                camX = camX,
                camY = camY,
                camZ = camZ,
            )
        }

        // Pass 2.5: Discrete additive billboard lightning flashes (depth test ON, depth write OFF)
        if (activeCloudLayer != null &&
            frame.config.cloudLightningEnabled &&
            lightningSimulation.activeEventCount > 0
        ) {
            lightningRenderer.draw(
                viewProjMatrix = viewProjMatrix,
                camX = camX,
                camY = camY,
                camZ = camZ,
                simulation = lightningSimulation,
            )
        }

        // Pass 3: Outer Rayleigh/Fresnel atmosphere (r = 1.045, GL_FRONT culling, additive GL_ONE/GL_ONE)
        Matrix.scaleM(
            atmosphereModelMatrix,
            0,
            earthModelMatrix,
            0,
            ATMOSPHERE_SHELL_RADIUS,
            ATMOSPHERE_SHELL_RADIUS,
            ATMOSPHERE_SHELL_RADIUS,
        )
        Matrix.multiplyMM(atmosphereMvpMatrix, 0, viewProjMatrix, 0, atmosphereModelMatrix, 0)

        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_FRONT)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)

        atmoProg.use()
        atmoProg.setMat4("uMvpMatrix", atmosphereMvpMatrix)
        atmoProg.setMat4("uModelMatrix", atmosphereModelMatrix)
        atmoProg.setVec3("uSunDir", sunX, sunY, sunZ)
        atmoProg.setVec3("uCameraPos", camX, camY, camZ)
        mesh.draw()

        if (frame.config.isEarthOrbitActiveMode()) {
            orbitalOverlayLayer?.drawOnEarth(
                frame = frame,
                earthModelMatrix = earthModelMatrix,
                viewProjMatrix = viewProjMatrix,
                camX = camX,
                camY = camY,
                camZ = camZ,
                sunX = sunX,
                sunY = sunY,
                sunZ = sunZ,
            )
        }

        // Restore default GL pipeline state
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
    }

    /**
     * GL thread: evicts satellite `GL_R8` cloud textures as soon as Pro clouds are switched off,
     * even while the engine is paused behind `SettingsActivity`.
     */
    fun onConfigChangedOnGlThread(newConfig: WallpaperConfig) {
        val mode = effectiveCloudMode(newConfig)
        if (mode != CloudMode.PRO_SATELLITE) releaseSatelliteLayerIfResident()
        if (!newConfig.cloudLightningEnabled || mode == CloudMode.OFF) {
            lightningSimulation.reset()
        }
        orbitalOverlayLayer?.onConfigChangedOnGlThread(newConfig)
    }

    /** Frees the star backdrop VRAM (e.g. when Mode 3 draws its own sky). */
    fun releaseSkyBackdrop() {
        skyBackdrop?.release(contextLost = false)
        skyBackdropActive = false
    }

    /**
     * Frees the ~42 MB 4K Earth KTX texture bundle, cloud layer textures and the star backdrop
     * immediately when switching into `STARRY_SKY`, while preserving lightweight compiled shaders
     * and unit sphere geometry.
     */
    fun releaseTexturesOnly() {
        textureBundle?.let { bundle ->
            runCatching { deleteTextureBundle(bundle) }
        }
        textureBundle = null
        lastRequestedMipSkip = -1
        cloudSuite?.let { suite ->
            suite.procedural.release(contextLost = false)
            suite.satellite.release(contextLost = false)
        }
        satelliteMayHoldVram = false
        lightningSimulation.reset()
        orbitalOverlayLayer?.release(contextLost = false)
        releaseSkyBackdrop()
    }

    override fun release(contextLost: Boolean) {
        if (!contextLost) {
            textureBundle?.let { bundle ->
                runCatching { deleteTextureBundle(bundle) }
            }
        }
        textureBundle = null
        lastRequestedMipSkip = -1

        cloudSuite?.let { suite ->
            suite.procedural.release(contextLost)
            suite.satellite.release(contextLost)
        }
        cloudSuite = null
        satelliteMayHoldVram = false

        lightningRenderer.release(contextLost)
        lightningSimulation.reset()

        skyBackdrop?.release(contextLost)
        skyBackdropActive = false

        orbitalOverlayLayer?.release(contextLost)

        sphereMesh?.release(contextLost)
        sphereMesh = null

        earthProgram?.release(contextLost)
        earthProgram = null

        atmosphereProgram?.release(contextLost)
        atmosphereProgram = null

        poseState.reset()
        lastFrameNanos = 0L
        initialized = false
    }

    private fun requireCloudSuite(): CloudLayerSuite =
        cloudSuite ?: cloudLayerSuiteFactory(appContext, cloudStateSource).also { cloudSuite = it }

    private fun releaseSatelliteLayerIfResident() {
        if (!satelliteMayHoldVram) return
        cloudSuite?.satellite?.release(contextLost = false)
        satelliteMayHoldVram = false
    }

    private fun consumeFrameDtSec(): Float {
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0f else (now - lastFrameNanos) / 1_000_000_000f
        lastFrameNanos = now
        return dt
    }

    private fun bindTextures(bundle: GlTextureBundle) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bundle.dayTexId)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bundle.nightTexId)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bundle.cloudsTexId)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bundle.normSpecTexId)
    }

    private fun updateProjectionMatrix(width: Int, height: Int) {
        computeAdaptivePerspective(
            outProjection = projectionMatrix,
            width = width,
            height = height,
            minAxisFovDeg = BASE_MIN_AXIS_FOV_DEG,
            nearPlane = NEAR_PLANE,
            farPlane = FAR_PLANE,
        )
    }

    companion object {
        const val CLOUD_SHELL_RADIUS: Float = 1.012f
        const val ATMOSPHERE_SHELL_RADIUS: Float = 1.045f

        const val LOCK_SCREEN_SCALE: Float = 0.88f
        private const val LOCK_SCREEN_OFFSET_Y_PORTRAIT: Float = 0.22f
        private const val LOCK_SCREEN_OFFSET_Y_LANDSCAPE: Float = 0.10f

        private const val BASE_MIN_AXIS_FOV_DEG: Double = 44.0
        private const val NEAR_PLANE: Float = 0.2f
        private const val FAR_PLANE: Float = 20.0f

        fun computeObserverCameraPitchDeg(frame: WallpaperFrameContext): Float =
            EarthCompositeGeometry.computeObserverCameraPitchDeg(frame)

        fun computeCameraOrbitLonDeg(parallax: CameraParallaxState): Float =
            EarthCompositeGeometry.computeCameraOrbitLonDeg(parallax)

        /** Pro clouds never render without network consent (mirrors `WallpaperConfig.sanitized()`). */
        fun effectiveCloudMode(config: WallpaperConfig): CloudMode =
            if (config.cloudMode == CloudMode.PRO_SATELLITE && !config.proCloudNetworkConsentGranted) {
                CloudMode.BASIC_PROCEDURAL
            } else {
                config.cloudMode
            }

        /** Orbit camera around the Earth at the origin; writes the view matrix and camera position. */
        fun setOrbitLookAt(
            outView: FloatArray,
            outCameraPos: FloatArray,
            distance: Float,
            pitchDeg: Float,
            orbitLonDeg: Float,
            lockOffsetY: Float,
        ) {
            val pitchRad = Math.toRadians(pitchDeg.toDouble())
            val orbitLonRad = Math.toRadians(orbitLonDeg.toDouble())
            val cosPitch = cos(pitchRad)
            val camX = (distance * cosPitch * sin(orbitLonRad)).toFloat()
            val camY = (distance * sin(pitchRad)).toFloat() + lockOffsetY
            val camZ = (distance * cosPitch * cos(orbitLonRad)).toFloat()
            outCameraPos[0] = camX
            outCameraPos[1] = camY
            outCameraPos[2] = camZ
            Matrix.setLookAtM(outView, 0, camX, camY, camZ, 0.0f, lockOffsetY, 0.0f, 0.0f, 1.0f, 0.0f)
        }

        fun computeLockScreenOffsetY(isLockScreen: Boolean, width: Int, height: Int): Float =
            if (!isLockScreen) {
                0.0f
            } else if (height >= width) {
                LOCK_SCREEN_OFFSET_Y_PORTRAIT
            } else {
                LOCK_SCREEN_OFFSET_Y_LANDSCAPE
            }

        fun normalizeSunDir(solar: SolarState): Triple<Float, Float, Float> {
            val rawSx = sanitizeFinite(solar.sunDirX, default = 0.0f)
            val rawSy = sanitizeFinite(solar.sunDirY, default = 0.0f)
            val rawSz = sanitizeFinite(solar.sunDirZ, default = 1.0f)
            val sunLen = sqrt(rawSx * rawSx + rawSy * rawSy + rawSz * rawSz)
            return if (sunLen > 1e-4f) {
                Triple(rawSx / sunLen, rawSy / sunLen, rawSz / sunLen)
            } else {
                Triple(0.0f, 0.0f, 1.0f)
            }
        }

        fun computeAdaptivePerspective(
            outProjection: FloatArray,
            width: Int,
            height: Int,
            minAxisFovDeg: Double,
            nearPlane: Float,
            farPlane: Float,
        ) {
            val aspect = width.toFloat() / height.coerceAtLeast(1).toFloat()
            val minHalfFovTan = tan(Math.toRadians(minAxisFovDeg * 0.5))
            val fovyRad = if (aspect >= 1.0f) {
                Math.toRadians(minAxisFovDeg)
            } else {
                2.0 * atan(minHalfFovTan / aspect.coerceAtLeast(0.25f).toDouble())
            }
            val fovyDeg = Math.toDegrees(fovyRad).toFloat().coerceIn(16.0f, 118.0f)
            val f = 1.0f / tan(fovyDeg.toDouble() * (Math.PI / 360.0)).toFloat()
            val rangeReciprocal = 1.0f / (nearPlane - farPlane)
            outProjection[0] = f / aspect
            outProjection[1] = 0.0f
            outProjection[2] = 0.0f
            outProjection[3] = 0.0f
            outProjection[4] = 0.0f
            outProjection[5] = f
            outProjection[6] = 0.0f
            outProjection[7] = 0.0f
            outProjection[8] = 0.0f
            outProjection[9] = 0.0f
            outProjection[10] = (farPlane + nearPlane) * rangeReciprocal
            outProjection[11] = -1.0f
            outProjection[12] = 0.0f
            outProjection[13] = 0.0f
            outProjection[14] = 2.0f * farPlane * nearPlane * rangeReciprocal
            outProjection[15] = 0.0f
        }

        private fun sanitizeFinite(value: Float, default: Float = 0.0f): Float =
            if (value.isFinite()) value else default
    }
}
