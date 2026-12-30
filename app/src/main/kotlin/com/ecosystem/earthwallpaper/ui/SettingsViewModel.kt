package com.ecosystem.earthwallpaper.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ecosystem.earthwallpaper.clouds.CloudStateSource
import com.ecosystem.earthwallpaper.clouds.NoOpCloudStateSource
import com.ecosystem.earthwallpaper.clouds.ProCloudStatus
import com.ecosystem.earthwallpaper.rovers.NoOpRoverStateSource
import com.ecosystem.earthwallpaper.rovers.RoverStateSource
import com.ecosystem.earthwallpaper.rovers.RoverSyncStatus
import com.ecosystem.earthwallpaper.satellites.NoOpOrbitalTleSource
import com.ecosystem.earthwallpaper.satellites.OrbitalTleSource
import com.ecosystem.earthwallpaper.satellites.TleSyncStatus
import com.ecosystem.earthwallpaper.settings.CameraAnchor
import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.CloudQuality
import com.ecosystem.earthwallpaper.settings.EarthPositionPreset
import com.ecosystem.earthwallpaper.settings.FpsTarget
import com.ecosystem.earthwallpaper.settings.LightningFlashSizePreset
import com.ecosystem.earthwallpaper.settings.LightningIntensityPreset
import com.ecosystem.earthwallpaper.settings.MoonOrbitScale
import com.ecosystem.earthwallpaper.settings.OrbitStationSizePreset
import com.ecosystem.earthwallpaper.settings.ProCloudSource
import com.ecosystem.earthwallpaper.settings.StarCatalogTier
import com.ecosystem.earthwallpaper.settings.SyncMode
import com.ecosystem.earthwallpaper.settings.TextureQuality
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WallpaperMode
import com.ecosystem.earthwallpaper.settings.WallpaperSettingsSource
import com.ecosystem.earthwallpaper.settings.WowLabelMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsSource: WallpaperSettingsSource,
    private val cloudStateSource: CloudStateSource = NoOpCloudStateSource,
    private val roverStateSource: RoverStateSource = NoOpRoverStateSource,
    private val orbitalTleSource: OrbitalTleSource = NoOpOrbitalTleSource,
) : ViewModel() {

    constructor(settingsSource: WallpaperSettingsSource) : this(
        settingsSource = settingsSource,
        cloudStateSource = NoOpCloudStateSource,
        roverStateSource = NoOpRoverStateSource,
    )

    val proCloudStatus: StateFlow<ProCloudStatus> = cloudStateSource.statusFlow

    val roverSyncStatus: StateFlow<RoverSyncStatus> = roverStateSource.statusFlow

    val tleSyncStatus: StateFlow<TleSyncStatus> = orbitalTleSource.statusFlow

    val config: StateFlow<WallpaperConfig> = settingsSource.configFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = WallpaperConfig(),
    )

    fun setWallpaperMode(mode: WallpaperMode) {
        updateConfig { it.copy(wallpaperMode = mode) }
    }

    fun setSyncMode(mode: SyncMode) {
        updateConfig { it.copy(syncMode = mode) }
    }

    fun setCameraAnchor(anchor: CameraAnchor) {
        updateConfig { it.copy(cameraAnchor = anchor) }
    }

    fun setCustomLatitude(latitudeDeg: Float) {
        updateConfig { it.copy(customLatitudeDeg = latitudeDeg) }
    }

    fun setCustomLongitude(longitudeDeg: Float) {
        updateConfig { it.copy(customLongitudeDeg = longitudeDeg) }
    }

    fun setObserverCoordinates(latitudeDeg: Float, longitudeDeg: Float) {
        updateConfig {
            it.copy(
                customLatitudeDeg = latitudeDeg,
                customLongitudeDeg = longitudeDeg,
            )
        }
    }

    fun resetObserverCoordinates() {
        updateConfig {
            it.copy(
                customLatitudeDeg = null,
                customLongitudeDeg = null,
            )
        }
    }

    fun resetLongitudeToTimezone() {
        updateConfig { it.copy(customLongitudeDeg = null) }
    }

    fun setDecorativeSpeed(speedMultiplier: Float) {
        updateConfig { it.copy(decorativeSpeedMultiplier = speedMultiplier) }
    }

    fun setDecorativeTiltSpinEnabled(enabled: Boolean) {
        updateConfig { it.copy(decorativeTiltSpinEnabled = enabled) }
    }

    fun setParallaxStrength(strengthDeg: Float) {
        updateConfig { it.copy(parallaxStrengthDeg = strengthDeg) }
    }

    fun setParallaxAutoCenter(enabled: Boolean) {
        updateConfig { it.copy(autoCenterEnabled = enabled) }
    }

    fun setLauncherSwipeParallax(enabled: Boolean) {
        updateConfig { it.copy(launcherSwipeParallax = enabled) }
    }

    fun setTextureQuality(quality: TextureQuality) {
        updateConfig { it.copy(textureQuality = quality) }
    }

    fun setCloudQuality(quality: CloudQuality) {
        updateConfig { it.copy(cloudQuality = quality) }
    }

    fun setFpsTarget(fpsTarget: FpsTarget) {
        updateConfig { it.copy(fpsTarget = fpsTarget) }
    }

    fun setStarCatalogTier(tier: StarCatalogTier) {
        updateConfig { it.copy(starCatalogTier = tier) }
    }

    fun setStarBloomEnabled(enabled: Boolean) {
        updateConfig { it.copy(starBloomEnabled = enabled) }
    }

    fun setMilkyWayEnabled(enabled: Boolean) {
        updateConfig { it.copy(milkyWayEnabled = enabled) }
    }

    fun setPlanetsEnabled(enabled: Boolean) {
        updateConfig { it.copy(planetsEnabled = enabled) }
    }

    fun setWowLayerEnabled(enabled: Boolean) {
        updateConfig { it.copy(wowLayerEnabled = enabled) }
    }

    fun setWowLabelsEnabled(enabled: Boolean) {
        updateConfig { it.copy(wowLabelsEnabled = enabled) }
    }

    fun setWowLabelMode(mode: WowLabelMode) {
        updateConfig { it.copy(wowLabelMode = mode) }
    }

    fun setWowScaleMultiplier(scaleMultiplier: Float) {
        updateConfig { it.copy(wowScaleMultiplier = scaleMultiplier) }
    }

    fun setMoonOrbitScale(scale: MoonOrbitScale) {
        updateConfig { it.copy(moonOrbitScale = scale) }
    }

    /** `PRO_SATELLITE` is ignored without consent; the UI opens the consent dialog instead. */
    fun setCloudMode(mode: CloudMode) {
        updateConfig { cfg ->
            if (mode == CloudMode.PRO_SATELLITE && !cfg.proCloudNetworkConsentGranted) {
                cfg
            } else {
                cfg.copy(cloudMode = mode)
            }
        }
    }

    fun grantProCloudNetworkConsentAndEnable() {
        viewModelScope.launch {
            settingsSource.update {
                it.copy(proCloudNetworkConsentGranted = true, cloudMode = CloudMode.PRO_SATELLITE)
            }
            cloudStateSource.refreshNow(force = true)
        }
    }

    fun revokeProCloudNetworkConsent() {
        updateConfig {
            it.copy(
                proCloudNetworkConsentGranted = false,
                cloudMode = if (it.cloudMode == CloudMode.PRO_SATELLITE) CloudMode.BASIC_PROCEDURAL else it.cloudMode,
            )
        }
    }

    fun setCloudCoverage(coverage: Float) {
        updateConfig { it.copy(cloudCoverage = coverage) }
    }

    fun setCloudSpeed(speedMultiplier: Float) {
        updateConfig { it.copy(cloudSpeedMultiplier = speedMultiplier) }
    }

    fun setCloudShadowsEnabled(enabled: Boolean) {
        updateConfig { it.copy(cloudShadowsEnabled = enabled) }
    }

    fun setProCloudSource(source: ProCloudSource) {
        updateConfig { it.copy(proCloudSource = source) }
    }

    fun refreshProCloudsNow() {
        cloudStateSource.refreshNow(force = true)
    }

    /** Manual scale always disables the automatic `120 %` cloud scale. */
    fun setEarthScalePercent(percent: Int) {
        updateConfig {
            it.copy(
                earthScalePercent = percent.coerceIn(
                    WallpaperConfig.MIN_EARTH_SCALE_PERCENT,
                    WallpaperConfig.MAX_EARTH_SCALE_PERCENT,
                ),
                earthCloudAutoScaleEnabled = false,
            )
        }
    }

    fun restoreEarthCloudAutoScale() {
        updateConfig { it.copy(earthCloudAutoScaleEnabled = true) }
    }

    fun setCloudDynamicsEnabled(enabled: Boolean) {
        updateConfig { it.copy(cloudDynamicsEnabled = enabled) }
    }

    fun setCloudStormCloudsEnabled(enabled: Boolean) {
        updateConfig { it.copy(cloudStormCloudsEnabled = enabled) }
    }

    fun setCloudLightningEnabled(enabled: Boolean) {
        updateConfig { it.copy(cloudLightningEnabled = enabled) }
    }

    fun setCloudLightningIntensityPreset(preset: LightningIntensityPreset) {
        updateConfig { it.copy(cloudLightningIntensityPreset = preset) }
    }

    fun setCloudLightningSizePreset(preset: LightningFlashSizePreset) {
        updateConfig { it.copy(cloudLightningSizePreset = preset) }
    }

    fun setCloudLightningBranchingEnabled(enabled: Boolean) {
        updateConfig { it.copy(cloudLightningBranchingEnabled = enabled) }
    }

    fun setCloudLightningCloudGlowEnabled(enabled: Boolean) {
        updateConfig { it.copy(cloudLightningCloudGlowEnabled = enabled) }
    }

    fun setCloudLightningFallbackRandomEnabled(enabled: Boolean) {
        updateConfig { it.copy(cloudLightningFallbackRandomEnabled = enabled) }
    }

    fun setEarthMoonScalePercent(percent: Int) {
        updateConfig {
            it.copy(
                earthMoonScalePercent = percent.coerceIn(
                    WallpaperConfig.MIN_EARTH_MOON_SCALE_PERCENT,
                    WallpaperConfig.MAX_EARTH_MOON_SCALE_PERCENT,
                ),
            )
        }
    }

    fun setEarthPositionPreset(preset: EarthPositionPreset) {
        updateConfig { it.copy(earthOffsetX = preset.offsetX, earthOffsetY = preset.offsetY) }
    }

    fun setEarthOffsetX(offsetX: Float) {
        updateConfig { it.copy(earthOffsetX = offsetX) }
    }

    fun setEarthOffsetY(offsetY: Float) {
        updateConfig { it.copy(earthOffsetY = offsetY) }
    }

    fun setMoonEnabled(enabled: Boolean) {
        updateConfig { it.copy(moonEnabled = enabled) }
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        updateConfig { it.copy(dynamicColorEnabled = enabled) }
    }

    // Revision 1000 — isolated Mars mode setters (never mutates Earth/Cloud/Moon/Star keys)

    fun setMarsScalePercent(percent: Int) {
        updateConfig {
            it.copy(
                marsScalePercent = percent.coerceIn(
                    WallpaperConfig.MIN_MARS_SCALE_PERCENT,
                    WallpaperConfig.MAX_MARS_SCALE_PERCENT,
                ),
            )
        }
    }

    fun setMarsPositionPreset(preset: EarthPositionPreset) {
        updateConfig { it.copy(marsOffsetX = preset.offsetX, marsOffsetY = preset.offsetY) }
    }

    fun setMarsOffsetX(offsetX: Float) {
        updateConfig {
            it.copy(
                marsOffsetX = offsetX.coerceIn(
                    WallpaperConfig.MIN_MARS_OFFSET,
                    WallpaperConfig.MAX_MARS_OFFSET,
                ),
            )
        }
    }

    fun setMarsOffsetY(offsetY: Float) {
        updateConfig {
            it.copy(
                marsOffsetY = offsetY.coerceIn(
                    WallpaperConfig.MIN_MARS_OFFSET,
                    WallpaperConfig.MAX_MARS_OFFSET,
                ),
            )
        }
    }

    fun setMarsSyncMode(mode: SyncMode) {
        updateConfig { it.copy(marsSyncMode = mode) }
    }

    fun setMarsCameraAnchor(anchor: CameraAnchor) {
        updateConfig { it.copy(marsCameraAnchor = anchor) }
    }

    fun setMarsCustomLongitude(longitudeDeg: Float) {
        updateConfig {
            it.copy(
                marsCustomLongitudeDeg = longitudeDeg.coerceIn(
                    WallpaperConfig.MIN_LONGITUDE_DEG,
                    WallpaperConfig.MAX_LONGITUDE_DEG,
                ),
            )
        }
    }

    fun resetMarsCustomLongitude() {
        updateConfig { it.copy(marsCustomLongitudeDeg = null) }
    }

    fun setMarsDecorativeSpeed(speedMultiplier: Float) {
        updateConfig {
            it.copy(
                marsDecorativeSpeedMultiplier = speedMultiplier.coerceIn(
                    WallpaperConfig.MIN_DECORATIVE_SPEED,
                    WallpaperConfig.MAX_DECORATIVE_SPEED,
                ),
            )
        }
    }

    fun setMarsDecorativeTiltSpinEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsDecorativeTiltSpinEnabled = enabled) }
    }

    fun setMarsOlympusHighlightEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsOlympusHighlightEnabled = enabled) }
    }

    fun setMarsMoonsEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsMoonsEnabled = enabled) }
    }

    fun setMarsMoonsScaleMultiplier(scaleMultiplier: Float) {
        updateConfig {
            it.copy(
                marsMoonsScaleMultiplier = scaleMultiplier.coerceIn(
                    WallpaperConfig.MIN_MARS_MOONS_SCALE,
                    WallpaperConfig.MAX_MARS_MOONS_SCALE,
                ),
            )
        }
    }

    fun setMarsOrbitLinesEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsOrbitLinesEnabled = enabled) }
    }

    fun setMarsMoonLabelsEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsMoonLabelsEnabled = enabled) }
    }

    fun setMarsRoversEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsRoversEnabled = enabled) }
    }

    fun setMarsRoverLabelsEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsRoverLabelsEnabled = enabled) }
    }

    fun setMarsRoverShowLastContactDate(enabled: Boolean) {
        updateConfig { it.copy(marsRoverShowLastContactDate = enabled) }
    }

    fun setMarsRoverShowInactive(showInactive: Boolean) {
        updateConfig { it.copy(marsRoverShowInactive = showInactive) }
    }

    fun setMarsRoverMarkerSize(size: Float) {
        updateConfig {
            it.copy(
                marsRoverMarkerSize = size.coerceIn(
                    WallpaperConfig.MIN_ROVER_MARKER_SIZE,
                    WallpaperConfig.MAX_ROVER_MARKER_SIZE,
                ),
            )
        }
    }

    fun setMarsShowIngenuity(enabled: Boolean) {
        updateConfig { it.copy(marsShowIngenuity = enabled) }
    }

    /** Online rover sync is ignored without explicit consent; UI opens the consent dialog instead. */
    fun setMarsRoverOnlineSyncEnabled(enabled: Boolean) {
        updateConfig { cfg ->
            if (enabled && !cfg.marsRoverNetworkConsentGranted) {
                cfg
            } else {
                cfg.copy(marsRoverOnlineSyncEnabled = enabled)
            }
        }
    }

    fun grantMarsRoverNetworkConsentAndEnable() {
        viewModelScope.launch {
            settingsSource.update {
                it.copy(
                    marsRoverNetworkConsentGranted = true,
                    marsRoverOnlineSyncEnabled = true,
                )
            }
            roverStateSource.requestManualRefresh()
        }
    }

    fun revokeMarsRoverNetworkConsent() {
        updateConfig {
            it.copy(
                marsRoverNetworkConsentGranted = false,
                marsRoverOnlineSyncEnabled = false,
            )
        }
    }

    fun refreshMarsRoversNow() {
        roverStateSource.requestManualRefresh()
    }

    fun setMarsStarCatalogTier(tier: StarCatalogTier) {
        updateConfig { it.copy(marsStarCatalogTier = tier) }
    }

    fun setMarsMilkyWayEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsMilkyWayEnabled = enabled) }
    }

    fun setMarsWowLayerEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsWowLayerEnabled = enabled) }
    }

    fun setMarsWowLabelsEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsWowLabelsEnabled = enabled) }
    }

    fun setMarsWowLabelMode(mode: WowLabelMode) {
        updateConfig { it.copy(marsWowLabelMode = mode) }
    }

    fun setMarsWowScaleMultiplier(scaleMultiplier: Float) {
        updateConfig {
            it.copy(
                marsWowScaleMultiplier = scaleMultiplier.coerceIn(
                    WallpaperConfig.MIN_WOW_SCALE,
                    WallpaperConfig.MAX_WOW_SCALE,
                ),
            )
        }
    }

    fun setMarsSolarPlanetsEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsSolarPlanetsEnabled = enabled) }
    }

    fun setMarsSolarPlanetsScaleMultiplier(scaleMultiplier: Float) {
        updateConfig {
            it.copy(
                marsSolarPlanetsScaleMultiplier = scaleMultiplier.coerceIn(
                    WallpaperConfig.MIN_SOLAR_PLANETS_SCALE,
                    WallpaperConfig.MAX_SOLAR_PLANETS_SCALE,
                ),
            )
        }
    }

    fun setMarsSolarPlanetLabelsEnabled(enabled: Boolean) {
        updateConfig { it.copy(marsSolarPlanetLabelsEnabled = enabled) }
    }

    // Revision 2000 — Earth orbital stations (ISS & Tiangong)

    fun setOrbitShowIss(enabled: Boolean) {
        updateConfig { it.copy(orbitShowIss = enabled) }
    }

    fun setOrbitShowTiangong(enabled: Boolean) {
        updateConfig { it.copy(orbitShowTiangong = enabled) }
    }

    fun setOrbitSpeedMultiplier(speed: Float) {
        updateConfig {
            it.copy(
                orbitSpeedMultiplier = speed.coerceIn(
                    WallpaperConfig.MIN_ORBIT_SPEED,
                    WallpaperConfig.MAX_ORBIT_SPEED,
                ),
            )
        }
    }

    fun setOrbitStationSizePreset(preset: OrbitStationSizePreset) {
        updateConfig { it.copy(orbitStationSizePreset = preset) }
    }

    fun setOrbitLabelsEnabled(enabled: Boolean) {
        updateConfig { it.copy(orbitLabelsEnabled = enabled) }
    }

    /** Online TLE sync is ignored without explicit consent; UI opens the consent dialog instead. */
    fun setOrbitTleAutoUpdateEnabled(enabled: Boolean) {
        updateConfig { cfg ->
            if (enabled && !cfg.orbitTleNetworkConsentGranted) {
                cfg
            } else {
                cfg.copy(orbitTleAutoUpdateEnabled = enabled)
            }
        }
    }

    fun grantOrbitTleNetworkConsentAndEnable() {
        viewModelScope.launch {
            settingsSource.update {
                it.copy(
                    orbitTleNetworkConsentGranted = true,
                    orbitTleAutoUpdateEnabled = true,
                )
            }
            orbitalTleSource.requestManualRefresh()
        }
    }

    fun revokeOrbitTleNetworkConsent() {
        updateConfig {
            it.copy(
                orbitTleNetworkConsentGranted = false,
                orbitTleAutoUpdateEnabled = false,
            )
        }
    }

    fun refreshOrbitTleNow() {
        if (config.value.orbitTleNetworkConsentGranted) {
            orbitalTleSource.requestManualRefresh()
        }
    }

    fun resetAllToDefaults() {
        viewModelScope.launch {
            settingsSource.resetToDefaults()
        }
    }

    private fun updateConfig(transform: (WallpaperConfig) -> WallpaperConfig) {
        viewModelScope.launch {
            settingsSource.update(transform)
        }
    }

    class Factory(
        private val settingsSource: WallpaperSettingsSource,
        private val cloudStateSource: CloudStateSource = NoOpCloudStateSource,
        private val roverStateSource: RoverStateSource = NoOpRoverStateSource,
        private val orbitalTleSource: OrbitalTleSource = NoOpOrbitalTleSource,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                return SettingsViewModel(
                    settingsSource,
                    cloudStateSource,
                    roverStateSource,
                    orbitalTleSource,
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
