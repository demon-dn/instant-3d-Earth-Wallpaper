package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import android.opengl.Matrix
import com.ecosystem.earthwallpaper.model.EmptyStarCatalogProvider
import com.ecosystem.earthwallpaper.model.GlTextureBundle
import com.ecosystem.earthwallpaper.model.StarCatalogProvider
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.MoonOrbitScale
import kotlin.math.abs

/**
 * Mode 3 (`WallpaperMode.EARTH_MOON_SPACE`) composite renderer:
 * 1. Pure `#000000` OLED clear,
 * 2. J2000 equatorial `StarfieldRenderer` (`SkyRenderSpace.EQUATORIAL_BACKGROUND`, `glDepthMask(false)`)
 *    with the unshifted base projection and `0.28x` parallax,
 * 3. 3D `EarthRenderer.drawEarthPasses(...)` with smooth scale and asymmetric frustum shift; the
 *    tidally-locked 3D `MoonRenderer` is drawn right after the opaque Earth pass (before clouds and
 *    the Rayleigh halo) when `config.moonEnabled`, otherwise its VRAM is released.
 */
class CompositeEarthMoonRenderer(
    context: Context,
    loadTextureBundle: (Context, Int) -> GlTextureBundle,
    deleteTextureBundle: (GlTextureBundle) -> Unit,
    loadSingleKtxTexture: (Context, String, Int, Int) -> Int,
    starCatalogProvider: StarCatalogProvider = EmptyStarCatalogProvider,
    sharedEarthRenderer: EarthRenderer? = null,
) : SceneRenderer {

    private val ownsEarthRenderer: Boolean = sharedEarthRenderer == null
    private val earthRenderer: EarthRenderer = sharedEarthRenderer ?: EarthRenderer(
        context = context,
        loadTextureBundle = loadTextureBundle,
        deleteTextureBundle = deleteTextureBundle,
    )

    private val backgroundSkyRenderer = StarfieldRenderer(
        context = context,
        renderSpace = SkyRenderSpace.EQUATORIAL_BACKGROUND,
        starCatalogProvider = starCatalogProvider,
        loadSingleKtxTexture = loadSingleKtxTexture,
    )

    private val moonRenderer = MoonRenderer(
        context = context,
        loadSingleKtxTexture = loadSingleKtxTexture,
    )

    private var viewportWidth: Int = 0
    private var viewportHeight: Int = 0

    private val poseState = EarthCompositeGeometry.SmoothedPoseState(
        maxScale = EarthCompositeGeometry.MAX_EARTH_MOON_SCALE,
    )
    private var lastFrameNanos: Long = 0L
    private var appliedFovDeg: Double = Double.NaN

    private val projectionMatrix = FloatArray(16)
    private val skyProjectionMatrix = FloatArray(16)
    private val earthMoonProjectionMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val skyViewMatrix = FloatArray(16)
    private val viewProjMatrix = FloatArray(16)
    private val cameraPos = FloatArray(3)
    private val skyCameraPos = FloatArray(3)

    /** Frame for [moonPass]; set only during [drawFrame] so the hook allocates nothing per frame. */
    private var moonPassFrame: WallpaperFrameContext? = null

    private val moonPass: () -> Unit = {
        moonPassFrame?.let { frame ->
            if (frame.config.moonEnabled) {
                moonRenderer.draw(
                    frame = frame,
                    viewProjMatrix = viewProjMatrix,
                    camX = cameraPos[0],
                    camY = cameraPos[1],
                    camZ = cameraPos[2],
                )
            } else {
                moonRenderer.release(contextLost = false)
            }
        }
    }

    override fun onSurfaceChanged(width: Int, height: Int) {
        if (width <= 0 || height <= 0) {
            viewportWidth = 0
            viewportHeight = 0
            appliedFovDeg = Double.NaN
            return
        }
        viewportWidth = width
        viewportHeight = height
        appliedFovDeg = Double.NaN
        earthRenderer.onSurfaceChanged(width, height)
        backgroundSkyRenderer.onSurfaceChanged(width, height)
        EarthRenderer.computeAdaptivePerspective(
            outProjection = skyProjectionMatrix,
            width = width,
            height = height,
            minAxisFovDeg = COMPOSITE_MIN_AXIS_FOV_DEG,
            nearPlane = NEAR_PLANE,
            farPlane = FAR_PLANE,
        )
        EarthRenderer.computeAdaptivePerspective(
            outProjection = projectionMatrix,
            width = width,
            height = height,
            minAxisFovDeg = COMPOSITE_MIN_AXIS_FOV_DEG,
            nearPlane = NEAR_PLANE,
            farPlane = FAR_PLANE,
        )
    }

    override fun drawFrame(frame: WallpaperFrameContext) {
        if (viewportWidth <= 0 || viewportHeight <= 0) return

        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES30.glDepthMask(true)
        GLES30.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val config = frame.config
        poseState.update(
            targetScale = config.effectiveEarthMoonScalePercent() / 100f,
            targetOffsetX = config.earthOffsetX,
            targetOffsetY = config.earthOffsetY,
            dtSec = consumeFrameDtSec(),
        )

        val parallax = frame.parallax
        val safeZoom = parallax.zoomFactor.takeIf { it.isFinite() && it > 0.1f } ?: 1.0f
        val lockScale = if (frame.isLockScreen) EarthRenderer.LOCK_SCREEN_SCALE else 1.0f
        val baseDistance = when (config.moonOrbitScale) {
            MoonOrbitScale.SCENIC -> CAMERA_DISTANCE_SCENIC
            MoonOrbitScale.TRUE_SCALE -> CAMERA_DISTANCE_TRUE_SCALE
        }
        val optics = EarthCompositeGeometry.computeCompositeOptics(
            scale = poseState.currentScale,
            safeZoom = safeZoom,
            lockScale = lockScale,
            baseDistance = baseDistance,
            baseFovDeg = COMPOSITE_MIN_AXIS_FOV_DEG,
        )
        if (!appliedFovDeg.isFinite() || abs(optics.minAxisFovDeg - appliedFovDeg) > 1e-3) {
            EarthRenderer.computeAdaptivePerspective(
                outProjection = projectionMatrix,
                width = viewportWidth,
                height = viewportHeight,
                minAxisFovDeg = optics.minAxisFovDeg,
                nearPlane = NEAR_PLANE,
                farPlane = FAR_PLANE,
            )
            appliedFovDeg = optics.minAxisFovDeg
        }
        val lockOffsetY = EarthRenderer.computeLockScreenOffsetY(
            isLockScreen = frame.isLockScreen,
            width = viewportWidth,
            height = viewportHeight,
        )
        val scaledLockOffsetY = EarthCompositeGeometry.scaleLockOffsetForOptics(
            baseLockOffsetY = lockOffsetY,
            optics = optics,
            baseDistance = baseDistance,
            baseFovDeg = COMPOSITE_MIN_AXIS_FOV_DEG,
        )

        EarthRenderer.setOrbitLookAt(
            outView = viewMatrix,
            outCameraPos = cameraPos,
            distance = optics.cameraDistance,
            pitchDeg = EarthRenderer.computeObserverCameraPitchDeg(frame),
            orbitLonDeg = EarthRenderer.computeCameraOrbitLonDeg(parallax),
            lockOffsetY = scaledLockOffsetY,
        )
        EarthCompositeGeometry.applyFrustumShift(
            baseProjection = projectionMatrix,
            outProjection = earthMoonProjectionMatrix,
            shiftNdcX = EarthCompositeGeometry.offsetToNdcShift(poseState.currentOffsetX),
            shiftNdcY = EarthCompositeGeometry.offsetToNdcShift(poseState.currentOffsetY),
        )
        Matrix.multiplyMM(viewProjMatrix, 0, earthMoonProjectionMatrix, 0, viewMatrix, 0)

        // 1. Equatorial starfield + Milky Way + Wow-layer backdrop (depth write OFF), 0.28x parallax, fixed 46 deg FOV
        EarthRenderer.setOrbitLookAt(
            outView = skyViewMatrix,
            outCameraPos = skyCameraPos,
            distance = optics.cameraDistance,
            pitchDeg = EarthCompositeGeometry.computeSkyPitchDeg(frame),
            orbitLonDeg = EarthCompositeGeometry.computeSkyOrbitLonDeg(parallax),
            lockOffsetY = lockOffsetY,
        )
        backgroundSkyRenderer.drawSkyBackground(
            frame = frame,
            externalProjectionMatrix = skyProjectionMatrix,
            externalViewMatrix = skyViewMatrix,
        )

        // 2. Solid Earth -> opaque Moon (depth-tested vs Earth) -> clouds -> Rayleigh atmosphere
        moonPassFrame = frame
        earthRenderer.drawEarthPasses(
            frame = frame,
            viewProjMatrix = viewProjMatrix,
            camX = cameraPos[0],
            camY = cameraPos[1],
            camZ = cameraPos[2],
            afterOpaqueEarthPass = moonPass,
        )
        moonPassFrame = null
    }

    /**
     * Releases Moon texture, Milky Way texture, star VBO, and label atlas while leaving a shared
     * [EarthRenderer] intact when transitioning from `EARTH_MOON_SPACE` back to `EARTH`.
     */
    fun releaseSpaceAttachmentsOnly(contextLost: Boolean) {
        backgroundSkyRenderer.release(contextLost)
        moonRenderer.release(contextLost)
        poseState.reset()
        lastFrameNanos = 0L
        appliedFovDeg = Double.NaN
    }

    override fun release(contextLost: Boolean) {
        backgroundSkyRenderer.release(contextLost)
        moonRenderer.release(contextLost)
        poseState.reset()
        lastFrameNanos = 0L
        appliedFovDeg = Double.NaN
        if (ownsEarthRenderer) {
            earthRenderer.release(contextLost)
        }
    }

    private fun consumeFrameDtSec(): Float {
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0f else (now - lastFrameNanos) / 1_000_000_000f
        lastFrameNanos = now
        return dt
    }

    companion object {
        private const val CAMERA_DISTANCE_SCENIC: Float = 5.85f
        private const val CAMERA_DISTANCE_TRUE_SCALE: Float = 6.20f
        private const val COMPOSITE_MIN_AXIS_FOV_DEG: Double = 46.0
        private const val NEAR_PLANE: Float = 0.2f
        private const val FAR_PLANE: Float = 180.0f
    }
}
