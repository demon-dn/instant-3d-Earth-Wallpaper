package com.ecosystem.earthwallpaper.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ecosystem.earthwallpaper.BuildConfig
import com.ecosystem.earthwallpaper.R
import com.ecosystem.earthwallpaper.astronomy.ObserverLocationEstimator
import com.ecosystem.earthwallpaper.clouds.ProCloudStatus
import com.ecosystem.earthwallpaper.model.ObserverGeoCoord
import com.ecosystem.earthwallpaper.rovers.RoverSyncStatus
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
import com.ecosystem.earthwallpaper.settings.WowLabelMode
import com.ecosystem.earthwallpaper.ui.theme.AmberPrimary
import com.ecosystem.earthwallpaper.ui.theme.GraphiteOnSurface
import com.ecosystem.earthwallpaper.ui.theme.NumericBadgeStyle
import com.ecosystem.earthwallpaper.ui.theme.SettingsCardShape
import com.ecosystem.earthwallpaper.ui.theme.SettingsPlateShape
import com.ecosystem.earthwallpaper.ui.theme.SettingsSectionGap
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

sealed interface LocationUiState {
    data object Idle : LocationUiState
    data object Locating : LocationUiState
    data class Updated(val latDeg: Float, val lonDeg: Float) : LocationUiState
    data object PermissionDenied : LocationUiState
    data object Unavailable : LocationUiState
}

private data class CityPreset(
    val labelRes: Int,
    val latDeg: Float,
    val lonDeg: Float,
)

private val CITY_PRESETS = listOf(
    CityPreset(R.string.preset_moscow, 55.8f, 37.6f),
    CityPreset(R.string.preset_spb, 59.9f, 30.3f),
    CityPreset(R.string.preset_novosibirsk, 55.0f, 82.9f),
    CityPreset(R.string.preset_vladivostok, 43.1f, 131.9f),
)

private val PureOledBlack = Color(0xFF000000)
private val PreviewOverlay = Color(0xB3000000)
private val EarthOceanBlue = Color(0xFF38BDF8)
private val EarthDeepBlue = Color(0xFF1D4ED8)
private val MarsLightRust = Color(0xFFE07A5F)
private val MarsDeepRust = Color(0xFF9C4128)
private val MarsNightShadow = Color(0xFF28110B)
private const val AUTHOR_GITHUB_URL = "https://github.com/demon-dn"

