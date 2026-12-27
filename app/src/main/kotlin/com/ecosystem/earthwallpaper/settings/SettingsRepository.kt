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
    }

    @Suppress("DEPRECATION")
    companion object {
        internal fun Preferences.toWallpaperConfig(): WallpaperConfig {
            val defaults = WallpaperConfig()
            val legacyCloudQuality = this[Keys.CLOUD_QUALITY]
            // Rev 2612 -> 0002 migration: derive the new cloud keys from legacy `cloud_quality`.
            val cloudMode = this[Keys.CLOUD_MODE]
                ?.let { enumOrDefault(it, defaults.cloudMode) }
                ?: if (legacyCloudQuality == CloudQuality.OFF.name) CloudMode.OFF else CloudMode.BASIC_PROCEDURAL
            val cloudShadowsEnabled = this[Keys.CLOUD_SHADOWS_ENABLED]
                ?: (legacyCloudQuality != CloudQuality.SIMPLE.name)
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
                earthScalePercent = this[Keys.EARTH_SCALE_PERCENT] ?: defaults.earthScalePercent,
                earthCloudAutoScaleEnabled = this[Keys.EARTH_CLOUD_AUTO_SCALE_ENABLED]
                    ?: defaults.earthCloudAutoScaleEnabled,
                earthOffsetX = this[Keys.EARTH_OFFSET_X] ?: defaults.earthOffsetX,
                earthOffsetY = this[Keys.EARTH_OFFSET_Y] ?: defaults.earthOffsetY,
                moonEnabled = this[Keys.MOON_ENABLED] ?: defaults.moonEnabled,
                dynamicColorEnabled = this[Keys.DYNAMIC_COLOR_ENABLED] ?: defaults.dynamicColorEnabled,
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
