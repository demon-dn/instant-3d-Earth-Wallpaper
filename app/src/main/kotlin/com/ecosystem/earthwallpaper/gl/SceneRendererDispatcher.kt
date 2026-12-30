package com.ecosystem.earthwallpaper.gl

import android.content.Context
import com.ecosystem.earthwallpaper.clouds.CloudStateSource
import com.ecosystem.earthwallpaper.clouds.LightningSystem
import com.ecosystem.earthwallpaper.clouds.NoOpCloudStateSource
import com.ecosystem.earthwallpaper.model.EmptyStarCatalogProvider
import com.ecosystem.earthwallpaper.model.GlTextureBundle
import com.ecosystem.earthwallpaper.model.StarCatalogProvider
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.rovers.NoOpRoverStateSource
import com.ecosystem.earthwallpaper.rovers.RoverStateSource
import com.ecosystem.earthwallpaper.satellites.NoOpOrbitalTleSource
import com.ecosystem.earthwallpaper.satellites.OrbitalTleSource
import com.ecosystem.earthwallpaper.satellites.Sgp4OrbitalPropagatorEngine
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WallpaperMode

/**
 * Hot-swaps the active [SceneRenderer] across all 4 wallpaper modes on the GL thread
 * without restarting the wallpaper service, aggressively freeing inactive modes' heavy VRAM
 * (including Earth's ~42 MB 4K KTX textures when entering `STARRY_SKY` or `MARS`, and Mars
 * textures when leaving `MARS`) to stay well under Samsung One UI 8.0 / OEM LMK budgets.
 */
