package com.ecosystem.earthwallpaper.wallpaper

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.app.wallpaper.WallpaperDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import androidx.annotation.ColorInt
import androidx.annotation.RequiresApi
import com.ecosystem.earthwallpaper.clouds.CloudSyncCoordinator
import com.ecosystem.earthwallpaper.astronomy.LunarAndPlanetaryCalculator
import com.ecosystem.earthwallpaper.astronomy.MarsAstronomyCalculator
import com.ecosystem.earthwallpaper.astronomy.ObserverLocationEstimator
import com.ecosystem.earthwallpaper.astronomy.SiderealTimeCalculator
import com.ecosystem.earthwallpaper.astronomy.SolarPositionCalculator
import com.ecosystem.earthwallpaper.astronomy.StarCatalogLoader
import com.ecosystem.earthwallpaper.gl.KtxTextureLoader
import com.ecosystem.earthwallpaper.gl.RenderLoopThread
import com.ecosystem.earthwallpaper.model.CelestialFrameState
import com.ecosystem.earthwallpaper.model.ObserverGeoCoord
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.rovers.RoverSyncCoordinator
import com.ecosystem.earthwallpaper.satellites.TleRepository
import com.ecosystem.earthwallpaper.sensors.ParallaxSensorController
import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.DataStoreSettingsRepository
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WallpaperMode
import com.ecosystem.earthwallpaper.settings.WallpaperSettingsSource
import java.util.TimeZone
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android 16 (API 36) + Samsung One UI 8.0 3D Earth, Planetarium & Moon Live Wallpaper Service.
 *
 * Strictly isolates every [EarthEngine] instance (zero static single-Engine state) so active
 * Home/Lock wallpaper engines and system preview engines run concurrently without sharing
 * EGL contexts, GL handles, sensor listeners, ephemeris state, or mutable coroutine scopes.
 */
class EarthWallpaperService : WallpaperService() {

    private val settingsRepository: WallpaperSettingsSource by lazy {
        DataStoreSettingsRepository(applicationContext)
    }

    override fun onCreateEngine(): Engine = EarthEngine()

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    override fun onCreateEngine(description: WallpaperDescription): Engine = EarthEngine()

    private inner class EarthEngine : Engine() {

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val cloudCoordinator = CloudSyncCoordinator.getInstance(applicationContext)
        private val roverCoordinator = RoverSyncCoordinator.getInstance(applicationContext)
        private val tleRepository = TleRepository.getInstance(applicationContext)
        private val engineTag: String = "wallpaper-${System.identityHashCode(this)}"
        private val powerManager: PowerManager? =
            applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        private val solarCalculator = SolarPositionCalculator()
        private val marsCalculator = MarsAstronomyCalculator()
        private val siderealCalculator = SiderealTimeCalculator()
        private val lunarPlanetaryCalculator = LunarAndPlanetaryCalculator()
        private val sensorController = ParallaxSensorController(applicationContext)

        // Owned by this Engine and mutated exclusively on its GL HandlerThread (0 allocs at 60 FPS)
        private val eqToHorMatrix = FloatArray(16)

        @Volatile
        private var latestConfig: WallpaperConfig = WallpaperConfig()

        @Volatile
        private var engineVisible: Boolean = false

        @Volatile
        private var batterySaverActive: Boolean = false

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

        // Strong reference prevents premature GC of settings collector during Engine lifetime
        private var configCollectorJob: Job? = null
        private var powerReceiverRegistered: Boolean = false

        private val renderLoop = RenderLoopThread(
            context = applicationContext,
            initialConfig = latestConfig,
            loadTextureBundle = KtxTextureLoader::loadBundle,
            deleteTextureBundle = KtxTextureLoader::deleteBundle,
            loadSingleKtxTexture = KtxTextureLoader::loadTexture,
            starCatalogProvider = StarCatalogLoader,
            cloudStateSource = cloudCoordinator,
            roverStateSource = roverCoordinator,
            orbitalTleSource = tleRepository,
            frameContextProvider = ::provideFrameContext,
        )

        private val powerSaveReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                    applyBatterySaverState(powerManager?.isPowerSaveMode == true)
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setOffsetNotificationsEnabled(true)
            setTouchEventsEnabled(false)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                updateLockScreenFlag(wallpaperFlags)
            }

