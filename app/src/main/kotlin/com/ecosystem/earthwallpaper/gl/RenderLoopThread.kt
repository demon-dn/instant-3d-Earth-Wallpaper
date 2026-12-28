package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import com.ecosystem.earthwallpaper.clouds.CloudStateSource
import com.ecosystem.earthwallpaper.clouds.NoOpCloudStateSource
import com.ecosystem.earthwallpaper.model.CameraParallaxState
import com.ecosystem.earthwallpaper.model.CelestialFrameState
import com.ecosystem.earthwallpaper.model.EmptyStarCatalogProvider
import com.ecosystem.earthwallpaper.model.GlTextureBundle
import com.ecosystem.earthwallpaper.model.SolarState
import com.ecosystem.earthwallpaper.model.StarCatalogProvider
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.rovers.NoOpRoverStateSource
import com.ecosystem.earthwallpaper.rovers.RoverStateSource
import com.ecosystem.earthwallpaper.satellites.NoOpOrbitalTleSource
import com.ecosystem.earthwallpaper.satellites.OrbitalTleSource
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class RenderLoopThread(
    context: Context,
    initialConfig: WallpaperConfig = WallpaperConfig(),
    private val sceneRendererFactory: (Context) -> SceneRenderer,
    private val frameContextProvider: (
        dtSec: Float,
        config: WallpaperConfig,
        isLockScreen: Boolean,
        elapsedTimeSec: Float,
    ) -> WallpaperFrameContext,
) {
    /**
     * Convenience constructor wiring [SceneRendererDispatcher] across all 4 modes.
     */
    constructor(
        context: Context,
        initialConfig: WallpaperConfig = WallpaperConfig(),
        loadTextureBundle: (Context, Int) -> GlTextureBundle,
        deleteTextureBundle: (GlTextureBundle) -> Unit,
        loadSingleKtxTexture: (Context, String, Int, Int) -> Int,
        starCatalogProvider: StarCatalogProvider = EmptyStarCatalogProvider,
        cloudStateSource: CloudStateSource = NoOpCloudStateSource,
        roverStateSource: RoverStateSource = NoOpRoverStateSource,
        orbitalTleSource: OrbitalTleSource = NoOpOrbitalTleSource,
        frameContextProvider: (
            dtSec: Float,
            config: WallpaperConfig,
            isLockScreen: Boolean,
            elapsedTimeSec: Float,
        ) -> WallpaperFrameContext,
    ) : this(
        context = context,
        initialConfig = initialConfig,
        sceneRendererFactory = { appCtx ->
            SceneRendererDispatcher(
                context = appCtx,
                loadTextureBundle = loadTextureBundle,
                deleteTextureBundle = deleteTextureBundle,
                loadSingleKtxTexture = loadSingleKtxTexture,
                starCatalogProvider = starCatalogProvider,
                cloudStateSource = cloudStateSource,
                cloudLayerSuiteFactory = DefaultCloudLayerSuiteFactory,
                roverStateSource = roverStateSource,
                orbitalTleSource = orbitalTleSource,
            )
        },
        frameContextProvider = frameContextProvider,
    )

    /**
     * Backward-compatible 4-arg constructor preserving Rev 0001 callers during Wave 2.
     */
    constructor(
        context: Context,
        loadTextureBundle: (Context, Int) -> GlTextureBundle,
        deleteTextureBundle: (GlTextureBundle) -> Unit,
        frameStateProvider: (dtSec: Float, config: WallpaperConfig) -> Pair<SolarState, CameraParallaxState>,
    ) : this(
        context = context,
        initialConfig = WallpaperConfig(),
        loadTextureBundle = loadTextureBundle,
        deleteTextureBundle = deleteTextureBundle,
        frameStateProvider = frameStateProvider,
    )

    /**
     * Backward-compatible 5-arg constructor preserving `EarthWallpaperService` & `LivePreviewSurface` during Wave 2.
     */
    constructor(
        context: Context,
        initialConfig: WallpaperConfig,
        loadTextureBundle: (Context, Int) -> GlTextureBundle,
        deleteTextureBundle: (GlTextureBundle) -> Unit,
        frameStateProvider: (dtSec: Float, config: WallpaperConfig) -> Pair<SolarState, CameraParallaxState>,
    ) : this(
        context = context,
        initialConfig = initialConfig,
        sceneRendererFactory = { appCtx ->
            EarthRenderer(
                context = appCtx,
                loadTextureBundle = loadTextureBundle,
                deleteTextureBundle = deleteTextureBundle,
            )
        },
        frameContextProvider = { dtSec, cfg, lockScreen, elapsedSec ->
            val (solarState, parallaxState) = frameStateProvider(dtSec, cfg)
            WallpaperFrameContext(
                config = cfg,
                solar = solarState,
                parallax = parallaxState,
                celestial = CelestialFrameState.EMPTY,
                isLockScreen = lockScreen,
                elapsedTimeSec = elapsedSec,
            )
        },
    )

    private val appContext: Context = context.applicationContext
    private val instanceId: Int = INSTANCE_COUNTER.incrementAndGet()

    private val handlerThread = HandlerThread(
        "earth-gl-$instanceId",
        Process.THREAD_PRIORITY_DISPLAY,
    )
    private val handler: Handler
    private val released = AtomicBoolean(false)

    @Volatile
    private var visibleRequested: Boolean = false

    @Volatile
    private var surfaceActiveRequested: Boolean = false

    // Fields below are owned exclusively by the GL HandlerThread
    private var choreographer: Choreographer? = null
    private lateinit var eglCore: EglCore
    private lateinit var renderer: SceneRenderer

    private var config: WallpaperConfig = initialConfig.sanitized()
    private var batterySaverActive: Boolean = false
    private var isLockScreen: Boolean = false
    private var isVisible: Boolean = false

    private var currentSurface: Surface? = null
    private var hasValidEglSurface: Boolean = false
    private var surfaceWidth: Int = 0
    private var surfaceHeight: Int = 0

    private var isFrameScheduled: Boolean = false
    private var lastFrameTimeNanos: Long = 0L
    private var nextTargetFrameTimeNanos: Long = 0L
    private var elapsedTimeSec: Float = 0.0f
    private var lastAppliedFrameRateFps: Int = 0

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            isFrameScheduled = false
            if (!canRenderOnGlThread()) {
                resetPacingTimestamps()
                return
            }

            val targetFps = effectiveFps()
            val frameIntervalNanos = 1_000_000_000L / targetFps

            // Filter early VSync wakeups on 90/120 Hz LTPO panels
            if (nextTargetFrameTimeNanos != 0L &&
                frameTimeNanos + EARLY_VSYNC_TOLERANCE_NANOS < nextTargetFrameTimeNanos
            ) {
                isFrameScheduled = true
                choreographer?.postFrameCallback(this)
                return
            }

            nextTargetFrameTimeNanos = if (nextTargetFrameTimeNanos == 0L) {
                frameTimeNanos + frameIntervalNanos
            } else {
                val candidate = nextTargetFrameTimeNanos + frameIntervalNanos
                if (candidate <= frameTimeNanos) frameTimeNanos + frameIntervalNanos else candidate
            }

            val rawDtSec = if (lastFrameTimeNanos == 0L) {
                0.0f
            } else {
                (frameTimeNanos - lastFrameTimeNanos).coerceAtLeast(0L) / 1_000_000_000.0f
            }
            lastFrameTimeNanos = frameTimeNanos
            val dtSec = rawDtSec.coerceIn(0.0f, MAX_DT_SEC)
            elapsedTimeSec = (elapsedTimeSec + dtSec) % ELAPSED_WRAP_SEC

            renderSingleFrameSafe(frameTimeNanos, dtSec)

            if (canRenderOnGlThread()) {
                scheduleNextFrameOnGlThread()
            }
        }
    }

    init {
        handlerThread.start()
        handler = Handler(handlerThread.looper)
        handler.post {
            choreographer = Choreographer.getInstance()
            eglCore = EglCore()
            renderer = sceneRendererFactory(appContext)
        }
    }

    /**
     * Idempotent hook for callers that invoke start() explicitly; thread is ready upon construction.
     */
    fun start() = Unit

    fun setVisible(visible: Boolean) {
        if (released.get()) return
        visibleRequested = visible
        postToGl {
            isVisible = visible
            if (!visible) {
                // Strict 0 FPS / 0% CPU immediately when wallpaper is hidden or in AOD/Doze
                unscheduleFramesOnGlThread()
            } else {
                resetPacingTimestamps()
                updateSchedulingOnGlThread()
            }
        }
    }

    fun setConfig(newConfig: WallpaperConfig) {
        if (released.get()) return
        val sanitized = newConfig.sanitized()
        postToGl {
            val previousMode = config.wallpaperMode
            val previousMipSkip = config.textureQuality.mipSkip
            val previousEffectiveFps = effectiveFps()
            config = sanitized

            if (effectiveFps() != previousEffectiveFps) {
                nextTargetFrameTimeNanos = 0L
                applySurfaceFrameRateHintOnGlThread()
            }

            val modeChanged = sanitized.wallpaperMode != previousMode
            val mipChanged = sanitized.textureQuality.mipSkip != previousMipSkip

            if ((modeChanged || mipChanged) && ::eglCore.isInitialized && ::renderer.isInitialized) {
                val visibleWithSurface = isVisible && hasValidEglSurface
                val contextActive = if (visibleWithSurface) {
                    eglCore.makeCurrent()
                } else if (modeChanged) {
                    // Evict inactive mode's heavy VRAM immediately even while paused behind SettingsActivity
                    eglCore.makeFallbackCurrent()
                } else {
                    false
                }

                if (contextActive) {
                    runCatching {
                        when (val activeRenderer = renderer) {
                            is SceneRendererDispatcher -> {
                                activeRenderer.onConfigChangedOnGlThread(
                                    newConfig = sanitized,
                                    isVisibleWithSurface = visibleWithSurface,
                                )
                            }
                            is EarthRenderer -> {
                                if (visibleWithSurface && mipChanged) {
                                    activeRenderer.ensureResourcesLoaded(sanitized.textureQuality.mipSkip)
                                }
                            }
                        }
                    }.onFailure { t ->
                        Log.w(TAG, "Mode/texture hot-swap warning on earth-gl-$instanceId", t)
                    }
                }
            }
        }
    }

    fun setBatterySaverActive(active: Boolean) {
        if (released.get()) return
        postToGl {
            if (batterySaverActive != active) {
                batterySaverActive = active
                nextTargetFrameTimeNanos = 0L
                applySurfaceFrameRateHintOnGlThread()
            }
        }
    }

    fun setLockScreen(lockScreen: Boolean) {
        if (released.get()) return
        postToGl {
            isLockScreen = lockScreen
        }
    }

    fun onSurfaceAvailable(surface: Surface, width: Int = 0, height: Int = 0) {
        if (released.get()) return
        surfaceActiveRequested = true
        postToGl {
            eglCore.releaseSurface()
            hasValidEglSurface = false
            currentSurface = surface
            lastAppliedFrameRateFps = 0

            if (width > 0 && height > 0) {
                surfaceWidth = width
                surfaceHeight = height
            }

            hasValidEglSurface = eglCore.createWindowSurface(surface)
            if (hasValidEglSurface) {
                applySurfaceFrameRateHintOnGlThread()
                if (surfaceWidth > 0 && surfaceHeight > 0) {
                    renderer.onSurfaceChanged(surfaceWidth, surfaceHeight)
                }
            }
            resetPacingTimestamps()
            updateSchedulingOnGlThread()
        }
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        onSurfaceChangedInternal(newSurface = null, width = width, height = height)
    }

    fun onSurfaceChanged(surface: Surface, width: Int, height: Int) {
        onSurfaceChangedInternal(newSurface = surface, width = width, height = height)
    }

    private fun onSurfaceChangedInternal(newSurface: Surface?, width: Int, height: Int) {
        if (released.get()) return
        if (width > 0 && height > 0) {
            surfaceActiveRequested = true
        }
        postToGl {
            if (width <= 0 || height <= 0) {
                surfaceWidth = 0
                surfaceHeight = 0
                unscheduleFramesOnGlThread()
                return@postToGl
            }

            surfaceWidth = width
            surfaceHeight = height

            if (newSurface != null && newSurface !== currentSurface) {
                eglCore.releaseSurface()
                hasValidEglSurface = false
                currentSurface = newSurface
                lastAppliedFrameRateFps = 0
            }

            if (!hasValidEglSurface) {
                val targetSurface = currentSurface
                if (targetSurface != null) {
                    hasValidEglSurface = eglCore.createWindowSurface(targetSurface)
                }
            }

            if (hasValidEglSurface) {
                applySurfaceFrameRateHintOnGlThread()
                renderer.onSurfaceChanged(width, height)
            }
            updateSchedulingOnGlThread()
        }
    }

    fun onSurfaceDestroyed() {
        if (released.get()) return
        surfaceActiveRequested = false
        val latch = CountDownLatch(1)
        val posted = postToGl {
            try {
                unscheduleFramesOnGlThread()
                if (::eglCore.isInitialized) {
                    // Destroys ONLY EGLSurface; preserves EGLContext and active textures across One UI transitions
                    eglCore.releaseSurface()
                }
                hasValidEglSurface = false
                currentSurface = null
                surfaceWidth = 0
                surfaceHeight = 0
                lastAppliedFrameRateFps = 0
            } finally {
                latch.countDown()
            }
        }
        if (posted && Thread.currentThread() !== handlerThread) {
            runCatching { latch.await(SURFACE_DESTROY_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        visibleRequested = false
        surfaceActiveRequested = false

        val latch = CountDownLatch(1)
        val posted = runCatching {
            handler.post {
                try {
                    isVisible = false
                    unscheduleFramesOnGlThread()
                    if (::renderer.isInitialized && ::eglCore.isInitialized) {
                        val hasLiveContext = eglCore.makeFallbackCurrent()
                        renderer.release(contextLost = !hasLiveContext)
                    }
                    if (::eglCore.isInitialized) {
                        eglCore.release()
                    }
                    hasValidEglSurface = false
                    currentSurface = null
                } catch (t: Throwable) {
                    Log.w(TAG, "Cleanup warning during RenderLoopThread.release()", t)
                } finally {
                    choreographer = null
                    latch.countDown()
                }
            }
        }.getOrDefault(false)

        if (posted && Thread.currentThread() !== handlerThread) {
            runCatching { latch.await(RELEASE_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        }
        runCatching { handlerThread.quitSafely() }
    }

    private fun renderSingleFrameSafe(frameTimeNanos: Long, dtSec: Float) {
        try {
            if (!eglCore.makeCurrent()) {
                if (!eglCore.isContextReady) {
                    recoverLostContextOnGlThread()
                } else {
                    hasValidEglSurface = false
                }
                return
            }

            val frameContext = frameContextProvider(
                dtSec,
                config,
                isLockScreen,
                elapsedTimeSec,
            )
            renderer.drawFrame(frameContext)

            when (eglCore.swapBuffers(frameTimeNanos)) {
                SwapResult.OK -> Unit
                SwapResult.CONTEXT_LOST -> recoverLostContextOnGlThread()
                SwapResult.SKIPPED -> {
                    hasValidEglSurface = eglCore.hasWindowSurface
                }
            }
        } catch (t: Throwable) {
            // Never let a transient GL/Surface error crash WallpaperService and reset One UI wallpaper
            Log.w(TAG, "Frame skipped due to transient GL error on earth-gl-$instanceId", t)
        }
    }

    private fun recoverLostContextOnGlThread() {
        Log.i(TAG, "Recovering from EGL_CONTEXT_LOST on earth-gl-$instanceId")
        // Drop stale GL IDs WITHOUT calling glDelete* on dead context
        renderer.release(contextLost = true)
        eglCore.dropLostContext()
        hasValidEglSurface = false
        lastAppliedFrameRateFps = 0

        val surface = currentSurface
        if (surface != null && surfaceWidth > 0 && surfaceHeight > 0) {
            hasValidEglSurface = eglCore.createWindowSurface(surface)
            if (hasValidEglSurface) {
                applySurfaceFrameRateHintOnGlThread()
                renderer.onSurfaceChanged(surfaceWidth, surfaceHeight)
            }
        }
    }

    private fun effectiveFps(): Int =
        if (batterySaverActive) {
            minOf(config.fpsTarget.fps, BATTERY_SAVER_MAX_FPS)
        } else {
            config.fpsTarget.fps
        }.coerceIn(MIN_SUPPORTED_FPS, MAX_SUPPORTED_FPS)

    private fun canRenderOnGlThread(): Boolean =
        !released.get() &&
            visibleRequested &&
            surfaceActiveRequested &&
            isVisible &&
            hasValidEglSurface &&
            surfaceWidth > 0 &&
            surfaceHeight > 0

    private fun updateSchedulingOnGlThread() {
        if (canRenderOnGlThread()) {
            if (!isFrameScheduled) {
                isFrameScheduled = true
                choreographer?.postFrameCallback(frameCallback)
            }
        } else {
            unscheduleFramesOnGlThread()
        }
    }

    private fun scheduleNextFrameOnGlThread() {
        if (isFrameScheduled) return
        val ch = choreographer ?: return
        val nowNanos = System.nanoTime()
        val remainingNanos = nextTargetFrameTimeNanos - nowNanos
        val delayMillis = ((remainingNanos - WAKEUP_LEAD_NANOS) / 1_000_000L).coerceAtLeast(0L)
        isFrameScheduled = true
        if (delayMillis > 1L) {
            ch.postFrameCallbackDelayed(frameCallback, delayMillis)
        } else {
            ch.postFrameCallback(frameCallback)
        }
    }

    private fun unscheduleFramesOnGlThread() {
        if (isFrameScheduled) {
            choreographer?.removeFrameCallback(frameCallback)
            isFrameScheduled = false
        } else {
            choreographer?.removeFrameCallback(frameCallback)
        }
        resetPacingTimestamps()
    }

    private fun resetPacingTimestamps() {
        lastFrameTimeNanos = 0L
        nextTargetFrameTimeNanos = 0L
    }

    private fun applySurfaceFrameRateHintOnGlThread() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val surface = currentSurface ?: return
        val targetFps = effectiveFps()
        if (targetFps == lastAppliedFrameRateFps) return
        runCatching {
            if (surface.isValid) {
                surface.setFrameRate(
                    targetFps.toFloat(),
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                )
                lastAppliedFrameRateFps = targetFps
            }
        }
    }

    private fun postToGl(block: () -> Unit): Boolean {
        if (released.get()) return false
        return runCatching { handler.post(block) }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "EarthWallpaper"
        private val INSTANCE_COUNTER = AtomicInteger(0)

        const val MAX_DT_SEC: Float = 0.05f
        private const val BATTERY_SAVER_MAX_FPS: Int = 30
        private const val MIN_SUPPORTED_FPS: Int = 15
        private const val MAX_SUPPORTED_FPS: Int = 60

        private const val EARLY_VSYNC_TOLERANCE_NANOS: Long = 3_000_000L
        private const val WAKEUP_LEAD_NANOS: Long = 6_000_000L
        private const val ELAPSED_WRAP_SEC: Float = 3_600.0f

        private const val SURFACE_DESTROY_TIMEOUT_MS: Long = 250L
        private const val RELEASE_TIMEOUT_MS: Long = 500L
    }
}