class SceneRendererDispatcher(
    context: Context,
    loadTextureBundle: (Context, Int) -> GlTextureBundle,
    deleteTextureBundle: (GlTextureBundle) -> Unit,
    loadSingleKtxTexture: (Context, String, Int, Int) -> Int,
    starCatalogProvider: StarCatalogProvider = EmptyStarCatalogProvider,
    cloudStateSource: CloudStateSource = NoOpCloudStateSource,
    cloudLayerSuiteFactory: CloudLayerSuiteFactory = NoOpCloudLayerSuiteFactory,
    roverStateSource: RoverStateSource = NoOpRoverStateSource,
    orbitalTleSource: OrbitalTleSource = NoOpOrbitalTleSource,
) : SceneRenderer {

    private val appContext: Context = context.applicationContext

    private val earthRenderer = EarthRenderer(
        context = appContext,
        loadTextureBundle = loadTextureBundle,
        deleteTextureBundle = deleteTextureBundle,
        cloudStateSource = cloudStateSource,
        cloudLayerSuiteFactory = cloudLayerSuiteFactory,
        skyBackdrop = StarfieldBackdropAdapter(
            context = appContext,
            starCatalogProvider = starCatalogProvider,
            loadSingleKtxTexture = loadSingleKtxTexture,
        ),
        orbitalOverlayLayer = OrbitalSatellitesLayer(
            context = appContext,
            tleSource = orbitalTleSource,
            propagatorEngine = Sgp4OrbitalPropagatorEngine,
        ),
        lightningSimulation = LightningSystem(),
    )

    private val planetariumRenderer = StarfieldRenderer(
        context = appContext,
        renderSpace = SkyRenderSpace.HORIZONTAL_PLANETARIUM,
        starCatalogProvider = starCatalogProvider,
        loadSingleKtxTexture = loadSingleKtxTexture,
    )

    private val compositeRenderer = CompositeEarthMoonRenderer(
        context = appContext,
        loadTextureBundle = loadTextureBundle,
        deleteTextureBundle = deleteTextureBundle,
        loadSingleKtxTexture = loadSingleKtxTexture,
        starCatalogProvider = starCatalogProvider,
        sharedEarthRenderer = earthRenderer,
    )

    private val marsRenderer = MarsRenderer(
        context = appContext,
        loadSingleKtxTexture = loadSingleKtxTexture,
        skyBackdrop = StarfieldBackdropAdapter(
            context = appContext,
            starCatalogProvider = starCatalogProvider,
            loadSingleKtxTexture = loadSingleKtxTexture,
        ),
        roverOverlayLayer = RoverMarkersLayer(
            context = appContext,
            roverSource = roverStateSource,
        ),
    )

    private var activeMode: WallpaperMode? = null
    private var viewportWidth: Int = 0
    private var viewportHeight: Int = 0

    override fun onSurfaceChanged(width: Int, height: Int) {
        viewportWidth = width
        viewportHeight = height
        rendererFor(activeMode ?: WallpaperMode.EARTH).onSurfaceChanged(width, height)
    }

    override fun drawFrame(frame: WallpaperFrameContext) {
        if (viewportWidth <= 0 || viewportHeight <= 0) return

        val targetMode = frame.config.wallpaperMode
        if (activeMode != targetMode) {
            switchToModeOnGlThread(targetMode)
        }

        rendererFor(targetMode).drawFrame(frame)
    }

    /**
     * Invoked on the GL thread when settings change so inactive heavy textures are evicted
     * immediately even if the Engine is currently paused behind `SettingsActivity`.
     */
    fun onConfigChangedOnGlThread(newConfig: WallpaperConfig, isVisibleWithSurface: Boolean) {
        val targetMode = newConfig.wallpaperMode
        if (activeMode != null && activeMode != targetMode) {
            switchToModeOnGlThread(targetMode)
        }
        earthRenderer.onConfigChangedOnGlThread(newConfig)
        if (isVisibleWithSurface &&
            (targetMode == WallpaperMode.EARTH || targetMode == WallpaperMode.EARTH_MOON_SPACE)
        ) {
            earthRenderer.ensureResourcesLoaded(newConfig.textureQuality.mipSkip)
        }
    }

    private fun switchToModeOnGlThread(targetMode: WallpaperMode) {
        when (targetMode) {
            WallpaperMode.STARRY_SKY -> {
                // Free ~42 MB Earth 4K textures + Mars + Moon/Mode-3 sky attachments before loading planetarium
                marsRenderer.release(contextLost = false)
                compositeRenderer.releaseSpaceAttachmentsOnly(contextLost = false)
                earthRenderer.releaseTexturesOnly()
            }
            WallpaperMode.EARTH -> {
                // Free Mars, Milky Way, Moon, star VBO, and label atlas; keep warm Earth textures if resident
                marsRenderer.release(contextLost = false)
                planetariumRenderer.release(contextLost = false)
                compositeRenderer.releaseSpaceAttachmentsOnly(contextLost = false)
            }
            WallpaperMode.EARTH_MOON_SPACE -> {
                // Free Mars, Mode-2 planetarium attachments and Mode-1 star backdrop; reuse shared EarthRenderer
                marsRenderer.release(contextLost = false)
                planetariumRenderer.release(contextLost = false)
                earthRenderer.releaseSkyBackdrop()
            }
            WallpaperMode.MARS -> {
                // Immediately free Earth, composite, and planetarium GPU resources when entering Mars mode
                planetariumRenderer.release(contextLost = false)
                compositeRenderer.releaseSpaceAttachmentsOnly(contextLost = false)
                earthRenderer.release(contextLost = false)
            }
        }

        activeMode = targetMode
        if (viewportWidth > 0 && viewportHeight > 0) {
            rendererFor(targetMode).onSurfaceChanged(viewportWidth, viewportHeight)
        }
    }

    override fun release(contextLost: Boolean) {
        marsRenderer.release(contextLost)
        planetariumRenderer.release(contextLost)
        compositeRenderer.releaseSpaceAttachmentsOnly(contextLost)
        earthRenderer.release(contextLost)
        activeMode = null
    }

    private fun rendererFor(mode: WallpaperMode): SceneRenderer = when (mode) {
        WallpaperMode.EARTH -> earthRenderer
        WallpaperMode.STARRY_SKY -> planetariumRenderer
        WallpaperMode.EARTH_MOON_SPACE -> compositeRenderer
        WallpaperMode.MARS -> marsRenderer
    }
}