            applyBatterySaverState(powerManager?.isPowerSaveMode == true)
            registerPowerSaveReceiver()

            var lastNotifiedMode: WallpaperMode = latestConfig.wallpaperMode
            var lastNotifiedCloudMode: CloudMode = latestConfig.cloudMode
            configCollectorJob = scope.launch {
                settingsRepository.configFlow.collect { newConfig ->
                    val sanitized = newConfig.sanitized()
                    val modeChanged = sanitized.wallpaperMode != lastNotifiedMode ||
                        sanitized.cloudMode != lastNotifiedCloudMode
                    lastNotifiedMode = sanitized.wallpaperMode
                    lastNotifiedCloudMode = sanitized.cloudMode
                    latestConfig = sanitized
                    renderLoop.setConfig(sanitized)
                    cloudCoordinator.onConfigUpdated(sanitized)
                    roverCoordinator.onConfigUpdated(sanitized)
                    tleRepository.onConfigUpdated(sanitized)
                    syncSensors()
                    if (modeChanged) {
                        runCatching { notifyColorsChanged() }
                    }
                }
            }
        }

        @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        override fun onWallpaperFlagsChanged(which: Int) {
            super.onWallpaperFlagsChanged(which)
            updateLockScreenFlag(which)
        }

        override fun onComputeColors(): WallpaperColors {
            // Int ARGB only: Color.valueOf(Long) is @ColorLong and throws on a raw 0xFF... literal
            val primary = Color.valueOf(COLOR_SPACE_OLED_BLACK_ARGB)
            return when (latestConfig.wallpaperMode) {
                WallpaperMode.EARTH -> WallpaperColors(
                    primary,
                    Color.valueOf(COLOR_TERMINATOR_AMBER_ARGB),
                    Color.valueOf(COLOR_SLATE_OCEAN_ARGB),
                )
                WallpaperMode.STARRY_SKY -> WallpaperColors(
                    primary,
                    Color.valueOf(COLOR_STARLIGHT_BLUE_ARGB),
                    Color.valueOf(COLOR_NEBULA_VIOLET_ARGB),
                )
                WallpaperMode.EARTH_MOON_SPACE -> WallpaperColors(
                    primary,
                    Color.valueOf(COLOR_TERMINATOR_AMBER_ARGB),
                    Color.valueOf(COLOR_LUNAR_SILVER_ARGB),
                )
                WallpaperMode.MARS -> WallpaperColors(
                    primary,
                    Color.valueOf(COLOR_MARS_RUST_ARGB),
                    Color.valueOf(COLOR_TERMINATOR_AMBER_ARGB),
                )
            }
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int,
        ) {
            super.onOffsetsChanged(
                xOffset,
                yOffset,
                xOffsetStep,
                yOffsetStep,
                xPixelOffset,
                yPixelOffset,
            )
            sensorController.setLauncherOffset(xOffset)
        }

        @RequiresApi(Build.VERSION_CODES.R)
        override fun onZoomChanged(zoom: Float) {
            super.onZoomChanged(zoom)
            sensorController.setLauncherZoom(zoom)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            runCatching {
                val surface = holder.surface
                if (surface == null || !surface.isValid) {
                    return
                }
                val frame = holder.surfaceFrame
                val width = frame?.width() ?: 0
                val height = frame?.height() ?: 0
                renderLoop.onSurfaceAvailable(surface, width, height)
            }.onFailure { t ->
                Log.w(TAG, "Ignored transient surface error in onSurfaceCreated", t)
            }
        }

        override fun onSurfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int,
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            runCatching {
                val surface = holder.surface
                if (width <= 0 || height <= 0 || surface == null || !surface.isValid) {
                    renderLoop.onSurfaceChanged(0, 0)
                    return
                }
                renderLoop.onSurfaceChanged(surface, width, height)
            }.onFailure { t ->
                Log.w(TAG, "Ignored transient surface error in onSurfaceChanged", t)
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            runCatching {
                renderLoop.onSurfaceDestroyed()
            }.onFailure { t ->
                Log.w(TAG, "Cleanup warning in onSurfaceDestroyed", t)
            }
            super.onSurfaceDestroyed(holder)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            engineVisible = visible
            cloudCoordinator.onEngineVisibilityChanged(engineTag, visible)
            roverCoordinator.onEngineVisibilityChanged(engineTag, visible)
            tleRepository.onEngineVisibilityChanged(engineTag, visible)
            if (visible) {
                val currentPowerSave = powerManager?.isPowerSaveMode == true
                if (currentPowerSave != batterySaverActive) {
                    batterySaverActive = currentPowerSave
                    renderLoop.setBatterySaverActive(currentPowerSave)
                }
                sensorController.resetGrip()
            } else {
                sensorController.stop()
            }
            renderLoop.setVisible(visible)
            syncSensors()
        }

        override fun onDestroy() {
            engineVisible = false
            cloudCoordinator.onEngineVisibilityChanged(engineTag, false)
            roverCoordinator.onEngineVisibilityChanged(engineTag, false)
            tleRepository.onEngineVisibilityChanged(engineTag, false)
            configCollectorJob?.cancel()
            configCollectorJob = null
            scope.cancel()
            unregisterPowerSaveReceiver()
            sensorController.stop()
            renderLoop.release()
            super.onDestroy()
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

        private fun updateLockScreenFlag(which: Int) {
            renderLoop.setLockScreen(which == WallpaperManager.FLAG_LOCK)
        }

        private fun applyBatterySaverState(active: Boolean) {
            batterySaverActive = active
            renderLoop.setBatterySaverActive(active)
            syncSensors()
        }

        private fun syncSensors() {
            val config = latestConfig
            val effectiveFps = if (batterySaverActive) {
                minOf(config.fpsTarget.fps, BATTERY_SAVER_FPS_CAP)
            } else {
                config.fpsTarget.fps
            }
            sensorController.syncSensorState(
                visible = engineVisible,
                config = config,
                effectiveFps = effectiveFps,
            )
        }

        private fun registerPowerSaveReceiver() {
            if (powerReceiverRegistered) return
            val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    this@EarthWallpaperService.registerReceiver(
                        powerSaveReceiver,
                        filter,
                        Context.RECEIVER_NOT_EXPORTED,
                    )
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    this@EarthWallpaperService.registerReceiver(powerSaveReceiver, filter)
                }
                powerReceiverRegistered = true
            }.onFailure { t ->
                Log.w(TAG, "Failed to register ACTION_POWER_SAVE_MODE_CHANGED receiver", t)
            }
        }

        private fun unregisterPowerSaveReceiver() {
            if (!powerReceiverRegistered) return
            powerReceiverRegistered = false
            runCatching {
                this@EarthWallpaperService.unregisterReceiver(powerSaveReceiver)
            }
        }
    }

    companion object {
        private const val TAG = "EarthWallpaper"
        private const val BATTERY_SAVER_FPS_CAP: Int = 30
        private const val TZ_REFRESH_INTERVAL_MS: Long = 1_000L

        // Pure OLED #000000 background + mode-adaptive accents for Material You / Samsung One UI 8.0
        @ColorInt private const val COLOR_SPACE_OLED_BLACK_ARGB: Int = 0xFF000000.toInt()
        @ColorInt private const val COLOR_TERMINATOR_AMBER_ARGB: Int = 0xFFE5A94E.toInt()
        @ColorInt private const val COLOR_SLATE_OCEAN_ARGB: Int = 0xFF2B4C6F.toInt()
        @ColorInt private const val COLOR_MARS_RUST_ARGB: Int = 0xFFC95B34.toInt()
        @ColorInt private const val COLOR_STARLIGHT_BLUE_ARGB: Int = 0xFFB8D4FF.toInt()
        @ColorInt private const val COLOR_NEBULA_VIOLET_ARGB: Int = 0xFF7C5CFA.toInt()
        @ColorInt private const val COLOR_LUNAR_SILVER_ARGB: Int = 0xFFD6DCE5.toInt()
    }
}
