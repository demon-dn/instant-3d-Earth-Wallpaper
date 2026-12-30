package com.ecosystem.earthwallpaper.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ecosystem.earthwallpaper.R
import com.ecosystem.earthwallpaper.astronomy.OneShotLocationResolver
import com.ecosystem.earthwallpaper.clouds.CloudSyncCoordinator
import com.ecosystem.earthwallpaper.rovers.RoverSyncCoordinator
import com.ecosystem.earthwallpaper.satellites.TleRepository
import com.ecosystem.earthwallpaper.settings.DataStoreSettingsRepository
import com.ecosystem.earthwallpaper.ui.theme.EarthWallpaperTheme
import com.ecosystem.earthwallpaper.wallpaper.EarthWallpaperService
import kotlinx.coroutines.launch

class SettingsActivity : ComponentActivity() {

    private val settingsRepository by lazy { DataStoreSettingsRepository(applicationContext) }
    private val cloudCoordinator by lazy { CloudSyncCoordinator.getInstance(applicationContext) }
    private val roverCoordinator by lazy { RoverSyncCoordinator.getInstance(applicationContext) }
    private val tleRepository by lazy { TleRepository.getInstance(applicationContext) }

    private val viewModel: SettingsViewModel by viewModels {
        SettingsViewModel.Factory(settingsRepository, cloudCoordinator, roverCoordinator, tleRepository)
    }

    private var locationUiState: LocationUiState by mutableStateOf(LocationUiState.Idle)

