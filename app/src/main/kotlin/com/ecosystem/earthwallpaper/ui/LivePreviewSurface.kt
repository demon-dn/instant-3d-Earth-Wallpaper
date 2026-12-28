package com.ecosystem.earthwallpaper.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ecosystem.earthwallpaper.astronomy.LunarAndPlanetaryCalculator
import com.ecosystem.earthwallpaper.astronomy.MarsAstronomyCalculator
import com.ecosystem.earthwallpaper.astronomy.ObserverLocationEstimator
import com.ecosystem.earthwallpaper.astronomy.SiderealTimeCalculator
import com.ecosystem.earthwallpaper.astronomy.SolarPositionCalculator
import com.ecosystem.earthwallpaper.astronomy.StarCatalogLoader
import com.ecosystem.earthwallpaper.clouds.CloudSyncCoordinator
import com.ecosystem.earthwallpaper.gl.KtxTextureLoader
import com.ecosystem.earthwallpaper.gl.RenderLoopThread
import com.ecosystem.earthwallpaper.model.CelestialFrameState
import com.ecosystem.earthwallpaper.model.ObserverGeoCoord
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.rovers.RoverSyncCoordinator
import com.ecosystem.earthwallpaper.satellites.TleRepository
import com.ecosystem.earthwallpaper.sensors.ParallaxSensorController
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Embedded sticky 1/3 live 3D OpenGL ES 3.0 preview composable for [SettingsScreen].
 *
 * Always enforces lightweight preview caps (`config.sanitized().withPreviewCaps()` ->
 * `TextureQuality.LOW_1K`, `FpsTarget.ECO_30`, `StarCatalogTier.BSC5_STANDARD`,
 * `isPreviewOverride = true`) and a proportional `<= 720px` [SurfaceHolder.setFixedSize] render
 * buffer via [View.OnLayoutChangeListener] so 120 Hz scrolling in the bottom 2/3 pane stays smooth
 * while previewing all 3 modes, latitude tilt, decorative tilt-spin, Moon phase, and Wow-layer.
 */
@Composable
fun LivePreviewSurface(
    config: WallpaperConfig,
    modifier: Modifier = Modifier,
) {
    if (LocalInspectionMode.current) {
        CosmicGlobePlaceholder(
            config = config,
            modifier = modifier,
        )
        return
    }

    val appContext = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    val session = remember(appContext) {
        PreviewRenderSession(
            context = appContext,
            initialConfig = config,
        )
    }

    SideEffect {
        session.updateConfig(config)
    }

    DisposableEffect(session) {
        onDispose {
            session.release()
        }
    }

    DisposableEffect(lifecycleOwner, session) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> session.onResume()
                Lifecycle.Event.ON_PAUSE -> session.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            session.onPause()
        }
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { viewContext ->
            SurfaceView(viewContext).apply {
                session.resetFixedSizeTracking()
                addOnLayoutChangeListener(session.layoutChangeListener)
                holder.addCallback(session.surfaceCallback)
            }
        },
        update = {
            session.updateConfig(config)
        },
        onRelease = { surfaceView ->
            surfaceView.removeOnLayoutChangeListener(session.layoutChangeListener)
            surfaceView.holder.removeCallback(session.surfaceCallback)
            session.resetFixedSizeTracking()
        },
    )
}

internal fun computePreviewBufferSize(viewWidth: Int, viewHeight: Int): Pair<Int, Int> {
    val maxDim = maxOf(viewWidth, viewHeight).coerceAtLeast(1)
    val scale = minOf(1.0f, MAX_PREVIEW_BUFFER_PX.toFloat() / maxDim.toFloat())
    val rawW = (viewWidth * scale).roundToInt()
    val rawH = (viewHeight * scale).roundToInt()
    return toEvenPreviewDim(rawW) to toEvenPreviewDim(rawH)
}

private fun toEvenPreviewDim(px: Int): Int {
    val clamped = px.coerceIn(MIN_PREVIEW_BUFFER_PX, MAX_PREVIEW_BUFFER_PX)
    val even = (clamped + 1) and 1.inv()
    return if (even > MAX_PREVIEW_BUFFER_PX) MAX_PREVIEW_BUFFER_PX else even
}