/**
 * Settings screen. Every parameter added in Revision 0002 has a default so the existing
 * `SettingsActivity` call site compiles unchanged until Stage 6 wires the new callbacks.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun SettingsScreen(
    config: WallpaperConfig,
    onApplyWallpaper: () -> Unit,
    onSyncModeChange: (SyncMode) -> Unit,
    onCameraAnchorChange: (CameraAnchor) -> Unit,
    onCustomLongitudeChange: (Float) -> Unit,
    onResetLongitude: () -> Unit = {},
    onDecorativeSpeedChange: (Float) -> Unit,
    onParallaxStrengthChange: (Float) -> Unit,
    onAutoCenterChange: (Boolean) -> Unit,
    onLauncherSwipeParallaxChange: (Boolean) -> Unit,
    onTextureQualityChange: (TextureQuality) -> Unit,
    /** Legacy Rev 2612 callback, superseded by [onSetCloudMode]; Stage 6 removes the call site. */
    onCloudQualityChange: (CloudQuality) -> Unit = {},
    onFpsTargetChange: (FpsTarget) -> Unit,
    modifier: Modifier = Modifier,
    locationUiState: LocationUiState = LocationUiState.Idle,
    onWallpaperModeChange: (WallpaperMode) -> Unit = {},
    onCustomLatitudeChange: (Float) -> Unit = {},
    onObserverCoordinatesChange: (Float, Float) -> Unit = { lat, lon ->
        onCustomLatitudeChange(lat)
        onCustomLongitudeChange(lon)
    },
    onResetObserverCoordinates: () -> Unit = onResetLongitude,
    onRequestOneShotLocation: () -> Unit = {},
    onDecorativeTiltSpinChange: (Boolean) -> Unit = {},
    onMoonOrbitScaleChange: (MoonOrbitScale) -> Unit = {},
    onStarCatalogTierChange: (StarCatalogTier) -> Unit = {},
    onMilkyWayChange: (Boolean) -> Unit = {},
    onPlanetsChange: (Boolean) -> Unit = {},
    onStarBloomChange: (Boolean) -> Unit = {},
    onWowLayerChange: (Boolean) -> Unit = {},
    onWowLabelsChange: (Boolean) -> Unit = {},
    onWowLabelModeChange: (WowLabelMode) -> Unit = {},
    onWowScaleChange: (Float) -> Unit = {},
    // Revision 0002
    proCloudStatus: ProCloudStatus = ProCloudStatus.Disabled,
    onSetCloudMode: (CloudMode) -> Unit = {},
    onCloudCoverageChange: (Float) -> Unit = {},
    onCloudSpeedChange: (Float) -> Unit = {},
    onCloudShadowsChange: (Boolean) -> Unit = {},
    onProCloudSourceChange: (ProCloudSource) -> Unit = {},
    onRefreshProClouds: () -> Unit = {},
    onGrantProCloudConsent: () -> Unit = {},
    onRevokeProCloudConsent: () -> Unit = {},
    onEarthScaleChange: (Int) -> Unit = {},
    onEarthMoonScaleChange: (Int) -> Unit = {},
    onCloudDynamicsChange: (Boolean) -> Unit = {},
    onCloudStormCloudsChange: (Boolean) -> Unit = {},
    onCloudLightningChange: (Boolean) -> Unit = {},
    onCloudLightningIntensityChange: (LightningIntensityPreset) -> Unit = {},
    onCloudLightningSizeChange: (LightningFlashSizePreset) -> Unit = {},
    onCloudLightningBranchingChange: (Boolean) -> Unit = {},
    onCloudLightningCloudGlowChange: (Boolean) -> Unit = {},
    onCloudLightningFallbackRandomChange: (Boolean) -> Unit = {},
    onRestoreEarthAutoScale: () -> Unit = {},
    onEarthPositionPresetChange: (EarthPositionPreset) -> Unit = {},
    onEarthOffsetXChange: (Float) -> Unit = {},
    onEarthOffsetYChange: (Float) -> Unit = {},
    onMoonEnabledChange: (Boolean) -> Unit = {},
    onDynamicColorChange: (Boolean) -> Unit = {},
    onResetAllToDefaults: () -> Unit = {},
    // Revision 1000 — isolated Mars mode (defaults keep SettingsActivity compiling until Stage 7)
    roverSyncStatus: RoverSyncStatus = RoverSyncStatus.Disabled,
    onMarsScaleChange: (Int) -> Unit = {},
    onMarsPositionPresetChange: (EarthPositionPreset) -> Unit = {},
    onMarsOffsetXChange: (Float) -> Unit = {},
    onMarsOffsetYChange: (Float) -> Unit = {},
    onMarsSyncModeChange: (SyncMode) -> Unit = {},
    onMarsCameraAnchorChange: (CameraAnchor) -> Unit = {},
    onMarsCustomLongitudeChange: (Float) -> Unit = {},
    onResetMarsCustomLongitude: () -> Unit = {},
    onMarsDecorativeSpeedChange: (Float) -> Unit = {},
    onMarsDecorativeTiltSpinChange: (Boolean) -> Unit = {},
    onMarsOlympusHighlightChange: (Boolean) -> Unit = {},
    onMarsMoonsEnabledChange: (Boolean) -> Unit = {},
    onMarsMoonsScaleChange: (Float) -> Unit = {},
    onMarsOrbitLinesChange: (Boolean) -> Unit = {},
    onMarsMoonLabelsChange: (Boolean) -> Unit = {},
    onMarsRoversEnabledChange: (Boolean) -> Unit = {},
    onMarsRoverShowInactiveChange: (Boolean) -> Unit = {},
    onMarsRoverLabelsChange: (Boolean) -> Unit = {},
    onMarsRoverShowLastContactChange: (Boolean) -> Unit = {},
    onMarsRoverMarkerSizeChange: (Float) -> Unit = {},
    onMarsShowIngenuityChange: (Boolean) -> Unit = {},
    onMarsRoverOnlineSyncChange: (Boolean) -> Unit = {},
    onGrantMarsRoverConsent: () -> Unit = {},
    onRevokeMarsRoverConsent: () -> Unit = {},
    onRefreshMarsRovers: () -> Unit = {},
    onMarsStarCatalogTierChange: (StarCatalogTier) -> Unit = {},
    onMarsMilkyWayChange: (Boolean) -> Unit = {},
    onMarsWowLayerChange: (Boolean) -> Unit = {},
    onMarsWowLabelsChange: (Boolean) -> Unit = {},
    onMarsWowLabelModeChange: (WowLabelMode) -> Unit = {},
    onMarsWowScaleChange: (Float) -> Unit = {},
    onMarsSolarPlanetsChange: (Boolean) -> Unit = {},
    onMarsSolarPlanetsScaleChange: (Float) -> Unit = {},
    onMarsSolarPlanetLabelsChange: (Boolean) -> Unit = {},
    // Revision 2000 — Earth orbital stations (defaults keep SettingsActivity compiling until Stage 6)
    tleSyncStatus: TleSyncStatus = TleSyncStatus.BundledOffline(0L, false),
    onOrbitShowIssChange: (Boolean) -> Unit = {},
    onOrbitShowTiangongChange: (Boolean) -> Unit = {},
    onOrbitSpeedChange: (Float) -> Unit = {},
    onOrbitStationSizeChange: (OrbitStationSizePreset) -> Unit = {},
    onOrbitLabelsChange: (Boolean) -> Unit = {},
    onOrbitTleAutoUpdateChange: (Boolean) -> Unit = {},
    onRefreshOrbitTleNow: () -> Unit = {},
    onGrantOrbitTleConsent: () -> Unit = {},
    onRevokeOrbitTleConsent: () -> Unit = {},
    previewSlot: @Composable (WallpaperConfig) -> Unit = { CosmicGlobePlaceholder(it) },
) {
    var showLicensesDialog by rememberSaveable { mutableStateOf(false) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }

    val settingsPane: @Composable (Modifier) -> Unit = { paneModifier ->
        val observerContent: @Composable () -> Unit = {
            ObserverCoordinatesBlock(
                config = config,
                locationUiState = locationUiState,
                onCustomLatitudeChange = onCustomLatitudeChange,
                onCustomLongitudeChange = onCustomLongitudeChange,
                onObserverCoordinatesChange = onObserverCoordinatesChange,
                onResetObserverCoordinates = onResetObserverCoordinates,
                onRequestOneShotLocation = onRequestOneShotLocation,
            )
        }
        val earthVisible = config.wallpaperMode != WallpaperMode.STARRY_SKY

        Box(
            modifier = paneModifier.background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = SettingsSectionGap),
                verticalArrangement = Arrangement.spacedBy(SettingsSectionGap),
            ) {
                DisplayModeSection(
                    selectedMode = config.wallpaperMode,
                    onModeSelected = onWallpaperModeChange,
                )
                if (config.wallpaperMode == WallpaperMode.MARS) {
                    MarsOverviewAndTimeSection(
                        config = config,
                        onMarsScaleChange = onMarsScaleChange,
                        onMarsPositionPresetChange = onMarsPositionPresetChange,
                        onMarsOffsetXChange = onMarsOffsetXChange,
                        onMarsOffsetYChange = onMarsOffsetYChange,
                        onMarsSyncModeChange = onMarsSyncModeChange,
                        onMarsCameraAnchorChange = onMarsCameraAnchorChange,
                        onMarsCustomLongitudeChange = onMarsCustomLongitudeChange,
                        onResetMarsCustomLongitude = onResetMarsCustomLongitude,
                        onMarsDecorativeSpeedChange = onMarsDecorativeSpeedChange,
                        onMarsDecorativeTiltSpinChange = onMarsDecorativeTiltSpinChange,
                    )
                    MarsOlympusAndMoonsSection(
                        config = config,
                        onMarsOlympusHighlightChange = onMarsOlympusHighlightChange,
                        onMarsMoonsEnabledChange = onMarsMoonsEnabledChange,
                        onMarsMoonsScaleChange = onMarsMoonsScaleChange,
                        onMarsOrbitLinesChange = onMarsOrbitLinesChange,
                        onMarsMoonLabelsChange = onMarsMoonLabelsChange,
                    )
                    MarsRoversSection(
                        config = config,
                        roverSyncStatus = roverSyncStatus,
                        onMarsRoversEnabledChange = onMarsRoversEnabledChange,
                        onMarsRoverShowInactiveChange = onMarsRoverShowInactiveChange,
                        onMarsRoverLabelsChange = onMarsRoverLabelsChange,
                        onMarsRoverShowLastContactChange = onMarsRoverShowLastContactChange,
                        onMarsRoverMarkerSizeChange = onMarsRoverMarkerSizeChange,
                        onMarsShowIngenuityChange = onMarsShowIngenuityChange,
                        onMarsRoverOnlineSyncChange = onMarsRoverOnlineSyncChange,
                        onGrantMarsRoverConsent = onGrantMarsRoverConsent,
                        onRevokeMarsRoverConsent = onRevokeMarsRoverConsent,
                        onRefreshMarsRovers = onRefreshMarsRovers,
                    )
                    MarsSkyAndPlanetsSection(
                        config = config,
                        onMarsStarCatalogTierChange = onMarsStarCatalogTierChange,
                        onMarsMilkyWayChange = onMarsMilkyWayChange,
                        onMarsWowLayerChange = onMarsWowLayerChange,
                        onMarsWowLabelsChange = onMarsWowLabelsChange,
                        onMarsWowLabelModeChange = onMarsWowLabelModeChange,
                        onMarsWowScaleChange = onMarsWowScaleChange,
                        onMarsSolarPlanetsChange = onMarsSolarPlanetsChange,
                        onMarsSolarPlanetsScaleChange = onMarsSolarPlanetsScaleChange,
                        onMarsSolarPlanetLabelsChange = onMarsSolarPlanetLabelsChange,
                    )
                } else {
                    if (earthVisible) {
                        EarthAndMoonSection(
                            config = config,
                            onEarthScaleChange = onEarthScaleChange,
                            onEarthMoonScaleChange = onEarthMoonScaleChange,
                            onRestoreEarthAutoScale = onRestoreEarthAutoScale,
                            onEarthPositionPresetChange = onEarthPositionPresetChange,
                            onEarthOffsetXChange = onEarthOffsetXChange,
                            onEarthOffsetYChange = onEarthOffsetYChange,
                            onMoonEnabledChange = onMoonEnabledChange,
                            onSyncModeChange = onSyncModeChange,
                            onCameraAnchorChange = onCameraAnchorChange,
                            onDecorativeSpeedChange = onDecorativeSpeedChange,
                            onDecorativeTiltSpinChange = onDecorativeTiltSpinChange,
                            onMoonOrbitScaleChange = onMoonOrbitScaleChange,
                            observerContent = observerContent,
                        )
                        CloudSettingsSection(
                            config = config,
                            proCloudStatus = proCloudStatus,
                            onSetCloudMode = onSetCloudMode,
                            onCloudCoverageChange = onCloudCoverageChange,
                            onCloudSpeedChange = onCloudSpeedChange,
                            onCloudShadowsChange = onCloudShadowsChange,
                            onCloudDynamicsChange = onCloudDynamicsChange,
                            onCloudStormCloudsChange = onCloudStormCloudsChange,
                            onCloudLightningChange = onCloudLightningChange,
                            onCloudLightningIntensityChange = onCloudLightningIntensityChange,
                            onCloudLightningSizeChange = onCloudLightningSizeChange,
                            onCloudLightningBranchingChange = onCloudLightningBranchingChange,
                            onCloudLightningCloudGlowChange = onCloudLightningCloudGlowChange,
                            onCloudLightningFallbackRandomChange = onCloudLightningFallbackRandomChange,
                            onProCloudSourceChange = onProCloudSourceChange,
                            onRefreshProClouds = onRefreshProClouds,
                            onGrantProCloudConsent = onGrantProCloudConsent,
                            onRevokeProCloudConsent = onRevokeProCloudConsent,
                        )
                        if (config.isEarthOrbitActiveMode()) {
                            OrbitSettingsSection(
                                config = config,
                                tleSyncStatus = tleSyncStatus,
                                onOrbitShowIssChange = onOrbitShowIssChange,
                                onOrbitShowTiangongChange = onOrbitShowTiangongChange,
                                onOrbitSpeedChange = onOrbitSpeedChange,
                                onOrbitStationSizeChange = onOrbitStationSizeChange,
                                onOrbitLabelsChange = onOrbitLabelsChange,
                                onOrbitTleAutoUpdateChange = onOrbitTleAutoUpdateChange,
                                onRefreshOrbitTleNow = onRefreshOrbitTleNow,
                                onGrantOrbitTleConsent = onGrantOrbitTleConsent,
                                onRevokeOrbitTleConsent = onRevokeOrbitTleConsent,
                            )
                        }
                    }
                    StarsSection(
                        config = config,
                        onStarCatalogTierChange = onStarCatalogTierChange,
                        onMilkyWayChange = onMilkyWayChange,
                        onPlanetsChange = onPlanetsChange,
                        onStarBloomChange = onStarBloomChange,
                        onWowLayerChange = onWowLayerChange,
                        onWowLabelsChange = onWowLabelsChange,
                        onWowLabelModeChange = onWowLabelModeChange,
                        onWowScaleChange = onWowScaleChange,
                        observerContent = observerContent,
                    )
                }
                ParallaxSection(
                    config = config,
                    onParallaxStrengthChange = onParallaxStrengthChange,
                    onAutoCenterChange = onAutoCenterChange,
                    onLauncherSwipeParallaxChange = onLauncherSwipeParallaxChange,
                )
                PerformanceSection(
                    config = config,
                    onTextureQualityChange = onTextureQualityChange,
                    onFpsTargetChange = onFpsTargetChange,
                    onDynamicColorChange = onDynamicColorChange,
                    onOpenLicenses = { showLicensesDialog = true },
                    onRequestReset = { showResetDialog = true },
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PureOledBlack),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .displayCutoutPadding(),
        ) {
            if (maxWidth > maxHeight) {
                Row(modifier = Modifier.fillMaxSize()) {
                    StickyPreviewPane(
                        config = config,
                        onApplyWallpaper = onApplyWallpaper,
                        onRequestReset = { showResetDialog = true },
                        previewSlot = previewSlot,
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight(),
                    )
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    settingsPane(
                        Modifier
                            .weight(0.58f)
                            .fillMaxHeight(),
                    )
                }
            } else {
                val previewHeight = (maxHeight / 3).coerceIn(205.dp, 285.dp)
                Column(modifier = Modifier.fillMaxSize()) {
                    StickyPreviewPane(
                        config = config,
                        onApplyWallpaper = onApplyWallpaper,
                        onRequestReset = { showResetDialog = true },
                        previewSlot = previewSlot,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(previewHeight),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    settingsPane(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            }
        }
    }

    if (showLicensesDialog) {
        NasaLicensesDialog(onDismiss = { showLicensesDialog = false })
    }
    if (showResetDialog) {
        ResetDefaultsConfirmationDialog(
            onConfirm = {
                showResetDialog = false
                onResetAllToDefaults()
            },
            onDismiss = { showResetDialog = false },
        )
    }
}

@Composable
private fun StickyPreviewPane(
    config: WallpaperConfig,
    onApplyWallpaper: () -> Unit,
    onRequestReset: () -> Unit,
    previewSlot: @Composable (WallpaperConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewConfig = remember(config) { config.withPreviewCaps() }
    val observer = rememberObserver(config)
    val latStr = formatLatitudeText(observer.latDeg)
    val lonStr = formatLongitudeText(observer.lonDeg)

    Box(modifier = modifier.background(PureOledBlack)) {
        previewSlot(previewConfig)

        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val modeBadge = when (config.wallpaperMode) {
                    WallpaperMode.EARTH -> stringResource(R.string.preview_badge_mode_earth)
                    WallpaperMode.STARRY_SKY -> stringResource(R.string.preview_badge_mode_sky)
                    WallpaperMode.EARTH_MOON_SPACE -> stringResource(R.string.preview_badge_mode_earth_moon)
                    WallpaperMode.MARS -> stringResource(R.string.preview_badge_mode_mars)
                }
                StatusBadge(
                    text = modeBadge,
                    contentColor = if (config.wallpaperMode == WallpaperMode.MARS) MarsLightRust else AmberPrimary,
                )
                if (config.wallpaperMode != WallpaperMode.MARS) {
                    StatusBadge(
                        text = if (observer.isCustom) {
                            stringResource(R.string.preview_badge_coords, latStr, lonStr)
                        } else {
                            stringResource(R.string.preview_badge_coords_auto, latStr, lonStr)
                        },
                        contentColor = GraphiteOnSurface,
                    )
                }
            }
            Surface(color = PreviewOverlay, shape = CircleShape) {
                IconButton(onClick = onRequestReset) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.action_reset_all_desc),
                        tint = GraphiteOnSurface,
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val summary = if (config.wallpaperMode == WallpaperMode.MARS) {
                buildList {
                    add(stringResource(R.string.summary_mars_scale, config.marsScalePercent))
                    if (config.marsMoonsEnabled) add(stringResource(R.string.summary_mars_moons_on))
                    if (config.marsRoversEnabled) add(stringResource(R.string.summary_mars_rovers_on))
                    add(stringResource(R.string.summary_mars_stars_on))
                }.joinToString(" · ")
            } else {
                val earthVisible = config.wallpaperMode != WallpaperMode.STARRY_SKY
                val cloudLabel = cloudModeLabel(config.cloudMode)
                val isEarthMoon = config.wallpaperMode == WallpaperMode.EARTH_MOON_SPACE
                val scalePercent = if (isEarthMoon) {
                    config.effectiveEarthMoonScalePercent()
                } else {
                    config.effectiveEarthScalePercent()
                }
                val scaleAuto = !isEarthMoon && config.cloudMode != CloudMode.OFF && config.earthCloudAutoScaleEnabled
                val starsText = if (config.wallpaperMode == WallpaperMode.EARTH) {
                    stringResource(R.string.summary_stars_off)
                } else {
                    stringResource(R.string.summary_stars_on)
                }
                buildList {
                    if (earthVisible) {
                        add(
                            stringResource(
                                if (scaleAuto) R.string.summary_scale_auto else R.string.summary_scale,
                                scalePercent,
                            ),
                        )
                        add(stringResource(R.string.summary_clouds, cloudLabel))
                    }
                    add(starsText)
                }.joinToString(" · ")
            }

            Surface(
                color = PreviewOverlay,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(end = 8.dp),
            ) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = GraphiteOnSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }

            Button(
                onClick = onApplyWallpaper,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.preview_cta_apply),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        }
    }
}