    // SettingsActivity extends ComponentActivity directly (no FragmentActivity in hierarchy);
    // transitive fragment:1.0.0 from play-services-basement triggers this FragmentActivity check.
    @SuppressLint("InvalidFragmentVersionForActivityResult")
    private val coarseLocationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            onCoarseLocationPermissionGranted()
        } else {
            locationUiState = LocationUiState.PermissionDenied
            Toast.makeText(
                this,
                R.string.location_status_denied,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        // Keep shared coordinators aware of persisted config even when no wallpaper engine runs.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                settingsRepository.configFlow.collect {
                    val sanitized = it.sanitized()
                    cloudCoordinator.onConfigUpdated(sanitized)
                    roverCoordinator.onConfigUpdated(sanitized)
                    tleRepository.onConfigUpdated(sanitized)
                }
            }
        }

        setContent {
            val config by viewModel.config.collectAsStateWithLifecycle()
            val proCloudStatus by viewModel.proCloudStatus.collectAsStateWithLifecycle()
            val roverSyncStatus by viewModel.roverSyncStatus.collectAsStateWithLifecycle()
            val tleSyncStatus by viewModel.tleSyncStatus.collectAsStateWithLifecycle()

            EarthWallpaperTheme(
                darkTheme = isSystemInDarkTheme(),
                dynamicColor = config.dynamicColorEnabled,
            ) {
                SettingsScreen(
                    config = config,
                    locationUiState = locationUiState,
                    onApplyWallpaper = ::launchLiveWallpaperPicker,
                    onWallpaperModeChange = viewModel::setWallpaperMode,
                    onSyncModeChange = viewModel::setSyncMode,
                    onCameraAnchorChange = viewModel::setCameraAnchor,
                    onCustomLatitudeChange = viewModel::setCustomLatitude,
                    onCustomLongitudeChange = viewModel::setCustomLongitude,
                    onObserverCoordinatesChange = viewModel::setObserverCoordinates,
                    onResetObserverCoordinates = {
                        locationUiState = LocationUiState.Idle
                        viewModel.resetObserverCoordinates()
                    },
                    onRequestOneShotLocation = ::requestOneShotCoarseLocation,
                    onDecorativeSpeedChange = viewModel::setDecorativeSpeed,
                    onDecorativeTiltSpinChange = viewModel::setDecorativeTiltSpinEnabled,
                    onMoonOrbitScaleChange = viewModel::setMoonOrbitScale,
                    onStarCatalogTierChange = viewModel::setStarCatalogTier,
                    onMilkyWayChange = viewModel::setMilkyWayEnabled,
                    onPlanetsChange = viewModel::setPlanetsEnabled,
                    onStarBloomChange = viewModel::setStarBloomEnabled,
                    onWowLayerChange = viewModel::setWowLayerEnabled,
                    onWowLabelsChange = viewModel::setWowLabelsEnabled,
                    onWowLabelModeChange = viewModel::setWowLabelMode,
                    onWowScaleChange = viewModel::setWowScaleMultiplier,
                    onParallaxStrengthChange = viewModel::setParallaxStrength,
                    onAutoCenterChange = viewModel::setParallaxAutoCenter,
                    onLauncherSwipeParallaxChange = viewModel::setLauncherSwipeParallax,
                    onTextureQualityChange = viewModel::setTextureQuality,
                    onFpsTargetChange = viewModel::setFpsTarget,
                    proCloudStatus = proCloudStatus,
                    onSetCloudMode = viewModel::setCloudMode,
                    onCloudCoverageChange = viewModel::setCloudCoverage,
                    onCloudSpeedChange = viewModel::setCloudSpeed,
                    onCloudShadowsChange = viewModel::setCloudShadowsEnabled,
                    onProCloudSourceChange = viewModel::setProCloudSource,
                    onRefreshProClouds = viewModel::refreshProCloudsNow,
                    onGrantProCloudConsent = viewModel::grantProCloudNetworkConsentAndEnable,
                    onRevokeProCloudConsent = viewModel::revokeProCloudNetworkConsent,
                    onEarthScaleChange = viewModel::setEarthScalePercent,
                    onEarthMoonScaleChange = viewModel::setEarthMoonScalePercent,
                    onCloudDynamicsChange = viewModel::setCloudDynamicsEnabled,
                    onCloudStormCloudsChange = viewModel::setCloudStormCloudsEnabled,
                    onCloudLightningChange = viewModel::setCloudLightningEnabled,
                    onCloudLightningIntensityChange = viewModel::setCloudLightningIntensityPreset,
                    onCloudLightningSizeChange = viewModel::setCloudLightningSizePreset,
                    onCloudLightningBranchingChange = viewModel::setCloudLightningBranchingEnabled,
                    onCloudLightningCloudGlowChange = viewModel::setCloudLightningCloudGlowEnabled,
                    onCloudLightningFallbackRandomChange = viewModel::setCloudLightningFallbackRandomEnabled,
                    onRestoreEarthAutoScale = viewModel::restoreEarthCloudAutoScale,
                    onEarthPositionPresetChange = viewModel::setEarthPositionPreset,
                    onEarthOffsetXChange = viewModel::setEarthOffsetX,
                    onEarthOffsetYChange = viewModel::setEarthOffsetY,
                    onMoonEnabledChange = viewModel::setMoonEnabled,
                    onDynamicColorChange = viewModel::setDynamicColorEnabled,
                    onResetAllToDefaults = viewModel::resetAllToDefaults,
                    roverSyncStatus = roverSyncStatus,
                    onMarsScaleChange = viewModel::setMarsScalePercent,
                    onMarsPositionPresetChange = viewModel::setMarsPositionPreset,
                    onMarsOffsetXChange = viewModel::setMarsOffsetX,
                    onMarsOffsetYChange = viewModel::setMarsOffsetY,
                    onMarsSyncModeChange = viewModel::setMarsSyncMode,
                    onMarsCameraAnchorChange = viewModel::setMarsCameraAnchor,
                    onMarsCustomLongitudeChange = viewModel::setMarsCustomLongitude,
                    onResetMarsCustomLongitude = viewModel::resetMarsCustomLongitude,
                    onMarsDecorativeSpeedChange = viewModel::setMarsDecorativeSpeed,
                    onMarsDecorativeTiltSpinChange = viewModel::setMarsDecorativeTiltSpinEnabled,
                    onMarsOlympusHighlightChange = viewModel::setMarsOlympusHighlightEnabled,
                    onMarsMoonsEnabledChange = viewModel::setMarsMoonsEnabled,
                    onMarsMoonsScaleChange = viewModel::setMarsMoonsScaleMultiplier,
                    onMarsOrbitLinesChange = viewModel::setMarsOrbitLinesEnabled,
                    onMarsMoonLabelsChange = viewModel::setMarsMoonLabelsEnabled,
                    onMarsRoversEnabledChange = viewModel::setMarsRoversEnabled,
                    onMarsRoverShowInactiveChange = viewModel::setMarsRoverShowInactive,
                    onMarsRoverLabelsChange = viewModel::setMarsRoverLabelsEnabled,
                    onMarsRoverShowLastContactChange = viewModel::setMarsRoverShowLastContactDate,
                    onMarsRoverMarkerSizeChange = viewModel::setMarsRoverMarkerSize,
                    onMarsShowIngenuityChange = viewModel::setMarsShowIngenuity,
                    onMarsRoverOnlineSyncChange = viewModel::setMarsRoverOnlineSyncEnabled,
                    onGrantMarsRoverConsent = viewModel::grantMarsRoverNetworkConsentAndEnable,
                    onRevokeMarsRoverConsent = viewModel::revokeMarsRoverNetworkConsent,
                    onRefreshMarsRovers = viewModel::refreshMarsRoversNow,
                    onMarsStarCatalogTierChange = viewModel::setMarsStarCatalogTier,
                    onMarsMilkyWayChange = viewModel::setMarsMilkyWayEnabled,
                    onMarsWowLayerChange = viewModel::setMarsWowLayerEnabled,
                    onMarsWowLabelsChange = viewModel::setMarsWowLabelsEnabled,
                    onMarsWowLabelModeChange = viewModel::setMarsWowLabelMode,
                    onMarsWowScaleChange = viewModel::setMarsWowScaleMultiplier,
                    onMarsSolarPlanetsChange = viewModel::setMarsSolarPlanetsEnabled,
                    onMarsSolarPlanetsScaleChange = viewModel::setMarsSolarPlanetsScaleMultiplier,
                    onMarsSolarPlanetLabelsChange = viewModel::setMarsSolarPlanetLabelsEnabled,
                    tleSyncStatus = tleSyncStatus,
                    onOrbitShowIssChange = viewModel::setOrbitShowIss,
                    onOrbitShowTiangongChange = viewModel::setOrbitShowTiangong,
                    onOrbitSpeedChange = viewModel::setOrbitSpeedMultiplier,
                    onOrbitStationSizeChange = viewModel::setOrbitStationSizePreset,
                    onOrbitLabelsChange = viewModel::setOrbitLabelsEnabled,
                    onOrbitTleAutoUpdateChange = viewModel::setOrbitTleAutoUpdateEnabled,
                    onRefreshOrbitTleNow = viewModel::refreshOrbitTleNow,
                    onGrantOrbitTleConsent = viewModel::grantOrbitTleNetworkConsentAndEnable,
                    onRevokeOrbitTleConsent = viewModel::revokeOrbitTleNetworkConsent,
                    previewSlot = { previewConfig ->
                        LivePreviewSurface(config = previewConfig)
                    },
                )
            }
        }
    }

    private fun requestOneShotCoarseLocation() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            onCoarseLocationPermissionGranted()
        } else {
            locationUiState = LocationUiState.Locating
            coarseLocationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    private fun onCoarseLocationPermissionGranted() {
        val hasPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            locationUiState = LocationUiState.PermissionDenied
            return
        }

        locationUiState = LocationUiState.Locating
        lifecycleScope.launch {
            OneShotLocationResolver.resolveCoarseOnce(applicationContext)
                .onSuccess { coord ->
                    viewModel.setObserverCoordinates(coord.latDeg, coord.lonDeg)
                    locationUiState = LocationUiState.Updated(coord.latDeg, coord.lonDeg)
                }
                .onFailure {
                    locationUiState = LocationUiState.Unavailable
                    Toast.makeText(
                        this@SettingsActivity,
                        R.string.location_status_unavailable,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
        }
    }

    private fun launchLiveWallpaperPicker() {
        val directIntent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(this@SettingsActivity, EarthWallpaperService::class.java),
            )
        }
        try {
            startActivity(directIntent)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(
                    this,
                    R.string.preview_wallpaper_chooser_unavailable,
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
}