private const val MIN_PREVIEW_BUFFER_PX: Int = 64
private const val MAX_PREVIEW_BUFFER_PX: Int = 720

private class PreviewRenderSession(
    context: Context,
    initialConfig: WallpaperConfig,
) {
    private val appContext: Context = context.applicationContext
    private val cloudCoordinator = CloudSyncCoordinator.getInstance(appContext)
    private val roverCoordinator = RoverSyncCoordinator.getInstance(appContext)
    private val tleRepository = TleRepository.getInstance(appContext)
    private val previewTag: String = "preview-${System.identityHashCode(this)}"
    private val powerManager: PowerManager? =
        appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val solarCalculator = SolarPositionCalculator()
    private val marsCalculator = MarsAstronomyCalculator()
    private val siderealCalculator = SiderealTimeCalculator()
    private val lunarPlanetaryCalculator = LunarAndPlanetaryCalculator()
    private val sensorController = ParallaxSensorController(appContext)
    private val eqToHorMatrix = FloatArray(16)

    @Volatile
    private var latestConfig: WallpaperConfig = initialConfig.sanitized().withPreviewCaps()

    @Volatile
    private var resumed: Boolean = false

    @Volatile
    private var surfaceReady: Boolean = false

    @Volatile
    private var batterySaverActive: Boolean = powerManager?.isPowerSaveMode == true

    private var powerReceiverRegistered: Boolean = false
    private var appliedFixedW: Int = 0
    private var appliedFixedH: Int = 0

    private var cachedTzCheckMillis: Long = 0L
    private var cachedTzId: String = TimeZone.getDefault().id
    private var cachedTzOffsetMillis: Int =
        TimeZone.getDefault().getOffset(System.currentTimeMillis())

    private var cachedObserverInputConfig: WallpaperConfig? = null
    private var cachedObserverInputTzId: String = ""
    private var cachedObserverInputTzOffset: Int = Int.MIN_VALUE
    private var cachedObserverCoord: ObserverGeoCoord = CelestialFrameState.EMPTY.observer

    private var cachedSolarInputConfig: WallpaperConfig? = null
    private var cachedSolarInputLonDeg: Float = Float.NaN
    private var cachedEffectiveSolarConfig: WallpaperConfig = latestConfig

    private val renderLoop = RenderLoopThread(
        context = appContext,
        initialConfig = latestConfig,
        loadTextureBundle = KtxTextureLoader::loadBundle,
        deleteTextureBundle = KtxTextureLoader::deleteBundle,
        loadSingleKtxTexture = KtxTextureLoader::loadTexture,
        starCatalogProvider = StarCatalogLoader,
        cloudStateSource = cloudCoordinator,
        roverStateSource = roverCoordinator,
        orbitalTleSource = tleRepository,
        frameContextProvider = ::provideFrameContext,
    ).also { loop ->
        loop.setBatterySaverActive(batterySaverActive)
    }

    private val powerSaveReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                refreshBatterySaverState()
                syncLoopAndSensors()
            }
        }
    }

    val layoutChangeListener = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        val vw = view.width
        val vh = view.height
        if (vw <= 0 || vh <= 0) return@OnLayoutChangeListener
        val surfaceView = view as? SurfaceView ?: return@OnLayoutChangeListener
        val (targetBufW, targetBufH) = computePreviewBufferSize(vw, vh)
        if (targetBufW != appliedFixedW || targetBufH != appliedFixedH) {
            appliedFixedW = targetBufW
            appliedFixedH = targetBufH
            runCatching {
                surfaceView.holder.setFixedSize(targetBufW, targetBufH)
            }.onFailure { t ->
                Log.w(TAG, "Preview setFixedSize ignored transient error", t)
            }
        }
    }

    // Never invoke holder.setFixedSize inside surfaceChanged — prevents recursive surfaceChanged loops
    val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            runCatching {
                val surface = holder.surface
                if (surface == null || !surface.isValid) {
                    return
                }
                val frame = holder.surfaceFrame
                val width = frame?.width() ?: 0
                val height = frame?.height() ?: 0
                surfaceReady = true
                renderLoop.onSurfaceAvailable(surface, width, height)
                syncLoopAndSensors()
            }.onFailure { t ->
                Log.w(TAG, "Preview surfaceCreated ignored transient error", t)
            }
        }

        override fun surfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int,
        ) {
            runCatching {
                val surface = holder.surface
                if (width <= 0 || height <= 0 || surface == null || !surface.isValid) {
                    surfaceReady = false
                    renderLoop.onSurfaceChanged(0, 0)
                    syncLoopAndSensors()
                    return
                }
                surfaceReady = true
                renderLoop.onSurfaceChanged(surface, width, height)
                syncLoopAndSensors()
            }.onFailure { t ->
                Log.w(TAG, "Preview surfaceChanged ignored transient error", t)
            }
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            surfaceReady = false
            syncLoopAndSensors()
            runCatching {
                renderLoop.onSurfaceDestroyed()
            }.onFailure { t ->
                Log.w(TAG, "Preview surfaceDestroyed cleanup warning", t)
            }
        }
    }

    fun resetFixedSizeTracking() {
        appliedFixedW = 0
        appliedFixedH = 0
    }

    fun updateConfig(newConfig: WallpaperConfig) {
        val sanitized = newConfig.sanitized()
        val cappedConfig = sanitized.withPreviewCaps()
        latestConfig = cappedConfig
        renderLoop.setConfig(cappedConfig)
        tleRepository.onConfigUpdated(sanitized)
        syncLoopAndSensors()
    }

    fun onResume() {
        resumed = true
        refreshBatterySaverState()
        registerPowerSaveReceiver()
        sensorController.resetGrip()
        syncLoopAndSensors()
    }

    fun onPause() {
        resumed = false
        unregisterPowerSaveReceiver()
        sensorController.stop()
        syncLoopAndSensors()
    }

    fun release() {
        resumed = false
        surfaceReady = false
        unregisterPowerSaveReceiver()
        sensorController.stop()
        cloudCoordinator.onEngineVisibilityChanged(previewTag, false)
        roverCoordinator.onEngineVisibilityChanged(previewTag, false)
        tleRepository.onEngineVisibilityChanged(previewTag, false)
        renderLoop.release()
    }

    private fun refreshBatterySaverState() {
        val active = powerManager?.isPowerSaveMode == true
        batterySaverActive = active
        renderLoop.setBatterySaverActive(active)
    }

    private fun syncLoopAndSensors() {
        val active = resumed && surfaceReady
        renderLoop.setVisible(active)
        cloudCoordinator.onEngineVisibilityChanged(previewTag, active)
        roverCoordinator.onEngineVisibilityChanged(previewTag, active)
        tleRepository.onEngineVisibilityChanged(previewTag, active)
        val config = latestConfig
        val effectiveFps = if (batterySaverActive) {
            minOf(config.fpsTarget.fps, BATTERY_SAVER_FPS_CAP)
        } else {
            config.fpsTarget.fps
        }
        sensorController.syncSensorState(
            visible = active,
            config = config,
            effectiveFps = effectiveFps,
        )
    }

    private fun provideFrameContext(
        dtSec: Float,
        config: WallpaperConfig,
        lockScreen: Boolean,
        elapsedSec: Float,
    ): WallpaperFrameContext {
        val nowMillis = System.currentTimeMillis()
        if (abs(nowMillis - cachedTzCheckMillis) >= TZ_REFRESH_INTERVAL_MS) {
            val tz = TimeZone.getDefault()
            cachedTzId = tz.id
            cachedTzOffsetMillis = tz.getOffset(nowMillis)
            cachedTzCheckMillis = nowMillis
        }

        val observer = resolveObserverCached(config, cachedTzId, cachedTzOffsetMillis)
        val parallaxState = sensorController.sampleState(
            dtSec = dtSec,
            config = config,
        )
        val tiltRollDeg = sensorController.currentTiltRollDeg
        val solarConfig = resolveSolarConfigCached(config, observer.lonDeg)
        val solarState = solarCalculator.evaluate(
            epochMillis = nowMillis,
            timeZoneOffsetMillis = cachedTzOffsetMillis,
            dtSec = dtSec,
            config = solarConfig,
            tiltRollDeg = tiltRollDeg,
            isBatterySaver = batterySaverActive,
        )

        val gmstRad = SiderealTimeCalculator.computeGmstRad(nowMillis).toFloat()
        val lmstRad = SiderealTimeCalculator.computeLmstRad(
            nowMillis,
            observer.lonDeg.toDouble(),
        ).toFloat()
        siderealCalculator.fillEqToHorizontalMatrix(
            epochMillis = nowMillis,
            latDeg = observer.latDeg,
            lonDeg = observer.lonDeg,
            outMatrix = eqToHorMatrix,
        )
        val moon = lunarPlanetaryCalculator.evaluateMoon(nowMillis)
        val planets = if (config.planetsEnabled) {
            lunarPlanetaryCalculator.evaluatePlanets(nowMillis)
        } else {
            emptyList()
        }
        val marsState = marsCalculator.evaluate(
            epochMillis = nowMillis,
            timeZoneOffsetMillis = cachedTzOffsetMillis,
            dtSec = dtSec,
            config = config,
            tiltRollDeg = tiltRollDeg,
            isBatterySaver = batterySaverActive,
        )
        val areocentricPlanets = if (config.marsSolarPlanetsEnabled) {
            lunarPlanetaryCalculator.evaluateAreocentricPlanets(nowMillis)
        } else {
            emptyList()
        }

        return WallpaperFrameContext(
            config = config,
            solar = solarState,
            parallax = parallaxState,
            celestial = CelestialFrameState(
                observer = observer,
                gmstRad = gmstRad,
                lmstRad = lmstRad,
                eqToHorizontalMatrix = eqToHorMatrix,
                moon = moon,
                planets = planets,
                areocentricPlanets = areocentricPlanets,
                marsState = marsState,
            ),
            isLockScreen = lockScreen,
            elapsedTimeSec = elapsedSec,
            isBatterySaver = batterySaverActive,
        )
    }

    private fun resolveObserverCached(
        config: WallpaperConfig,
        tzId: String,
        tzOffsetMillis: Int,
    ): ObserverGeoCoord {
        if (config === cachedObserverInputConfig &&
            tzId == cachedObserverInputTzId &&
            tzOffsetMillis == cachedObserverInputTzOffset
        ) {
            return cachedObserverCoord
        }
        return ObserverLocationEstimator.resolveObserver(config, tzId, tzOffsetMillis)
            .also { resolved ->
                cachedObserverInputConfig = config
                cachedObserverInputTzId = tzId
                cachedObserverInputTzOffset = tzOffsetMillis
                cachedObserverCoord = resolved
            }
    }

    private fun resolveSolarConfigCached(
        config: WallpaperConfig,
        observerLonDeg: Float,
    ): WallpaperConfig {
        if (config.customLongitudeDeg != null) {
            return config
        }
        if (config === cachedSolarInputConfig && observerLonDeg == cachedSolarInputLonDeg) {
            return cachedEffectiveSolarConfig
        }
        return config.copy(customLongitudeDeg = observerLonDeg).also { copied ->
            cachedSolarInputConfig = config
            cachedSolarInputLonDeg = observerLonDeg
            cachedEffectiveSolarConfig = copied
        }
    }

    private fun registerPowerSaveReceiver() {
        if (powerReceiverRegistered) return
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(
                    powerSaveReceiver,
                    filter,
                    Context.RECEIVER_NOT_EXPORTED,
                )
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(powerSaveReceiver, filter)
            }
            powerReceiverRegistered = true
        }
    }

    private fun unregisterPowerSaveReceiver() {
        if (!powerReceiverRegistered) return
        powerReceiverRegistered = false
        runCatching {
            appContext.unregisterReceiver(powerSaveReceiver)
        }
    }

    companion object {
        private const val TAG = "EarthWallpaper"
        private const val BATTERY_SAVER_FPS_CAP: Int = 30
        private const val TZ_REFRESH_INTERVAL_MS: Long = 1_000L
    }
}
