package com.ecosystem.earthwallpaper.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

interface WallpaperSettingsSource {
    val configFlow: Flow<WallpaperConfig>
    suspend fun update(transform: (WallpaperConfig) -> WallpaperConfig)
    suspend fun resetToDefaults()
}

private val Context.wallpaperDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "earth_wallpaper_prefs",
)

class DataStoreSettingsRepository(context: Context) : WallpaperSettingsSource {
    private val appContext: Context = context.applicationContext

    override val configFlow: Flow<WallpaperConfig> = appContext.wallpaperDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> prefs.toWallpaperConfig() }

    override suspend fun update(transform: (WallpaperConfig) -> WallpaperConfig) {
        appContext.wallpaperDataStore.edit { prefs ->
            val current = prefs.toWallpaperConfig()
            val updated = transform(current).sanitized()
            prefs.writeWallpaperConfig(updated)
        }
    }

    override suspend fun resetToDefaults() {
        appContext.wallpaperDataStore.edit { prefs -> prefs.resetToDefaultConfig() }
    }

    private object Keys {
        val SYNC_MODE = stringPreferencesKey("sync_mode")
        val CAMERA_ANCHOR = stringPreferencesKey("camera_anchor")
        val CUSTOM_LONGITUDE_DEG = floatPreferencesKey("custom_longitude_deg")
        val DECORATIVE_SPEED = floatPreferencesKey("decorative_speed_multiplier")
        val PARALLAX_STRENGTH_DEG = floatPreferencesKey("parallax_strength_deg")
        val AUTO_CENTER_ENABLED = booleanPreferencesKey("auto_center_enabled")
        val LAUNCHER_SWIPE_PARALLAX = booleanPreferencesKey("launcher_swipe_parallax")
        val TEXTURE_QUALITY = stringPreferencesKey("texture_quality")
        val CLOUD_QUALITY = stringPreferencesKey("cloud_quality")
        val FPS_TARGET = stringPreferencesKey("fps_target")
        val WALLPAPER_MODE = stringPreferencesKey("wallpaper_mode")
        val CUSTOM_LATITUDE_DEG = floatPreferencesKey("custom_latitude_deg")
        val DECORATIVE_TILT_SPIN_ENABLED = booleanPreferencesKey("decorative_tilt_spin_enabled")
        val STAR_CATALOG_TIER = stringPreferencesKey("star_catalog_tier")
        val STAR_BLOOM_ENABLED = booleanPreferencesKey("star_bloom_enabled")
        val MILKY_WAY_ENABLED = booleanPreferencesKey("milky_way_enabled")
        val PLANETS_ENABLED = booleanPreferencesKey("planets_enabled")
        val WOW_LAYER_ENABLED = booleanPreferencesKey("wow_layer_enabled")
        val WOW_LABELS_ENABLED = booleanPreferencesKey("wow_labels_enabled")
        val WOW_LABEL_MODE = stringPreferencesKey("wow_label_mode")
        val WOW_SCALE_MULTIPLIER = floatPreferencesKey("wow_scale_multiplier")
        val MOON_ORBIT_SCALE = stringPreferencesKey("moon_orbit_scale")

        // Revision 0002
        val CLOUD_MODE = stringPreferencesKey("cloud_mode")
        val CLOUD_COVERAGE = floatPreferencesKey("cloud_coverage")
        val CLOUD_SPEED_MULTIPLIER = floatPreferencesKey("cloud_speed_multiplier")
        val CLOUD_SHADOWS_ENABLED = booleanPreferencesKey("cloud_shadows_enabled")
        val PRO_CLOUD_SOURCE = stringPreferencesKey("pro_cloud_source")
        val PRO_CLOUD_NETWORK_CONSENT_GRANTED =
            booleanPreferencesKey("pro_cloud_network_consent_granted")
        val EARTH_SCALE_PERCENT = intPreferencesKey("earth_scale_percent")
        val EARTH_CLOUD_AUTO_SCALE_ENABLED = booleanPreferencesKey("earth_cloud_auto_scale_enabled")
        val EARTH_OFFSET_X = floatPreferencesKey("earth_offset_x")
        val EARTH_OFFSET_Y = floatPreferencesKey("earth_offset_y")
        val MOON_ENABLED = booleanPreferencesKey("moon_enabled")
        val DYNAMIC_COLOR_ENABLED = booleanPreferencesKey("dynamic_color_enabled")

        // Revision 1000 — isolated Mars keys
        val MARS_SCALE_PERCENT = intPreferencesKey("mars_scale_percent")
        val MARS_OFFSET_X = floatPreferencesKey("mars_offset_x")
        val MARS_OFFSET_Y = floatPreferencesKey("mars_offset_y")
        val MARS_SYNC_MODE = stringPreferencesKey("mars_sync_mode")
        val MARS_CAMERA_ANCHOR = stringPreferencesKey("mars_camera_anchor")
        val MARS_CUSTOM_LONGITUDE_DEG = floatPreferencesKey("mars_custom_longitude_deg")
        val MARS_DECORATIVE_SPEED_MULTIPLIER = floatPreferencesKey("mars_decorative_speed_multiplier")
        val MARS_DECORATIVE_TILT_SPIN_ENABLED = booleanPreferencesKey("mars_decorative_tilt_spin_enabled")
        val MARS_OLYMPUS_HIGHLIGHT_ENABLED = booleanPreferencesKey("mars_olympus_highlight_enabled")
        val MARS_MOONS_ENABLED = booleanPreferencesKey("mars_moons_enabled")
        val MARS_MOONS_SCALE_MULTIPLIER = floatPreferencesKey("mars_moons_scale_multiplier")
        val MARS_ORBIT_LINES_ENABLED = booleanPreferencesKey("mars_orbit_lines_enabled")
        val MARS_MOON_LABELS_ENABLED = booleanPreferencesKey("mars_moon_labels_enabled")
        val MARS_ROVERS_ENABLED = booleanPreferencesKey("mars_rovers_enabled")
        val MARS_ROVER_LABELS_ENABLED = booleanPreferencesKey("mars_rover_labels_enabled")
        val MARS_ROVER_SHOW_LAST_CONTACT_DATE = booleanPreferencesKey("mars_rover_show_last_contact_date")
        val MARS_ROVER_SHOW_INACTIVE = booleanPreferencesKey("mars_rover_show_inactive")
        val MARS_ROVER_MARKER_SIZE = floatPreferencesKey("mars_rover_marker_size")
        val MARS_SHOW_INGENUITY = booleanPreferencesKey("mars_show_ingenuity")
        val MARS_ROVER_ONLINE_SYNC_ENABLED = booleanPreferencesKey("mars_rover_online_sync_enabled")
        val MARS_ROVER_NETWORK_CONSENT_GRANTED = booleanPreferencesKey("mars_rover_network_consent_granted")
        val MARS_STAR_CATALOG_TIER = stringPreferencesKey("mars_star_catalog_tier")
        val MARS_MILKY_WAY_ENABLED = booleanPreferencesKey("mars_milky_way_enabled")
        val MARS_WOW_LAYER_ENABLED = booleanPreferencesKey("mars_wow_layer_enabled")
        val MARS_WOW_LABELS_ENABLED = booleanPreferencesKey("mars_wow_labels_enabled")
        val MARS_WOW_LABEL_MODE = stringPreferencesKey("mars_wow_label_mode")
        val MARS_WOW_SCALE_MULTIPLIER = floatPreferencesKey("mars_wow_scale_multiplier")
        val MARS_SOLAR_PLANETS_ENABLED = booleanPreferencesKey("mars_solar_planets_enabled")
        val MARS_SOLAR_PLANETS_SCALE_MULTIPLIER = floatPreferencesKey("mars_solar_planets_scale_multiplier")
        val MARS_SOLAR_PLANET_LABELS_ENABLED = booleanPreferencesKey("mars_solar_planet_labels_enabled")

        // Revision 2000 — Earth orbital stations
        val ORBIT_SHOW_ISS = booleanPreferencesKey("orbit_show_iss")
        val ORBIT_SHOW_TIANGONG = booleanPreferencesKey("orbit_show_tiangong")
        val ORBIT_SPEED_MULTIPLIER = floatPreferencesKey("orbit_speed_multiplier")
        val ORBIT_STATION_SIZE_PRESET = stringPreferencesKey("orbit_station_size_preset")
        val ORBIT_LABELS_ENABLED = booleanPreferencesKey("orbit_labels_enabled")
        val ORBIT_TLE_AUTO_UPDATE_ENABLED = booleanPreferencesKey("orbit_tle_auto_update_enabled")
        val ORBIT_TLE_NETWORK_CONSENT_GRANTED = booleanPreferencesKey("orbit_tle_network_consent_granted")

        // Revision 2912 / 29121
        val CLOUD_DYNAMICS_ENABLED = booleanPreferencesKey("cloud_dynamics_enabled")
        val LEGACY_CLOUD_STORMS_LIGHTNING_ENABLED = booleanPreferencesKey("cloud_storms_lightning_enabled")
        val CLOUD_STORM_CLOUDS_ENABLED = booleanPreferencesKey("cloud_storm_clouds_enabled")
        val CLOUD_LIGHTNING_ENABLED = booleanPreferencesKey("cloud_lightning_enabled")
        val LEGACY_CLOUD_LIGHTNING_FREQUENCY_PERCENT = intPreferencesKey("cloud_lightning_frequency_percent")
        val LEGACY_CLOUD_LIGHTNING_AMOUNT_PERCENT = intPreferencesKey("cloud_lightning_amount_percent")
        val EARTH_MOON_SCALE_PERCENT = intPreferencesKey("earth_moon_scale_percent")

        // Revision 2912-2 — discrete natural lightning settings
        val CLOUD_LIGHTNING_INTENSITY_PRESET = stringPreferencesKey("cloud_lightning_intensity_preset")
        val CLOUD_LIGHTNING_SIZE_PRESET = stringPreferencesKey("cloud_lightning_size_preset")
        val CLOUD_LIGHTNING_BRANCHING_ENABLED = booleanPreferencesKey("cloud_lightning_branching_enabled")
        val CLOUD_LIGHTNING_CLOUD_GLOW_ENABLED = booleanPreferencesKey("cloud_lightning_cloud_glow_enabled")
        val CLOUD_LIGHTNING_FALLBACK_RANDOM_ENABLED = booleanPreferencesKey("cloud_lightning_fallback_random_enabled")
    }

    @Suppress("DEPRECATION")
    companion object {
        private const val LEGACY_DEFAULT_LIGHTNING_FREQ_PERCENT: Int = 40
        private const val LEGACY_DEFAULT_LIGHTNING_AMOUNT_PERCENT: Int = 35
        internal fun Preferences.toWallpaperConfig(): WallpaperConfig {
            val defaults = WallpaperConfig()
            val legacyCloudQuality = this[Keys.CLOUD_QUALITY]
            // Rev 2612 -> 0002 migration: derive the new cloud keys from legacy `cloud_quality`.
            val cloudMode = this[Keys.CLOUD_MODE]
                ?.let { enumOrDefault(it, defaults.cloudMode) }
                ?: if (legacyCloudQuality == CloudQuality.OFF.name) CloudMode.OFF else CloudMode.BASIC_PROCEDURAL
            val cloudShadowsEnabled = this[Keys.CLOUD_SHADOWS_ENABLED]
                ?: (legacyCloudQuality != CloudQuality.SIMPLE.name)
            val earthScalePercent = this[Keys.EARTH_SCALE_PERCENT] ?: defaults.earthScalePercent
            val earthCloudAutoScaleEnabled = this[Keys.EARTH_CLOUD_AUTO_SCALE_ENABLED]
                ?: defaults.earthCloudAutoScaleEnabled
            // Rev 2912 migration: v1.0.0 users effectively saw 120 % in Earth+Moon (cloud auto-scale).
            val hasLegacyEarthScale =
                this[Keys.EARTH_SCALE_PERCENT] != null || this[Keys.EARTH_CLOUD_AUTO_SCALE_ENABLED] != null
            val earthMoonScalePercent = this[Keys.EARTH_MOON_SCALE_PERCENT] ?: if (hasLegacyEarthScale) {
                if (cloudMode != CloudMode.OFF && earthCloudAutoScaleEnabled) {
                    WallpaperConfig.CLOUD_AUTO_SCALE_PERCENT
                } else {
                    earthScalePercent
                }
            } else {
                defaults.earthMoonScalePercent
            }
            // Rev 2912 -> 29121 migration: split legacy single toggle into storm clouds + night lightning.
            val legacyStormsLightning = this[Keys.LEGACY_CLOUD_STORMS_LIGHTNING_ENABLED] ?: false
            val cloudStormCloudsEnabled = this[Keys.CLOUD_STORM_CLOUDS_ENABLED] ?: legacyStormsLightning
            val cloudLightningEnabled = this[Keys.CLOUD_LIGHTNING_ENABLED] ?: legacyStormsLightning
            // Rev 29121 -> 2912-2 migration: map legacy frequency/amount percent sliders to intensity preset.
            val legacyLightningFreq = this[Keys.LEGACY_CLOUD_LIGHTNING_FREQUENCY_PERCENT]
            val legacyLightningAmount = this[Keys.LEGACY_CLOUD_LIGHTNING_AMOUNT_PERCENT]
            val cloudLightningIntensityPreset = this[Keys.CLOUD_LIGHTNING_INTENSITY_PRESET]
                ?.let { enumOrDefault(it, defaults.cloudLightningIntensityPreset) }
                ?: if (legacyLightningFreq != null || legacyLightningAmount != null) {
                    val avg = (
                        (legacyLightningFreq ?: LEGACY_DEFAULT_LIGHTNING_FREQ_PERCENT) +
                            (legacyLightningAmount ?: LEGACY_DEFAULT_LIGHTNING_AMOUNT_PERCENT)
                        ) / 2
                    when {
                        avg < 30 -> LightningIntensityPreset.LOW
                        avg <= 65 -> LightningIntensityPreset.MEDIUM
                        else -> LightningIntensityPreset.HIGH
                    }
                } else {
                    defaults.cloudLightningIntensityPreset
                }
            return WallpaperConfig(
                syncMode = enumOrDefault(this[Keys.SYNC_MODE], defaults.syncMode),
                cameraAnchor = enumOrDefault(this[Keys.CAMERA_ANCHOR], defaults.cameraAnchor),
                customLongitudeDeg = this[Keys.CUSTOM_LONGITUDE_DEG],
                decorativeSpeedMultiplier = this[Keys.DECORATIVE_SPEED]
                    ?: defaults.decorativeSpeedMultiplier,
                parallaxStrengthDeg = this[Keys.PARALLAX_STRENGTH_DEG]
                    ?: defaults.parallaxStrengthDeg,
                autoCenterEnabled = this[Keys.AUTO_CENTER_ENABLED]
                    ?: defaults.autoCenterEnabled,
                launcherSwipeParallax = this[Keys.LAUNCHER_SWIPE_PARALLAX]
                    ?: defaults.launcherSwipeParallax,
                textureQuality = enumOrDefault(this[Keys.TEXTURE_QUALITY], defaults.textureQuality),
                cloudQuality = enumOrDefault(this[Keys.CLOUD_QUALITY], defaults.cloudQuality),
                fpsTarget = enumOrDefault(this[Keys.FPS_TARGET], defaults.fpsTarget),
                wallpaperMode = enumOrDefault(this[Keys.WALLPAPER_MODE], defaults.wallpaperMode),
                customLatitudeDeg = this[Keys.CUSTOM_LATITUDE_DEG],
                decorativeTiltSpinEnabled = this[Keys.DECORATIVE_TILT_SPIN_ENABLED]
                    ?: defaults.decorativeTiltSpinEnabled,
                starCatalogTier = enumOrDefault(
                    this[Keys.STAR_CATALOG_TIER],
                    defaults.starCatalogTier,
                ),
                starBloomEnabled = this[Keys.STAR_BLOOM_ENABLED]
                    ?: defaults.starBloomEnabled,
                milkyWayEnabled = this[Keys.MILKY_WAY_ENABLED]
                    ?: defaults.milkyWayEnabled,
                planetsEnabled = this[Keys.PLANETS_ENABLED]
                    ?: defaults.planetsEnabled,
                wowLayerEnabled = this[Keys.WOW_LAYER_ENABLED]
                    ?: defaults.wowLayerEnabled,
                wowLabelsEnabled = this[Keys.WOW_LABELS_ENABLED]
                    ?: defaults.wowLabelsEnabled,
                wowLabelMode = enumOrDefault(this[Keys.WOW_LABEL_MODE], defaults.wowLabelMode),
                wowScaleMultiplier = this[Keys.WOW_SCALE_MULTIPLIER]
                    ?: defaults.wowScaleMultiplier,
                moonOrbitScale = enumOrDefault(
                    this[Keys.MOON_ORBIT_SCALE],
                    defaults.moonOrbitScale,
                ),
                isPreviewOverride = false,
                cloudMode = cloudMode,
                cloudCoverage = this[Keys.CLOUD_COVERAGE] ?: defaults.cloudCoverage,
                cloudSpeedMultiplier = this[Keys.CLOUD_SPEED_MULTIPLIER]
                    ?: defaults.cloudSpeedMultiplier,
                cloudShadowsEnabled = cloudShadowsEnabled,
                proCloudSource = enumOrDefault(this[Keys.PRO_CLOUD_SOURCE], defaults.proCloudSource),
                proCloudNetworkConsentGranted = this[Keys.PRO_CLOUD_NETWORK_CONSENT_GRANTED]
                    ?: defaults.proCloudNetworkConsentGranted,
                earthScalePercent = earthScalePercent,
                earthCloudAutoScaleEnabled = earthCloudAutoScaleEnabled,
                earthOffsetX = this[Keys.EARTH_OFFSET_X] ?: defaults.earthOffsetX,
                earthOffsetY = this[Keys.EARTH_OFFSET_Y] ?: defaults.earthOffsetY,
                moonEnabled = this[Keys.MOON_ENABLED] ?: defaults.moonEnabled,
                dynamicColorEnabled = this[Keys.DYNAMIC_COLOR_ENABLED] ?: defaults.dynamicColorEnabled,
                marsScalePercent = this[Keys.MARS_SCALE_PERCENT] ?: defaults.marsScalePercent,
                marsOffsetX = this[Keys.MARS_OFFSET_X] ?: defaults.marsOffsetX,
                marsOffsetY = this[Keys.MARS_OFFSET_Y] ?: defaults.marsOffsetY,
                marsSyncMode = enumOrDefault(this[Keys.MARS_SYNC_MODE], defaults.marsSyncMode),
                marsCameraAnchor = enumOrDefault(this[Keys.MARS_CAMERA_ANCHOR], defaults.marsCameraAnchor),
                marsCustomLongitudeDeg = this[Keys.MARS_CUSTOM_LONGITUDE_DEG],
                marsDecorativeSpeedMultiplier = this[Keys.MARS_DECORATIVE_SPEED_MULTIPLIER]
                    ?: defaults.marsDecorativeSpeedMultiplier,
                marsDecorativeTiltSpinEnabled = this[Keys.MARS_DECORATIVE_TILT_SPIN_ENABLED]
                    ?: defaults.marsDecorativeTiltSpinEnabled,
                marsOlympusHighlightEnabled = this[Keys.MARS_OLYMPUS_HIGHLIGHT_ENABLED]
                    ?: defaults.marsOlympusHighlightEnabled,
                marsMoonsEnabled = this[Keys.MARS_MOONS_ENABLED] ?: defaults.marsMoonsEnabled,
                marsMoonsScaleMultiplier = this[Keys.MARS_MOONS_SCALE_MULTIPLIER]
                    ?: defaults.marsMoonsScaleMultiplier,
                marsOrbitLinesEnabled = this[Keys.MARS_ORBIT_LINES_ENABLED]
                    ?: defaults.marsOrbitLinesEnabled,
                marsMoonLabelsEnabled = this[Keys.MARS_MOON_LABELS_ENABLED]
                    ?: defaults.marsMoonLabelsEnabled,
                marsRoversEnabled = this[Keys.MARS_ROVERS_ENABLED] ?: defaults.marsRoversEnabled,
                marsRoverLabelsEnabled = this[Keys.MARS_ROVER_LABELS_ENABLED]
                    ?: defaults.marsRoverLabelsEnabled,
                marsRoverShowLastContactDate = this[Keys.MARS_ROVER_SHOW_LAST_CONTACT_DATE]
                    ?: defaults.marsRoverShowLastContactDate,
                marsRoverShowInactive = this[Keys.MARS_ROVER_SHOW_INACTIVE]
                    ?: defaults.marsRoverShowInactive,
                marsRoverMarkerSize = this[Keys.MARS_ROVER_MARKER_SIZE] ?: defaults.marsRoverMarkerSize,
                marsShowIngenuity = this[Keys.MARS_SHOW_INGENUITY] ?: defaults.marsShowIngenuity,
                marsRoverOnlineSyncEnabled = this[Keys.MARS_ROVER_ONLINE_SYNC_ENABLED]
                    ?: defaults.marsRoverOnlineSyncEnabled,
                marsRoverNetworkConsentGranted = this[Keys.MARS_ROVER_NETWORK_CONSENT_GRANTED]
                    ?: defaults.marsRoverNetworkConsentGranted,
                marsStarCatalogTier = enumOrDefault(
                    this[Keys.MARS_STAR_CATALOG_TIER],
                    defaults.marsStarCatalogTier,
                ),
                marsMilkyWayEnabled = this[Keys.MARS_MILKY_WAY_ENABLED] ?: defaults.marsMilkyWayEnabled,
                marsWowLayerEnabled = this[Keys.MARS_WOW_LAYER_ENABLED] ?: defaults.marsWowLayerEnabled,
                marsWowLabelsEnabled = this[Keys.MARS_WOW_LABELS_ENABLED] ?: defaults.marsWowLabelsEnabled,
                marsWowLabelMode = enumOrDefault(
                    this[Keys.MARS_WOW_LABEL_MODE],
                    defaults.marsWowLabelMode,
                ),
                marsWowScaleMultiplier = this[Keys.MARS_WOW_SCALE_MULTIPLIER]
                    ?: defaults.marsWowScaleMultiplier,
                marsSolarPlanetsEnabled = this[Keys.MARS_SOLAR_PLANETS_ENABLED]
                    ?: defaults.marsSolarPlanetsEnabled,
                marsSolarPlanetsScaleMultiplier = this[Keys.MARS_SOLAR_PLANETS_SCALE_MULTIPLIER]
                    ?: defaults.marsSolarPlanetsScaleMultiplier,
                marsSolarPlanetLabelsEnabled = this[Keys.MARS_SOLAR_PLANET_LABELS_ENABLED]
                    ?: defaults.marsSolarPlanetLabelsEnabled,
                orbitShowIss = this[Keys.ORBIT_SHOW_ISS] ?: defaults.orbitShowIss,
                orbitShowTiangong = this[Keys.ORBIT_SHOW_TIANGONG] ?: defaults.orbitShowTiangong,
                orbitSpeedMultiplier = this[Keys.ORBIT_SPEED_MULTIPLIER] ?: defaults.orbitSpeedMultiplier,
                orbitStationSizePreset = enumOrDefault(
                    this[Keys.ORBIT_STATION_SIZE_PRESET],
                    defaults.orbitStationSizePreset,
                ),
                orbitLabelsEnabled = this[Keys.ORBIT_LABELS_ENABLED] ?: defaults.orbitLabelsEnabled,
                orbitTleAutoUpdateEnabled = this[Keys.ORBIT_TLE_AUTO_UPDATE_ENABLED]
                    ?: defaults.orbitTleAutoUpdateEnabled,
                orbitTleNetworkConsentGranted = this[Keys.ORBIT_TLE_NETWORK_CONSENT_GRANTED]
                    ?: defaults.orbitTleNetworkConsentGranted,
                cloudDynamicsEnabled = this[Keys.CLOUD_DYNAMICS_ENABLED] ?: defaults.cloudDynamicsEnabled,
                cloudStormCloudsEnabled = cloudStormCloudsEnabled,
                cloudLightningEnabled = cloudLightningEnabled,
                earthMoonScalePercent = earthMoonScalePercent,
                cloudLightningIntensityPreset = cloudLightningIntensityPreset,
                cloudLightningSizePreset = enumOrDefault(
                    this[Keys.CLOUD_LIGHTNING_SIZE_PRESET],
                    defaults.cloudLightningSizePreset,
                ),
                cloudLightningBranchingEnabled = this[Keys.CLOUD_LIGHTNING_BRANCHING_ENABLED]
                    ?: defaults.cloudLightningBranchingEnabled,
                cloudLightningCloudGlowEnabled = this[Keys.CLOUD_LIGHTNING_CLOUD_GLOW_ENABLED]
                    ?: defaults.cloudLightningCloudGlowEnabled,
                cloudLightningFallbackRandomEnabled = this[Keys.CLOUD_LIGHTNING_FALLBACK_RANDOM_ENABLED]
                    ?: defaults.cloudLightningFallbackRandomEnabled,
            ).sanitized()
        }

        internal fun MutablePreferences.writeWallpaperConfig(config: WallpaperConfig) {
            this[Keys.SYNC_MODE] = config.syncMode.name
            this[Keys.CAMERA_ANCHOR] = config.cameraAnchor.name
            if (config.customLongitudeDeg != null) {
                this[Keys.CUSTOM_LONGITUDE_DEG] = config.customLongitudeDeg
            } else {
                remove(Keys.CUSTOM_LONGITUDE_DEG)
            }
            this[Keys.DECORATIVE_SPEED] = config.decorativeSpeedMultiplier
            this[Keys.PARALLAX_STRENGTH_DEG] = config.parallaxStrengthDeg
            this[Keys.AUTO_CENTER_ENABLED] = config.autoCenterEnabled
            this[Keys.LAUNCHER_SWIPE_PARALLAX] = config.launcherSwipeParallax
            this[Keys.TEXTURE_QUALITY] = config.textureQuality.name
            this[Keys.CLOUD_QUALITY] = config.cloudQuality.name
            this[Keys.FPS_TARGET] = config.fpsTarget.name
            this[Keys.WALLPAPER_MODE] = config.wallpaperMode.name
            if (config.customLatitudeDeg != null) {
                this[Keys.CUSTOM_LATITUDE_DEG] = config.customLatitudeDeg
            } else {
                remove(Keys.CUSTOM_LATITUDE_DEG)
            }
            this[Keys.DECORATIVE_TILT_SPIN_ENABLED] = config.decorativeTiltSpinEnabled
            this[Keys.STAR_CATALOG_TIER] = config.starCatalogTier.name
            this[Keys.STAR_BLOOM_ENABLED] = config.starBloomEnabled
            this[Keys.MILKY_WAY_ENABLED] = config.milkyWayEnabled
            this[Keys.PLANETS_ENABLED] = config.planetsEnabled
            this[Keys.WOW_LAYER_ENABLED] = config.wowLayerEnabled
            this[Keys.WOW_LABELS_ENABLED] = config.wowLabelsEnabled
            this[Keys.WOW_LABEL_MODE] = config.wowLabelMode.name
            this[Keys.WOW_SCALE_MULTIPLIER] = config.wowScaleMultiplier
            this[Keys.MOON_ORBIT_SCALE] = config.moonOrbitScale.name
            this[Keys.CLOUD_MODE] = config.cloudMode.name
            this[Keys.CLOUD_COVERAGE] = config.cloudCoverage
            this[Keys.CLOUD_SPEED_MULTIPLIER] = config.cloudSpeedMultiplier
            this[Keys.CLOUD_SHADOWS_ENABLED] = config.cloudShadowsEnabled
            this[Keys.PRO_CLOUD_SOURCE] = config.proCloudSource.name
            this[Keys.PRO_CLOUD_NETWORK_CONSENT_GRANTED] = config.proCloudNetworkConsentGranted
            this[Keys.EARTH_SCALE_PERCENT] = config.earthScalePercent
            this[Keys.EARTH_CLOUD_AUTO_SCALE_ENABLED] = config.earthCloudAutoScaleEnabled
            this[Keys.EARTH_OFFSET_X] = config.earthOffsetX
            this[Keys.EARTH_OFFSET_Y] = config.earthOffsetY
            this[Keys.MOON_ENABLED] = config.moonEnabled
            this[Keys.DYNAMIC_COLOR_ENABLED] = config.dynamicColorEnabled
            this[Keys.MARS_SCALE_PERCENT] = config.marsScalePercent
            this[Keys.MARS_OFFSET_X] = config.marsOffsetX
            this[Keys.MARS_OFFSET_Y] = config.marsOffsetY
            this[Keys.MARS_SYNC_MODE] = config.marsSyncMode.name
            this[Keys.MARS_CAMERA_ANCHOR] = config.marsCameraAnchor.name
            if (config.marsCustomLongitudeDeg != null) {
                this[Keys.MARS_CUSTOM_LONGITUDE_DEG] = config.marsCustomLongitudeDeg
            } else {
                remove(Keys.MARS_CUSTOM_LONGITUDE_DEG)
            }
            this[Keys.MARS_DECORATIVE_SPEED_MULTIPLIER] = config.marsDecorativeSpeedMultiplier
            this[Keys.MARS_DECORATIVE_TILT_SPIN_ENABLED] = config.marsDecorativeTiltSpinEnabled
            this[Keys.MARS_OLYMPUS_HIGHLIGHT_ENABLED] = config.marsOlympusHighlightEnabled
            this[Keys.MARS_MOONS_ENABLED] = config.marsMoonsEnabled
            this[Keys.MARS_MOONS_SCALE_MULTIPLIER] = config.marsMoonsScaleMultiplier
            this[Keys.MARS_ORBIT_LINES_ENABLED] = config.marsOrbitLinesEnabled
            this[Keys.MARS_MOON_LABELS_ENABLED] = config.marsMoonLabelsEnabled
            this[Keys.MARS_ROVERS_ENABLED] = config.marsRoversEnabled
            this[Keys.MARS_ROVER_LABELS_ENABLED] = config.marsRoverLabelsEnabled
            this[Keys.MARS_ROVER_SHOW_LAST_CONTACT_DATE] = config.marsRoverShowLastContactDate
            this[Keys.MARS_ROVER_SHOW_INACTIVE] = config.marsRoverShowInactive
            this[Keys.MARS_ROVER_MARKER_SIZE] = config.marsRoverMarkerSize
            this[Keys.MARS_SHOW_INGENUITY] = config.marsShowIngenuity
            this[Keys.MARS_ROVER_ONLINE_SYNC_ENABLED] = config.marsRoverOnlineSyncEnabled
            this[Keys.MARS_ROVER_NETWORK_CONSENT_GRANTED] = config.marsRoverNetworkConsentGranted
            this[Keys.MARS_STAR_CATALOG_TIER] = config.marsStarCatalogTier.name
            this[Keys.MARS_MILKY_WAY_ENABLED] = config.marsMilkyWayEnabled
            this[Keys.MARS_WOW_LAYER_ENABLED] = config.marsWowLayerEnabled
            this[Keys.MARS_WOW_LABELS_ENABLED] = config.marsWowLabelsEnabled
            this[Keys.MARS_WOW_LABEL_MODE] = config.marsWowLabelMode.name
            this[Keys.MARS_WOW_SCALE_MULTIPLIER] = config.marsWowScaleMultiplier
            this[Keys.MARS_SOLAR_PLANETS_ENABLED] = config.marsSolarPlanetsEnabled
            this[Keys.MARS_SOLAR_PLANETS_SCALE_MULTIPLIER] = config.marsSolarPlanetsScaleMultiplier
            this[Keys.MARS_SOLAR_PLANET_LABELS_ENABLED] = config.marsSolarPlanetLabelsEnabled
            this[Keys.ORBIT_SHOW_ISS] = config.orbitShowIss
            this[Keys.ORBIT_SHOW_TIANGONG] = config.orbitShowTiangong
            this[Keys.ORBIT_SPEED_MULTIPLIER] = config.orbitSpeedMultiplier
            this[Keys.ORBIT_STATION_SIZE_PRESET] = config.orbitStationSizePreset.name
            this[Keys.ORBIT_LABELS_ENABLED] = config.orbitLabelsEnabled
            this[Keys.ORBIT_TLE_AUTO_UPDATE_ENABLED] = config.orbitTleAutoUpdateEnabled
            this[Keys.ORBIT_TLE_NETWORK_CONSENT_GRANTED] = config.orbitTleNetworkConsentGranted
            this[Keys.CLOUD_DYNAMICS_ENABLED] = config.cloudDynamicsEnabled
            this[Keys.CLOUD_STORM_CLOUDS_ENABLED] = config.cloudStormCloudsEnabled
            this[Keys.CLOUD_LIGHTNING_ENABLED] = config.cloudLightningEnabled
            this[Keys.CLOUD_LIGHTNING_INTENSITY_PRESET] = config.cloudLightningIntensityPreset.name
            this[Keys.CLOUD_LIGHTNING_SIZE_PRESET] = config.cloudLightningSizePreset.name
            this[Keys.CLOUD_LIGHTNING_BRANCHING_ENABLED] = config.cloudLightningBranchingEnabled
            this[Keys.CLOUD_LIGHTNING_CLOUD_GLOW_ENABLED] = config.cloudLightningCloudGlowEnabled
            this[Keys.CLOUD_LIGHTNING_FALLBACK_RANDOM_ENABLED] = config.cloudLightningFallbackRandomEnabled
            remove(Keys.LEGACY_CLOUD_STORMS_LIGHTNING_ENABLED)
            remove(Keys.LEGACY_CLOUD_LIGHTNING_FREQUENCY_PERCENT)
            remove(Keys.LEGACY_CLOUD_LIGHTNING_AMOUNT_PERCENT)
            this[Keys.EARTH_MOON_SCALE_PERCENT] = config.earthMoonScalePercent
            // Note: isPreviewOverride is runtime-only and deliberately NOT persisted.
        }

        internal fun MutablePreferences.resetToDefaultConfig() {
            clear()
            writeWallpaperConfig(WallpaperConfig())
        }

        private inline fun <reified E : Enum<E>> enumOrDefault(raw: String?, fallback: E): E {
            if (raw == null) return fallback
            return enumValues<E>().firstOrNull { it.name == raw } ?: fallback
        }
    }
}