// region Section 1: display mode

@Composable
private fun DisplayModeSection(
    selectedMode: WallpaperMode,
    onModeSelected: (WallpaperMode) -> Unit,
) {
    val rows = remember { WallpaperMode.entries.toList().chunked(2) }
    SectionCard(title = stringResource(R.string.section_mode_title)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rows.forEach { rowModes ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowModes.forEach { mode ->
                        ModeGridButton(
                            label = when (mode) {
                                WallpaperMode.EARTH -> stringResource(R.string.mode_earth_title)
                                WallpaperMode.STARRY_SKY -> stringResource(R.string.mode_sky_title)
                                WallpaperMode.EARTH_MOON_SPACE -> stringResource(R.string.mode_earth_moon_title)
                                WallpaperMode.MARS -> stringResource(R.string.mode_mars_title)
                            },
                            selected = mode == selectedMode,
                            onClick = { onModeSelected(mode) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowModes.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Text(
            text = when (selectedMode) {
                WallpaperMode.EARTH -> stringResource(R.string.mode_earth_desc)
                WallpaperMode.STARRY_SKY -> stringResource(R.string.mode_sky_desc)
                WallpaperMode.EARTH_MOON_SPACE -> stringResource(R.string.mode_earth_moon_desc)
                WallpaperMode.MARS -> stringResource(R.string.mode_mars_desc)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModeGridButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            ),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) colors.primary else colors.outlineVariant,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// endregion

// region Section 2: Earth and Moon

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EarthAndMoonSection(
    config: WallpaperConfig,
    onEarthScaleChange: (Int) -> Unit,
    onEarthMoonScaleChange: (Int) -> Unit,
    onRestoreEarthAutoScale: () -> Unit,
    onEarthPositionPresetChange: (EarthPositionPreset) -> Unit,
    onEarthOffsetXChange: (Float) -> Unit,
    onEarthOffsetYChange: (Float) -> Unit,
    onMoonEnabledChange: (Boolean) -> Unit,
    onSyncModeChange: (SyncMode) -> Unit,
    onCameraAnchorChange: (CameraAnchor) -> Unit,
    onDecorativeSpeedChange: (Float) -> Unit,
    onDecorativeTiltSpinChange: (Boolean) -> Unit,
    onMoonOrbitScaleChange: (MoonOrbitScale) -> Unit,
    observerContent: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val cloudsOn = config.cloudMode != CloudMode.OFF
    val autoScaleActive = cloudsOn && config.earthCloudAutoScaleEnabled
    val effectiveScale = config.effectiveEarthScalePercent()
    var offsetsExpanded by rememberSaveable { mutableStateOf(false) }

    SectionCard(title = stringResource(R.string.section_earth_moon_title)) {
        if (config.wallpaperMode == WallpaperMode.EARTH_MOON_SPACE) {
            val moonModeScale = config.effectiveEarthMoonScalePercent()
            SettingSlider(
                label = stringResource(R.string.label_earth_moon_scale),
                valueText = stringResource(R.string.earth_scale_value, moonModeScale),
                value = moonModeScale.toFloat(),
                valueRange = WallpaperConfig.MIN_EARTH_MOON_SCALE_PERCENT.toFloat()..
                    WallpaperConfig.MAX_EARTH_MOON_SCALE_PERCENT.toFloat(),
                step = 1f,
                onValueChange = { onEarthMoonScaleChange(it.roundToInt()) },
                showNewBadge = true,
            )
            InfoTile(text = stringResource(R.string.earth_moon_scale_hint))
        } else {
        SettingSlider(
            label = stringResource(R.string.label_earth_scale),
            valueText = stringResource(R.string.earth_scale_value, effectiveScale),
            value = effectiveScale.toFloat(),
            valueRange = WallpaperConfig.MIN_EARTH_SCALE_PERCENT.toFloat()..
                WallpaperConfig.MAX_EARTH_SCALE_PERCENT.toFloat(),
            step = 1f,
            onValueChange = { onEarthScaleChange(it.roundToInt()) },
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when {
                    autoScaleActive -> stringResource(R.string.earth_scale_caption_auto)
                    effectiveScale == WallpaperConfig.DEFAULT_EARTH_SCALE_PERCENT ->
                        stringResource(R.string.earth_scale_caption_fit)
                    else -> stringResource(R.string.earth_scale_caption_manual)
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            if (cloudsOn && !config.earthCloudAutoScaleEnabled) {
                val restoreDescription = stringResource(R.string.earth_scale_auto_chip_desc)
                AssistChip(
                    onClick = onRestoreEarthAutoScale,
                    label = {
                        Text(
                            text = stringResource(R.string.earth_scale_auto_chip),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                    modifier = Modifier.semantics { contentDescription = restoreDescription },
                )
            }
        }
        if (cloudsOn) {
            InfoTile(text = stringResource(R.string.earth_scale_cloud_hint))
        }
        }

        HorizontalDivider(color = colors.outlineVariant)

        Text(
            text = stringResource(R.string.label_earth_position),
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurface,
        )
        val activePreset = config.activePositionPreset()
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EarthPositionPreset.entries.forEach { preset ->
                OptionChip(
                    selected = activePreset == preset,
                    label = when (preset) {
                        EarthPositionPreset.CENTER -> stringResource(R.string.position_center)
                        EarthPositionPreset.BOTTOM -> stringResource(R.string.position_bottom)
                        EarthPositionPreset.TOP -> stringResource(R.string.position_top)
                        EarthPositionPreset.BOTTOM_LEFT -> stringResource(R.string.position_bottom_left)
                        EarthPositionPreset.BOTTOM_RIGHT -> stringResource(R.string.position_bottom_right)
                    },
                    onClick = { onEarthPositionPresetChange(preset) },
                )
            }
        }
        val showOffsets = offsetsExpanded || activePreset == null
        TextButton(onClick = { offsetsExpanded = !offsetsExpanded }, enabled = activePreset != null) {
            Text(
                text = stringResource(
                    if (showOffsets) R.string.action_position_fine_tune_hide else R.string.action_position_fine_tune,
                ),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (showOffsets) {
            SettingSlider(
                label = stringResource(R.string.label_offset_x),
                valueText = stringResource(R.string.offset_value_percent, (config.earthOffsetX * 100f).roundToInt()),
                value = config.earthOffsetX,
                valueRange = WallpaperConfig.MIN_EARTH_OFFSET..WallpaperConfig.MAX_EARTH_OFFSET,
                step = 0.01f,
                onValueChange = onEarthOffsetXChange,
            )
            SettingSlider(
                label = stringResource(R.string.label_offset_y),
                valueText = stringResource(R.string.offset_value_percent, (config.earthOffsetY * 100f).roundToInt()),
                value = config.earthOffsetY,
                valueRange = WallpaperConfig.MIN_EARTH_OFFSET..WallpaperConfig.MAX_EARTH_OFFSET,
                step = 0.01f,
                onValueChange = onEarthOffsetYChange,
            )
        }

        if (config.wallpaperMode == WallpaperMode.EARTH_MOON_SPACE) {
            HorizontalDivider(color = colors.outlineVariant)
            SwitchSettingRow(
                title = stringResource(R.string.label_moon_enabled),
                description = stringResource(R.string.desc_moon_enabled),
                checked = config.moonEnabled,
                onCheckedChange = onMoonEnabledChange,
            )
            if (config.moonEnabled) {
                Text(
                    text = stringResource(R.string.label_moon_orbit_scale),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                )
                SegmentedChoiceRow(
                    options = MoonOrbitScale.entries.toList(),
                    selected = config.moonOrbitScale,
                    label = { scale ->
                        when (scale) {
                            MoonOrbitScale.SCENIC -> stringResource(R.string.moon_orbit_scenic)
                            MoonOrbitScale.TRUE_SCALE -> stringResource(R.string.moon_orbit_true_scale)
                        }
                    },
                    onSelect = onMoonOrbitScaleChange,
                )
                Text(
                    text = when (config.moonOrbitScale) {
                        MoonOrbitScale.SCENIC -> stringResource(R.string.desc_moon_orbit_scenic)
                        MoonOrbitScale.TRUE_SCALE -> stringResource(R.string.desc_moon_orbit_true_scale)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        HorizontalDivider(color = colors.outlineVariant)
        TimeAndSpinBlock(
            config = config,
            onSyncModeChange = onSyncModeChange,
            onCameraAnchorChange = onCameraAnchorChange,
            onDecorativeSpeedChange = onDecorativeSpeedChange,
            onDecorativeTiltSpinChange = onDecorativeTiltSpinChange,
        )

        HorizontalDivider(color = colors.outlineVariant)
        observerContent()
    }
}

@Composable
private fun TimeAndSpinBlock(
    config: WallpaperConfig,
    onSyncModeChange: (SyncMode) -> Unit,
    onCameraAnchorChange: (CameraAnchor) -> Unit,
    onDecorativeSpeedChange: (Float) -> Unit,
    onDecorativeTiltSpinChange: (Boolean) -> Unit,
) {
    Text(
        text = stringResource(R.string.section_time_camera_title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Text(
        text = stringResource(R.string.label_sync_mode),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SegmentedChoiceRow(
        options = SyncMode.entries.toList(),
        selected = config.syncMode,
        label = { mode ->
            when (mode) {
                SyncMode.REAL_TIME_UTC -> stringResource(R.string.sync_mode_utc)
                SyncMode.DECORATIVE -> stringResource(R.string.sync_mode_decorative)
            }
        },
        onSelect = onSyncModeChange,
    )

    if (config.syncMode == SyncMode.REAL_TIME_UTC) {
        Text(
            text = stringResource(R.string.label_camera_anchor),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SegmentedChoiceRow(
            options = CameraAnchor.entries.toList(),
            selected = config.cameraAnchor,
            label = { anchor ->
                when (anchor) {
                    CameraAnchor.USER_TIMEZONE -> stringResource(R.string.camera_anchor_timezone)
                    CameraAnchor.TERMINATOR_VIEW -> stringResource(R.string.camera_anchor_terminator)
                }
            },
            onSelect = onCameraAnchorChange,
        )
    } else {
        SwitchSettingRow(
            title = stringResource(R.string.label_decorative_tilt_spin),
            description = stringResource(R.string.desc_decorative_tilt_spin),
            checked = config.decorativeTiltSpinEnabled,
            onCheckedChange = onDecorativeTiltSpinChange,
        )
        SettingSlider(
            label = stringResource(R.string.label_decorative_speed),
            valueText = stringResource(R.string.decorative_speed_value, config.decorativeSpeedMultiplier),
            value = config.decorativeSpeedMultiplier,
            valueRange = WallpaperConfig.MIN_DECORATIVE_SPEED..WallpaperConfig.MAX_DECORATIVE_SPEED,
            step = 0.1f,
            onValueChange = onDecorativeSpeedChange,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ObserverCoordinatesBlock(
    config: WallpaperConfig,
    locationUiState: LocationUiState,
    onCustomLatitudeChange: (Float) -> Unit,
    onCustomLongitudeChange: (Float) -> Unit,
    onObserverCoordinatesChange: (Float, Float) -> Unit,
    onResetObserverCoordinates: () -> Unit,
    onRequestOneShotLocation: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val observer = rememberObserver(config)
    val isAuto = !observer.isCustom
    var showRationale by rememberSaveable { mutableStateOf(false) }

    Text(
        text = stringResource(R.string.section_observer_title),
        style = MaterialTheme.typography.titleSmall,
        color = colors.onSurface,
    )

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OptionChip(
            selected = isAuto,
            label = stringResource(R.string.preset_timezone),
            onClick = onResetObserverCoordinates,
        )
        CITY_PRESETS.forEach { preset ->
            OptionChip(
                selected = !isAuto &&
                    abs(observer.latDeg - preset.latDeg) < 0.25f &&
                    abs(observer.lonDeg - preset.lonDeg) < 0.25f,
                label = stringResource(preset.labelRes),
                onClick = { onObserverCoordinatesChange(preset.latDeg, preset.lonDeg) },
            )
        }
    }

    SettingSlider(
        label = stringResource(R.string.label_latitude),
        valueText = formatLatitudeText(observer.latDeg),
        value = observer.latDeg,
        valueRange = WallpaperConfig.MIN_LATITUDE_DEG..WallpaperConfig.MAX_LATITUDE_DEG,
        step = 0.5f,
        onValueChange = onCustomLatitudeChange,
    )
    Text(
        text = stringResource(R.string.desc_latitude_tilt),
        style = MaterialTheme.typography.bodySmall,
        color = colors.onSurfaceVariant,
    )
    SettingSlider(
        label = stringResource(R.string.label_longitude),
        valueText = formatLongitudeText(observer.lonDeg) +
            if (isAuto) stringResource(R.string.longitude_auto_suffix) else "",
        value = observer.lonDeg,
        valueRange = WallpaperConfig.MIN_LONGITUDE_DEG..WallpaperConfig.MAX_LONGITUDE_DEG,
        step = 0.5f,
        onValueChange = onCustomLongitudeChange,
    )

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) onRequestOneShotLocation() else showRationale = true
            },
            enabled = locationUiState !is LocationUiState.Locating,
            shape = RoundedCornerShape(14.dp),
        ) {
            Icon(
                imageVector = Icons.Default.LocationOn,
                contentDescription = null,
                modifier = Modifier
                    .size(18.dp)
                    .padding(end = 4.dp),
            )
            Text(
                text = if (locationUiState is LocationUiState.Locating) {
                    stringResource(R.string.action_locating)
                } else {
                    stringResource(R.string.action_locate_once)
                },
                style = MaterialTheme.typography.labelLarge,
            )
        }
        TextButton(onClick = onResetObserverCoordinates, enabled = !isAuto) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                modifier = Modifier
                    .size(18.dp)
                    .padding(end = 4.dp),
            )
            Text(
                text = stringResource(R.string.action_reset_timezone),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }

    Text(
        text = stringResource(R.string.location_privacy_rationale),
        style = MaterialTheme.typography.bodySmall,
        color = colors.onSurfaceVariant,
    )

    when (locationUiState) {
        is LocationUiState.Updated -> InfoTile(
            text = stringResource(
                R.string.location_status_updated,
                formatLatitudeText(locationUiState.latDeg),
                formatLongitudeText(locationUiState.lonDeg),
            ),
        )
        LocationUiState.PermissionDenied -> InfoTile(text = stringResource(R.string.location_status_denied))
        LocationUiState.Unavailable -> InfoTile(text = stringResource(R.string.location_status_unavailable))
        LocationUiState.Idle, LocationUiState.Locating -> Unit
    }

    if (showRationale) {
        LocationRationaleDialog(
            onContinue = {
                showRationale = false
                onRequestOneShotLocation()
            },
            onDismiss = { showRationale = false },
        )
    }
}

/** Observer shown in the UI is exactly what the renderer resolves (P2-1: no duplicate timezone table). */
@Composable
private fun rememberObserver(config: WallpaperConfig): ObserverGeoCoord =
    remember(config.customLatitudeDeg, config.customLongitudeDeg) {
        val tz = TimeZone.getDefault()
        ObserverLocationEstimator.resolveObserver(config, tz.id, tz.getOffset(System.currentTimeMillis()))
    }

// endregion

// region Section 4: stars

@Composable
private fun StarsSection(
    config: WallpaperConfig,
    onStarCatalogTierChange: (StarCatalogTier) -> Unit,
    onMilkyWayChange: (Boolean) -> Unit,
    onPlanetsChange: (Boolean) -> Unit,
    onStarBloomChange: (Boolean) -> Unit,
    onWowLayerChange: (Boolean) -> Unit,
    onWowLabelsChange: (Boolean) -> Unit,
    onWowLabelModeChange: (WowLabelMode) -> Unit,
    onWowScaleChange: (Float) -> Unit,
    observerContent: @Composable () -> Unit,
) {
    val divider = MaterialTheme.colorScheme.outlineVariant
    SectionCard(title = stringResource(R.string.section_stars_title)) {
        if (config.wallpaperMode == WallpaperMode.EARTH) {
            InfoTile(text = stringResource(R.string.hint_stars_earth_mode))
            return@SectionCard
        }
        if (config.wallpaperMode == WallpaperMode.STARRY_SKY) {
            observerContent()
            HorizontalDivider(color = divider)
        }

        Text(
            text = stringResource(R.string.label_star_catalog),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ChipChoiceRow(
            options = StarCatalogTier.entries.toList(),
            selected = config.starCatalogTier,
            label = { tier ->
                when (tier) {
                    StarCatalogTier.BSC5_STANDARD -> stringResource(R.string.catalog_bsc5)
                    StarCatalogTier.HYG_HIGH -> stringResource(R.string.catalog_hyg)
                }
            },
            onSelect = onStarCatalogTierChange,
        )
        if (config.starCatalogTier == StarCatalogTier.HYG_HIGH) {
            Text(
                text = stringResource(R.string.desc_catalog_preview_cap),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider(color = divider)
        SwitchSettingRow(
            title = stringResource(R.string.label_milky_way),
            description = stringResource(R.string.desc_milky_way),
            checked = config.milkyWayEnabled,
            onCheckedChange = onMilkyWayChange,
        )
        HorizontalDivider(color = divider)
        SwitchSettingRow(
            title = stringResource(R.string.label_planets),
            description = stringResource(R.string.desc_planets),
            checked = config.planetsEnabled,
            onCheckedChange = onPlanetsChange,
        )
        HorizontalDivider(color = divider)
        SwitchSettingRow(
            title = stringResource(R.string.label_star_bloom),
            description = stringResource(R.string.desc_star_bloom),
            checked = config.starBloomEnabled,
            onCheckedChange = onStarBloomChange,
        )
        HorizontalDivider(color = divider)
        SwitchSettingRow(
            title = stringResource(R.string.label_wow_layer),
            description = stringResource(R.string.desc_wow_layer),
            checked = config.wowLayerEnabled,
            onCheckedChange = onWowLayerChange,
        )

        if (config.wowLayerEnabled) {
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_wow_labels),
                description = stringResource(R.string.desc_wow_labels),
                checked = config.wowLabelsEnabled,
                onCheckedChange = onWowLabelsChange,
            )
            if (config.wowLabelsEnabled) {
                Text(
                    text = stringResource(R.string.label_wow_label_mode),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ChipChoiceRow(
                    options = WowLabelMode.entries.toList(),
                    selected = config.wowLabelMode,
                    label = { mode ->
                        when (mode) {
                            WowLabelMode.ON_AIM -> stringResource(R.string.wow_label_on_aim)
                            WowLabelMode.ALWAYS -> stringResource(R.string.wow_label_always)
                            WowLabelMode.TIMED_PULSE -> stringResource(R.string.wow_label_timed_pulse)
                        }
                    },
                    onSelect = onWowLabelModeChange,
                )
            }
            SettingSlider(
                label = stringResource(R.string.label_wow_scale),
                valueText = stringResource(R.string.wow_scale_value, config.wowScaleMultiplier),
                value = config.wowScaleMultiplier,
                valueRange = WallpaperConfig.MIN_WOW_SCALE..WallpaperConfig.MAX_WOW_SCALE,
                step = 0.1f,
                onValueChange = onWowScaleChange,
            )
        }
    }
}

// endregion

// region Revision 1000: Mars exclusive sections

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarsOverviewAndTimeSection(
    config: WallpaperConfig,
    onMarsScaleChange: (Int) -> Unit,
    onMarsPositionPresetChange: (EarthPositionPreset) -> Unit,
    onMarsOffsetXChange: (Float) -> Unit,
    onMarsOffsetYChange: (Float) -> Unit,
    onMarsSyncModeChange: (SyncMode) -> Unit,
    onMarsCameraAnchorChange: (CameraAnchor) -> Unit,
    onMarsCustomLongitudeChange: (Float) -> Unit,
    onResetMarsCustomLongitude: () -> Unit,
    onMarsDecorativeSpeedChange: (Float) -> Unit,
    onMarsDecorativeTiltSpinChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var offsetsExpanded by rememberSaveable { mutableStateOf(false) }
    val activePreset = remember(config.marsOffsetX, config.marsOffsetY) {
        EarthPositionPreset.entries.firstOrNull { preset ->
            abs(config.marsOffsetX - preset.offsetX) <= WallpaperConfig.DEFAULT_PRESET_TOLERANCE &&
                abs(config.marsOffsetY - preset.offsetY) <= WallpaperConfig.DEFAULT_PRESET_TOLERANCE
        }
    }

    SectionCard(title = stringResource(R.string.section_mars_overview_title)) {
        SettingSlider(
            label = stringResource(R.string.label_mars_scale),
            valueText = stringResource(R.string.mars_scale_value, config.marsScalePercent),
            value = config.marsScalePercent.toFloat(),
            valueRange = WallpaperConfig.MIN_MARS_SCALE_PERCENT.toFloat()..
                WallpaperConfig.MAX_MARS_SCALE_PERCENT.toFloat(),
            step = 1f,
            onValueChange = { onMarsScaleChange(it.roundToInt()) },
        )
        Text(
            text = if (config.marsScalePercent == WallpaperConfig.DEFAULT_MARS_SCALE_PERCENT) {
                stringResource(R.string.mars_scale_caption_default)
            } else {
                stringResource(R.string.mars_scale_caption_manual)
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )

        HorizontalDivider(color = colors.outlineVariant)

        Text(
            text = stringResource(R.string.label_mars_position),
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurface,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EarthPositionPreset.entries.forEach { preset ->
                OptionChip(
                    selected = activePreset == preset,
                    label = when (preset) {
                        EarthPositionPreset.CENTER -> stringResource(R.string.position_center)
                        EarthPositionPreset.BOTTOM -> stringResource(R.string.position_bottom)
                        EarthPositionPreset.TOP -> stringResource(R.string.position_top)
                        EarthPositionPreset.BOTTOM_LEFT -> stringResource(R.string.position_bottom_left)
                        EarthPositionPreset.BOTTOM_RIGHT -> stringResource(R.string.position_bottom_right)
                    },
                    onClick = { onMarsPositionPresetChange(preset) },
                )
            }
        }
        val showOffsets = offsetsExpanded || activePreset == null
        TextButton(onClick = { offsetsExpanded = !offsetsExpanded }, enabled = activePreset != null) {
            Text(
                text = stringResource(
                    if (showOffsets) R.string.action_position_fine_tune_hide else R.string.action_position_fine_tune,
                ),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (showOffsets) {
            SettingSlider(
                label = stringResource(R.string.label_offset_x),
                valueText = stringResource(R.string.offset_value_percent, (config.marsOffsetX * 100f).roundToInt()),
                value = config.marsOffsetX,
                valueRange = WallpaperConfig.MIN_MARS_OFFSET..WallpaperConfig.MAX_MARS_OFFSET,
                step = 0.01f,
                onValueChange = onMarsOffsetXChange,
            )
            SettingSlider(
                label = stringResource(R.string.label_offset_y),
                valueText = stringResource(R.string.offset_value_percent, (config.marsOffsetY * 100f).roundToInt()),
                value = config.marsOffsetY,
                valueRange = WallpaperConfig.MIN_MARS_OFFSET..WallpaperConfig.MAX_MARS_OFFSET,
                step = 0.01f,
                onValueChange = onMarsOffsetYChange,
            )
        }

        HorizontalDivider(color = colors.outlineVariant)

        Text(
            text = stringResource(R.string.label_mars_sync_mode),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        SegmentedChoiceRow(
            options = SyncMode.entries.toList(),
            selected = config.marsSyncMode,
            label = { mode ->
                when (mode) {
                    SyncMode.REAL_TIME_UTC -> stringResource(R.string.mars_sync_mode_utc)
                    SyncMode.DECORATIVE -> stringResource(R.string.sync_mode_decorative)
                }
            },
            onSelect = onMarsSyncModeChange,
        )

        if (config.marsSyncMode == SyncMode.REAL_TIME_UTC) {
            Text(
                text = stringResource(R.string.label_mars_camera_anchor),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
            SegmentedChoiceRow(
                options = CameraAnchor.entries.toList(),
                selected = config.marsCameraAnchor,
                label = { anchor ->
                    when (anchor) {
                        CameraAnchor.USER_TIMEZONE -> stringResource(R.string.mars_camera_anchor_subsolar)
                        CameraAnchor.TERMINATOR_VIEW -> stringResource(R.string.mars_camera_anchor_terminator)
                    }
                },
                onSelect = onMarsCameraAnchorChange,
            )
            val customLon = config.marsCustomLongitudeDeg
            SettingSlider(
                label = stringResource(R.string.label_mars_longitude),
                valueText = formatLongitudeText(customLon ?: 0f) +
                    if (customLon == null) stringResource(R.string.longitude_auto_suffix) else "",
                value = customLon ?: 0f,
                valueRange = WallpaperConfig.MIN_LONGITUDE_DEG..WallpaperConfig.MAX_LONGITUDE_DEG,
                step = 1f,
                onValueChange = onMarsCustomLongitudeChange,
            )
            if (customLon != null) {
                TextButton(onClick = onResetMarsCustomLongitude) {
                    Text(
                        text = stringResource(R.string.action_mars_reset_longitude),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        } else {
            SwitchSettingRow(
                title = stringResource(R.string.label_mars_decorative_tilt_spin),
                description = stringResource(R.string.desc_mars_decorative_tilt_spin),
                checked = config.marsDecorativeTiltSpinEnabled,
                onCheckedChange = onMarsDecorativeTiltSpinChange,
            )
            SettingSlider(
                label = stringResource(R.string.label_mars_decorative_speed),
                valueText = stringResource(R.string.decorative_speed_value, config.marsDecorativeSpeedMultiplier),
                value = config.marsDecorativeSpeedMultiplier,
                valueRange = WallpaperConfig.MIN_DECORATIVE_SPEED..WallpaperConfig.MAX_DECORATIVE_SPEED,
                step = 0.1f,
                onValueChange = onMarsDecorativeSpeedChange,
            )
        }
    }
}

@Composable
private fun MarsOlympusAndMoonsSection(
    config: WallpaperConfig,
    onMarsOlympusHighlightChange: (Boolean) -> Unit,
    onMarsMoonsEnabledChange: (Boolean) -> Unit,
    onMarsMoonsScaleChange: (Float) -> Unit,
    onMarsOrbitLinesChange: (Boolean) -> Unit,
    onMarsMoonLabelsChange: (Boolean) -> Unit,
) {
    val divider = MaterialTheme.colorScheme.outlineVariant
    SectionCard(title = stringResource(R.string.section_mars_olympus_moons_title)) {
        SwitchSettingRow(
            title = stringResource(R.string.label_mars_olympus_highlight),
            description = stringResource(R.string.desc_mars_olympus_highlight),
            checked = config.marsOlympusHighlightEnabled,
            onCheckedChange = onMarsOlympusHighlightChange,
        )
        HorizontalDivider(color = divider)
        SwitchSettingRow(
            title = stringResource(R.string.label_mars_moons_enabled),
            description = stringResource(R.string.desc_mars_moons_enabled),
            checked = config.marsMoonsEnabled,
            onCheckedChange = onMarsMoonsEnabledChange,
        )
        if (config.marsMoonsEnabled) {
            SettingSlider(
                label = stringResource(R.string.label_mars_moons_scale),
                valueText = stringResource(R.string.mars_moons_scale_value, config.marsMoonsScaleMultiplier),
                value = config.marsMoonsScaleMultiplier,
                valueRange = WallpaperConfig.MIN_MARS_MOONS_SCALE..WallpaperConfig.MAX_MARS_MOONS_SCALE,
                step = 0.5f,
                onValueChange = onMarsMoonsScaleChange,
            )
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_mars_orbit_lines),
                description = stringResource(R.string.desc_mars_orbit_lines),
                checked = config.marsOrbitLinesEnabled,
                onCheckedChange = onMarsOrbitLinesChange,
            )
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_mars_moon_labels),
                description = stringResource(R.string.desc_mars_moon_labels),
                checked = config.marsMoonLabelsEnabled,
                onCheckedChange = onMarsMoonLabelsChange,
            )
        }
    }
}

@Composable
private fun MarsRoversSection(
    config: WallpaperConfig,
    roverSyncStatus: RoverSyncStatus,
    onMarsRoversEnabledChange: (Boolean) -> Unit,
    onMarsRoverShowInactiveChange: (Boolean) -> Unit,
    onMarsRoverLabelsChange: (Boolean) -> Unit,
    onMarsRoverShowLastContactChange: (Boolean) -> Unit,
    onMarsRoverMarkerSizeChange: (Float) -> Unit,
    onMarsShowIngenuityChange: (Boolean) -> Unit,
    onMarsRoverOnlineSyncChange: (Boolean) -> Unit,
    onGrantMarsRoverConsent: () -> Unit,
    onRevokeMarsRoverConsent: () -> Unit,
    onRefreshMarsRovers: () -> Unit,
) {
    val divider = MaterialTheme.colorScheme.outlineVariant
    var showConsentDialog by rememberSaveable { mutableStateOf(false) }

    SectionCard(title = stringResource(R.string.section_mars_rovers_title)) {
        SwitchSettingRow(
            title = stringResource(R.string.label_mars_rovers_enabled),
            description = stringResource(R.string.desc_mars_rovers_enabled),
            checked = config.marsRoversEnabled,
            onCheckedChange = onMarsRoversEnabledChange,
        )
        if (config.marsRoversEnabled) {
            HorizontalDivider(color = divider)
            Text(
                text = stringResource(R.string.label_mars_rover_filter),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SegmentedChoiceRow(
                options = listOf(true, false),
                selected = config.marsRoverShowInactive,
                label = { showInactive ->
                    if (showInactive) {
                        stringResource(R.string.mars_rover_filter_all)
                    } else {
                        stringResource(R.string.mars_rover_filter_active)
                    }
                },
                onSelect = onMarsRoverShowInactiveChange,
            )
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_mars_rover_labels),
                description = stringResource(R.string.desc_mars_rover_labels),
                checked = config.marsRoverLabelsEnabled,
                onCheckedChange = onMarsRoverLabelsChange,
            )
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_mars_rover_last_contact),
                description = stringResource(R.string.desc_mars_rover_last_contact),
                checked = config.marsRoverShowLastContactDate,
                onCheckedChange = onMarsRoverShowLastContactChange,
            )
            HorizontalDivider(color = divider)
            SettingSlider(
                label = stringResource(R.string.label_mars_rover_marker_size),
                valueText = stringResource(R.string.mars_rover_marker_size_value, config.marsRoverMarkerSize),
                value = config.marsRoverMarkerSize,
                valueRange = WallpaperConfig.MIN_ROVER_MARKER_SIZE..WallpaperConfig.MAX_ROVER_MARKER_SIZE,
                step = 0.1f,
                onValueChange = onMarsRoverMarkerSizeChange,
            )
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_mars_show_ingenuity),
                description = stringResource(R.string.desc_mars_show_ingenuity),
                checked = config.marsShowIngenuity,
                onCheckedChange = onMarsShowIngenuityChange,
            )
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_mars_rover_online_sync),
                description = stringResource(R.string.desc_mars_rover_online_sync),
                checked = config.marsRoverOnlineSyncEnabled && config.marsRoverNetworkConsentGranted,
                onCheckedChange = { enable ->
                    if (enable && !config.marsRoverNetworkConsentGranted) {
                        showConsentDialog = true
                    } else {
                        onMarsRoverOnlineSyncChange(enable)
                    }
                },
            )
            if (config.marsRoverOnlineSyncEnabled && config.marsRoverNetworkConsentGranted) {
                RoverSyncStatusCard(
                    status = roverSyncStatus,
                    onRefresh = onRefreshMarsRovers,
                    onRevoke = onRevokeMarsRoverConsent,
                )
            }
        }
    }

    if (showConsentDialog) {
        RoverNetworkConsentDialog(
            onAllow = {
                showConsentDialog = false
                onGrantMarsRoverConsent()
            },
            onStayOffline = { showConsentDialog = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoverSyncStatusCard(
    status: RoverSyncStatus,
    onRefresh: () -> Unit,
    onRevoke: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val timeFormat = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val dotColor = when (status) {
        RoverSyncStatus.Disabled -> colors.outline
        RoverSyncStatus.Syncing -> colors.primary
        is RoverSyncStatus.Cached -> colors.tertiary
        is RoverSyncStatus.FallbackOffline -> colors.error
    }
    val statusText = when (status) {
        RoverSyncStatus.Disabled -> stringResource(R.string.rover_sync_status_disabled)
        RoverSyncStatus.Syncing -> stringResource(R.string.rover_sync_status_syncing)
        is RoverSyncStatus.Cached -> stringResource(
            R.string.rover_sync_status_cached,
            timeFormat.format(Date(status.updatedEpochMillis)),
        )
        is RoverSyncStatus.FallbackOffline -> stringResource(
            R.string.rover_sync_status_fallback,
            status.reason,
        )
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.surfaceContainerHigh,
        shape = SettingsPlateShape,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.rover_sync_status_title),
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(dotColor, CircleShape),
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Text(
                text = stringResource(R.string.rover_sync_transparency),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Button(
                    onClick = onRefresh,
                    enabled = status !is RoverSyncStatus.Syncing,
                ) {
                    Text(text = stringResource(R.string.action_rover_refresh_now), maxLines = 2)
                }
                TextButton(onClick = onRevoke) {
                    Text(
                        text = stringResource(R.string.action_rover_revoke_network),
                        color = colors.error,
                        maxLines = 2,
                    )
                }
            }
        }
    }
}

@Composable
private fun RoverNetworkConsentDialog(
    onAllow: () -> Unit,
    onStayOffline: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onStayOffline,
        title = { Text(text = stringResource(R.string.dialog_rover_consent_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.dialog_rover_consent_why_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.dialog_rover_consent_why_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.dialog_rover_consent_where_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.dialog_rover_consent_host_mmgis),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onAllow) {
                Text(text = stringResource(R.string.dialog_rover_consent_allow))
            }
        },
        dismissButton = {
            TextButton(onClick = onStayOffline) {
                Text(text = stringResource(R.string.dialog_rover_consent_decline))
            }
        },
    )
}

@Composable
private fun MarsSkyAndPlanetsSection(
    config: WallpaperConfig,
    onMarsStarCatalogTierChange: (StarCatalogTier) -> Unit,
    onMarsMilkyWayChange: (Boolean) -> Unit,
    onMarsWowLayerChange: (Boolean) -> Unit,
    onMarsWowLabelsChange: (Boolean) -> Unit,
    onMarsWowLabelModeChange: (WowLabelMode) -> Unit,
    onMarsWowScaleChange: (Float) -> Unit,
    onMarsSolarPlanetsChange: (Boolean) -> Unit,
    onMarsSolarPlanetsScaleChange: (Float) -> Unit,
    onMarsSolarPlanetLabelsChange: (Boolean) -> Unit,
) {
    val divider = MaterialTheme.colorScheme.outlineVariant
    SectionCard(title = stringResource(R.string.section_mars_sky_planets_title)) {
        InfoTile(text = stringResource(R.string.hint_mars_sky_occlusion))

        Text(
            text = stringResource(R.string.label_mars_star_catalog),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ChipChoiceRow(
            options = StarCatalogTier.entries.toList(),
            selected = config.marsStarCatalogTier,
            label = { tier ->
                when (tier) {
                    StarCatalogTier.BSC5_STANDARD -> stringResource(R.string.catalog_bsc5)
                    StarCatalogTier.HYG_HIGH -> stringResource(R.string.catalog_hyg)
                }
            },
            onSelect = onMarsStarCatalogTierChange,
        )
        if (config.marsStarCatalogTier == StarCatalogTier.HYG_HIGH) {
            Text(
                text = stringResource(R.string.desc_mars_catalog_preview_cap),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider(color = divider)
        SwitchSettingRow(
            title = stringResource(R.string.label_mars_milky_way),
            description = stringResource(R.string.desc_mars_milky_way),
            checked = config.marsMilkyWayEnabled,
            onCheckedChange = onMarsMilkyWayChange,
        )
        HorizontalDivider(color = divider)
        SwitchSettingRow(
            title = stringResource(R.string.label_mars_wow_layer),
            description = stringResource(R.string.desc_mars_wow_layer),
            checked = config.marsWowLayerEnabled,
            onCheckedChange = onMarsWowLayerChange,
        )
        if (config.marsWowLayerEnabled) {
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_mars_wow_labels),
                description = stringResource(R.string.desc_mars_wow_labels),
                checked = config.marsWowLabelsEnabled,
                onCheckedChange = onMarsWowLabelsChange,
            )
            if (config.marsWowLabelsEnabled) {
                Text(
                    text = stringResource(R.string.label_mars_wow_label_mode),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ChipChoiceRow(
                    options = WowLabelMode.entries.toList(),
                    selected = config.marsWowLabelMode,
                    label = { mode ->
                        when (mode) {
                            WowLabelMode.ON_AIM -> stringResource(R.string.wow_label_on_aim)
                            WowLabelMode.ALWAYS -> stringResource(R.string.wow_label_always)
                            WowLabelMode.TIMED_PULSE -> stringResource(R.string.wow_label_timed_pulse)
                        }
                    },
                    onSelect = onMarsWowLabelModeChange,
                )
            }
            SettingSlider(
                label = stringResource(R.string.label_mars_wow_scale),
                valueText = stringResource(R.string.wow_scale_value, config.marsWowScaleMultiplier),
                value = config.marsWowScaleMultiplier,
                valueRange = WallpaperConfig.MIN_WOW_SCALE..WallpaperConfig.MAX_WOW_SCALE,
                step = 0.1f,
                onValueChange = onMarsWowScaleChange,
            )
        }

        HorizontalDivider(color = divider)
        SwitchSettingRow(
            title = stringResource(R.string.label_mars_solar_planets),
            description = stringResource(R.string.desc_mars_solar_planets),
            checked = config.marsSolarPlanetsEnabled,
            onCheckedChange = onMarsSolarPlanetsChange,
        )
        if (config.marsSolarPlanetsEnabled) {
            SettingSlider(
                label = stringResource(R.string.label_mars_solar_planets_scale),
                valueText = stringResource(
                    R.string.mars_solar_planets_scale_value,
                    config.marsSolarPlanetsScaleMultiplier,
                ),
                value = config.marsSolarPlanetsScaleMultiplier,
                valueRange = WallpaperConfig.MIN_SOLAR_PLANETS_SCALE..WallpaperConfig.MAX_SOLAR_PLANETS_SCALE,
                step = 0.5f,
                onValueChange = onMarsSolarPlanetsScaleChange,
            )
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_mars_solar_planet_labels),
                description = stringResource(R.string.desc_mars_solar_planet_labels),
                checked = config.marsSolarPlanetLabelsEnabled,
                onCheckedChange = onMarsSolarPlanetLabelsChange,
            )
        }
    }
}

// endregion

// region Section 5: parallax

@Composable
private fun ParallaxSection(
    config: WallpaperConfig,
    onParallaxStrengthChange: (Float) -> Unit,
    onAutoCenterChange: (Boolean) -> Unit,
    onLauncherSwipeParallaxChange: (Boolean) -> Unit,
) {
    val sensorsDisabled = config.parallaxStrengthDeg <= 0.01f
    SectionCard(title = stringResource(R.string.section_parallax_title)) {
        SettingSlider(
            label = stringResource(R.string.label_parallax_strength),
            valueText = if (sensorsDisabled) {
                stringResource(R.string.parallax_sensors_disabled)
            } else {
                stringResource(R.string.parallax_value_deg, config.parallaxStrengthDeg)
            },
            value = config.parallaxStrengthDeg,
            valueRange = WallpaperConfig.MIN_PARALLAX_DEG..WallpaperConfig.MAX_PARALLAX_DEG,
            step = 0.5f,
            onValueChange = onParallaxStrengthChange,
            valueColor = if (sensorsDisabled) MaterialTheme.colorScheme.error else Color.Unspecified,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SwitchSettingRow(
            title = stringResource(R.string.label_auto_center),
            description = stringResource(R.string.desc_auto_center),
            checked = config.autoCenterEnabled,
            onCheckedChange = onAutoCenterChange,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SwitchSettingRow(
            title = stringResource(R.string.label_launcher_swipe_parallax),
            description = stringResource(R.string.desc_launcher_swipe_parallax),
            checked = config.launcherSwipeParallax,
            onCheckedChange = onLauncherSwipeParallaxChange,
        )
    }
}

// endregion

// region Section 6: performance and appearance

@Composable
private fun PerformanceSection(
    config: WallpaperConfig,
    onTextureQualityChange: (TextureQuality) -> Unit,
    onFpsTargetChange: (FpsTarget) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onOpenLicenses: () -> Unit,
    onRequestReset: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isHighPowerPreset =
        config.fpsTarget == FpsTarget.SMOOTH_60 && config.textureQuality == TextureQuality.HIGH_4K
    val dynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    SectionCard(title = stringResource(R.string.section_performance_title)) {
        Text(
            text = stringResource(R.string.label_texture_quality),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        ChipChoiceRow(
            options = TextureQuality.entries.toList(),
            selected = config.textureQuality,
            label = { quality ->
                when (quality) {
                    TextureQuality.HIGH_4K -> stringResource(R.string.quality_4k_chip)
                    TextureQuality.MEDIUM_2K -> stringResource(R.string.quality_2k_chip)
                    TextureQuality.LOW_1K -> stringResource(R.string.quality_1k_chip)
                }
            },
            onSelect = onTextureQualityChange,
        )

        Text(
            text = stringResource(R.string.label_fps_target),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        ChipChoiceRow(
            options = FpsTarget.entries.toList(),
            selected = config.fpsTarget,
            label = { target ->
                when (target) {
                    FpsTarget.ECO_30 -> stringResource(R.string.fps_30_chip)
                    FpsTarget.SMOOTH_60 -> stringResource(R.string.fps_60_chip)
                }
            },
            onSelect = onFpsTargetChange,
        )
        Text(
            text = stringResource(R.string.desc_preview_quality_lock),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )

        if (isHighPowerPreset) {
            Surface(color = colors.primaryContainer, shape = SettingsPlateShape) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.warning_60fps_4k),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onPrimaryContainer,
                    )
                }
            }
        }

        HorizontalDivider(color = colors.outlineVariant)
        SwitchSettingRow(
            title = stringResource(R.string.label_dynamic_color),
            description = stringResource(
                if (dynamicColorSupported) R.string.desc_dynamic_color else R.string.desc_dynamic_color_unavailable,
            ),
            checked = config.dynamicColorEnabled && dynamicColorSupported,
            onCheckedChange = onDynamicColorChange,
            enabled = dynamicColorSupported,
        )

        HorizontalDivider(color = colors.outlineVariant)
        val isSamsungDevice = remember { Build.MANUFACTURER.equals("samsung", ignoreCase = true) }
        Text(
            text = stringResource(
                if (isSamsungDevice) R.string.section_battery_oneui_title else R.string.section_battery_generic_title,
            ),
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurface,
        )
        InfoTile(text = stringResource(R.string.tip_battery_saver))
        InfoTile(text = stringResource(R.string.info_background_aod))
        InfoTile(
            text = stringResource(
                if (isSamsungDevice) R.string.info_lock_screen_oneui else R.string.info_lock_screen_generic,
            ),
        )

        OutlinedButton(
            onClick = onOpenLicenses,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                modifier = Modifier
                    .size(18.dp)
                    .padding(end = 6.dp),
            )
            Text(
                text = stringResource(R.string.action_nasa_licenses),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        OutlinedButton(
            onClick = onRequestReset,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
            border = BorderStroke(1.dp, colors.error.copy(alpha = 0.6f)),
        ) {
            Text(
                text = stringResource(R.string.action_reset_defaults),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        AuthorAttributionFooter()
    }
}

@Composable
private fun AuthorAttributionFooter(modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "${stringResource(R.string.app_version_format, BuildConfig.VERSION_NAME)} · ${stringResource(R.string.app_author_credit)}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextButton(
            onClick = { runCatching { uriHandler.openUri(AUTHOR_GITHUB_URL) } },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = stringResource(R.string.app_author_github_label),
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun NasaLicensesDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.dialog_licenses_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.dialog_licenses_body),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = stringResource(R.string.dialog_licenses_orbit_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.dialog_licenses_orbit_body),
                    style = MaterialTheme.typography.bodySmall,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                AuthorAttributionFooter()
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_close))
            }
        },
    )
}

// endregion

// region Shared building blocks

@Composable
internal fun SectionCard(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SettingsCardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            content()
        }
    }
}

@Composable
private fun StatusBadge(
    text: String,
    contentColor: Color,
) {
    Surface(
        color = PreviewOverlay,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.3f)),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun NewFeatureBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            text = stringResource(R.string.badge_new),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun SwitchSettingRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    showNewBadge: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showNewBadge) NewFeatureBadge()
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Labelled slider with a tabular-figure value badge; snaps to [step] and ignores no-op moves. */
@Composable
internal fun SettingSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    onValueChange: (Float) -> Unit,
    valueColor: Color = Color.Unspecified,
    showNewBadge: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showNewBadge) NewFeatureBadge()
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(
                    text = valueText,
                    style = NumericBadgeStyle,
                    color = if (valueColor == Color.Unspecified) MaterialTheme.colorScheme.onSurface else valueColor,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = { raw ->
                val snapped = ((raw / step).roundToInt() * step)
                    .coerceIn(valueRange.start, valueRange.endInclusive)
                if (abs(snapped - value) > step / 2f) onValueChange(snapped)
            },
            valueRange = valueRange,
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

@Composable
internal fun OptionChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else null,
                ),
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChipChoiceRow(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { option ->
            OptionChip(
                selected = option == selected,
                label = label(option),
                onClick = { onSelect(option) },
            )
        }
    }
}

@Composable
internal fun <T> SegmentedChoiceRow(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                colors = settingSegmentedColors(),
                icon = {},
            ) {
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun InfoTile(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = SettingsPlateShape,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
internal fun settingSegmentedColors() = SegmentedButtonDefaults.colors(
    activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
    activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    activeBorderColor = MaterialTheme.colorScheme.primary,
    inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    inactiveBorderColor = MaterialTheme.colorScheme.outlineVariant,
)

// endregion

@Composable
fun CosmicGlobePlaceholder(
    config: WallpaperConfig,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(color = PureOledBlack)

        if (config.wallpaperMode != WallpaperMode.EARTH) {
            val starCoords = listOf(
                Offset(0.14f, 0.20f),
                Offset(0.26f, 0.78f),
                Offset(0.84f, 0.24f),
                Offset(0.76f, 0.74f),
                Offset(0.91f, 0.52f),
                Offset(0.09f, 0.56f),
                Offset(0.36f, 0.14f),
                Offset(0.65f, 0.16f),
            )
            starCoords.forEach { norm ->
                drawCircle(
                    color = Color(0xCCDCE8FF),
                    radius = 1.6.dp.toPx(),
                    center = Offset(size.width * norm.x, size.height * norm.y),
                )
            }
        }

        if (config.wallpaperMode == WallpaperMode.STARRY_SKY) {
            return@Canvas
        }

        if (config.wallpaperMode == WallpaperMode.MARS) {
            val marsCenter = Offset(size.width * 0.5f, size.height * 0.52f)
            val marsRadius = size.minDimension * 0.34f
            val glowRadius = marsRadius * 1.22f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        MarsLightRust.copy(alpha = 0.28f),
                        MarsDeepRust.copy(alpha = 0.10f),
                        Color.Transparent,
                    ),
                    center = marsCenter,
                    radius = glowRadius,
                ),
                radius = glowRadius,
                center = marsCenter,
            )
            val marsDayShift = if (config.marsCameraAnchor == CameraAnchor.TERMINATOR_VIEW) 0.18f else 0.42f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        MarsLightRust,
                        MarsDeepRust,
                        MarsNightShadow,
                        PureOledBlack,
                    ),
                    center = Offset(marsCenter.x - marsRadius * marsDayShift, marsCenter.y - marsRadius * 0.22f),
                    radius = marsRadius * 1.65f,
                ),
                radius = marsRadius,
                center = marsCenter,
            )
            if (config.marsOlympusHighlightEnabled) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0x66FFD2B8),
                            Color.Transparent,
                        ),
                        center = Offset(marsCenter.x - marsRadius * 0.28f, marsCenter.y - marsRadius * 0.20f),
                        radius = marsRadius * 0.24f,
                    ),
                    radius = marsRadius * 0.24f,
                    center = Offset(marsCenter.x - marsRadius * 0.28f, marsCenter.y - marsRadius * 0.20f),
                )
            }
            if (config.marsMoonsEnabled) {
                drawCircle(
                    color = Color(0xFFB8A99A),
                    radius = 3.2.dp.toPx(),
                    center = Offset(marsCenter.x + marsRadius * 1.48f, marsCenter.y - marsRadius * 0.32f),
                )
                drawCircle(
                    color = Color(0xFF9C9084),
                    radius = 2.0.dp.toPx(),
                    center = Offset(marsCenter.x - marsRadius * 1.65f, marsCenter.y + marsRadius * 0.44f),
                )
            }
            return@Canvas
        }

        val includeMoon = config.wallpaperMode == WallpaperMode.EARTH_MOON_SPACE && config.moonEnabled
        val center = Offset(
            x = size.width * if (includeMoon) 0.43f else 0.5f,
            y = size.height * 0.52f,
        )
        val radius = size.minDimension * if (includeMoon) 0.30f else 0.35f
        val atmosRadius = radius * 1.24f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    EarthOceanBlue.copy(alpha = 0.36f),
                    EarthDeepBlue.copy(alpha = 0.14f),
                    Color.Transparent,
                ),
                center = center,
                radius = atmosRadius,
            ),
            radius = atmosRadius,
            center = center,
        )

        val dayShift = if (config.cameraAnchor == CameraAnchor.TERMINATOR_VIEW) 0.15f else 0.42f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    EarthOceanBlue,
                    EarthDeepBlue,
                    Color(0xFF0A1633),
                    Color(0xFF030712),
                ),
                center = Offset(center.x - radius * dayShift, center.y - radius * 0.25f),
                radius = radius * 1.65f,
            ),
            radius = radius,
            center = center,
        )

        if (config.cloudMode != CloudMode.OFF) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (config.cloudShadowsEnabled) 0.22f else 0.13f),
                        Color.Transparent,
                    ),
                    center = Offset(center.x - radius * 0.35f, center.y - radius * 0.2f),
                    radius = radius * 0.95f,
                ),
                radius = radius,
                center = center,
            )
        }

        if (includeMoon) {
            val moonCenter = Offset(center.x + radius * 1.85f, center.y - radius * 0.35f)
            val moonRadius = radius * 0.27f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFFD8DCE3), Color(0xFF3F4654), PureOledBlack),
                    center = Offset(moonCenter.x - moonRadius * 0.3f, moonCenter.y),
                    radius = moonRadius * 1.4f,
                ),
                radius = moonRadius,
                center = moonCenter,
            )
        }
    }
}

@Composable
private fun formatLatitudeText(latDeg: Float): String {
    val rounded = ((latDeg * 10f).roundToInt() / 10f)
    return when {
        abs(rounded) < 0.05f -> stringResource(R.string.latitude_zero)
        rounded > 0f -> stringResource(R.string.latitude_north, rounded)
        else -> stringResource(R.string.latitude_south, abs(rounded))
    }
}

@Composable
private fun formatLongitudeText(lonDeg: Float): String {
    val rounded = ((lonDeg * 10f).roundToInt() / 10f)
    return when {
        abs(rounded) < 0.05f -> stringResource(R.string.longitude_zero)
        rounded > 0f -> stringResource(R.string.longitude_east, rounded)
        else -> stringResource(R.string.longitude_west, abs(rounded))
    }
}
