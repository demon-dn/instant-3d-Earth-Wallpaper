package com.ecosystem.earthwallpaper.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ecosystem.earthwallpaper.clouds.CloudStateSource
import com.ecosystem.earthwallpaper.clouds.NoOpCloudStateSource
import com.ecosystem.earthwallpaper.clouds.ProCloudStatus
import com.ecosystem.earthwallpaper.settings.CameraAnchor
import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.CloudQuality
import com.ecosystem.earthwallpaper.settings.EarthPositionPreset
import com.ecosystem.earthwallpaper.settings.FpsTarget
import com.ecosystem.earthwallpaper.settings.MoonOrbitScale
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
) : ViewModel() {

    constructor(settingsSource: WallpaperSettingsSource) : this(settingsSource, NoOpCloudStateSource)

    val proCloudStatus: StateFlow<ProCloudStatus> = cloudStateSource.statusFlow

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
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                return SettingsViewModel(settingsSource, cloudStateSource) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
