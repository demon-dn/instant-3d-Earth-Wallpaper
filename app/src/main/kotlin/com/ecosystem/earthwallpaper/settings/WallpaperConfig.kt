package com.ecosystem.earthwallpaper.settings

import kotlin.math.abs

enum class SyncMode {
    REAL_TIME_UTC,
    DECORATIVE,
}

enum class CameraAnchor {
    USER_TIMEZONE,
    TERMINATOR_VIEW,
}

enum class TextureQuality(
    val mipSkip: Int,
    val labelRes: String,
    val approxVramMb: Int,
) {
    HIGH_4K(0, "4K", 42),
    MEDIUM_2K(1, "2K", 11),
    LOW_1K(2, "1K", 3),
}

/** Legacy Rev 2612 cloud setting; kept only to read the persisted `cloud_quality` key. */
@Deprecated("Migrated to CloudMode in Rev 0002")
enum class CloudQuality {
    OFF,
    SIMPLE,
    DETAILED_WITH_SHADOWS,
}

/** Rev 0002 cloud renderer selection (hot-swappable without restarting the wallpaper). */
enum class CloudMode {
    BASIC_PROCEDURAL,
    PRO_SATELLITE,
    OFF,
}

/** Primary HTTPS source for `CloudMode.PRO_SATELLITE`; the other one is the automatic fallback. */
enum class ProCloudSource {
    MATTEASON_EUMETSAT,
    NASA_GIBS,
}

/** Earth center offset presets in normalized `[-1, +1]` screen units. */
enum class EarthPositionPreset(val offsetX: Float, val offsetY: Float) {
    CENTER(0.0f, 0.0f),
    BOTTOM(0.0f, -0.52f),
    TOP(0.0f, 0.52f),
    BOTTOM_LEFT(-0.46f, -0.44f),
    BOTTOM_RIGHT(0.46f, -0.44f),
}

enum class FpsTarget(val fps: Int) {
    ECO_30(30),
    SMOOTH_60(60),
}

enum class WallpaperMode {
    EARTH,
    STARRY_SKY,
    EARTH_MOON_SPACE,
}

enum class StarCatalogTier {
    BSC5_STANDARD,
    HYG_HIGH,
}

enum class WowLabelMode {
    ON_AIM,
    ALWAYS,
    TIMED_PULSE,
}

enum class MoonOrbitScale {
    SCENIC,
    TRUE_SCALE,
}

@Suppress("DEPRECATION")
data class WallpaperConfig(
    val syncMode: SyncMode = SyncMode.REAL_TIME_UTC,
    val cameraAnchor: CameraAnchor = CameraAnchor.USER_TIMEZONE,
    val customLongitudeDeg: Float? = null,
    val decorativeSpeedMultiplier: Float = 1.0f,
    val parallaxStrengthDeg: Float = 7.0f,
    val autoCenterEnabled: Boolean = true,
    val launcherSwipeParallax: Boolean = true,
    val textureQuality: TextureQuality = TextureQuality.HIGH_4K,
    val cloudQuality: CloudQuality = CloudQuality.DETAILED_WITH_SHADOWS,
    val fpsTarget: FpsTarget = FpsTarget.ECO_30,
    val wallpaperMode: WallpaperMode = WallpaperMode.EARTH,
    val customLatitudeDeg: Float? = null,
    val decorativeTiltSpinEnabled: Boolean = true,
    val starCatalogTier: StarCatalogTier = StarCatalogTier.BSC5_STANDARD,
    val starBloomEnabled: Boolean = true,
    val milkyWayEnabled: Boolean = true,
    val planetsEnabled: Boolean = true,
    val wowLayerEnabled: Boolean = true,
    val wowLabelsEnabled: Boolean = true,
    val wowLabelMode: WowLabelMode = WowLabelMode.ON_AIM,
    val wowScaleMultiplier: Float = 2.0f,
    val moonOrbitScale: MoonOrbitScale = MoonOrbitScale.SCENIC,
    val isPreviewOverride: Boolean = false,
    // Revision 0002
    val cloudMode: CloudMode = CloudMode.BASIC_PROCEDURAL,
    val cloudCoverage: Float = DEFAULT_CLOUD_COVERAGE,
    val cloudSpeedMultiplier: Float = DEFAULT_CLOUD_SPEED,
    val cloudShadowsEnabled: Boolean = true,
    val proCloudSource: ProCloudSource = ProCloudSource.MATTEASON_EUMETSAT,
    val proCloudNetworkConsentGranted: Boolean = false,
    val earthScalePercent: Int = DEFAULT_EARTH_SCALE_PERCENT,
    val earthCloudAutoScaleEnabled: Boolean = true,
    val earthOffsetX: Float = 0.0f,
    val earthOffsetY: Float = 0.0f,
    val moonEnabled: Boolean = true,
    val dynamicColorEnabled: Boolean = false,
) {
    fun withPreviewCaps(): WallpaperConfig = copy(
        textureQuality = TextureQuality.LOW_1K,
        fpsTarget = FpsTarget.ECO_30,
        starCatalogTier = StarCatalogTier.BSC5_STANDARD,
        isPreviewOverride = true,
    )

    /** Earth scale actually rendered: auto `120 %` while clouds are on, else the manual `30..150 %`. */
    fun effectiveEarthScalePercent(): Int =
        if (cloudMode != CloudMode.OFF && earthCloudAutoScaleEnabled) {
            CLOUD_AUTO_SCALE_PERCENT
        } else {
            earthScalePercent.coerceIn(MIN_EARTH_SCALE_PERCENT, MAX_EARTH_SCALE_PERCENT)
        }

    /** Preset matching the current offset within [tolerance], or `null` for a manual offset. */
    fun activePositionPreset(tolerance: Float = DEFAULT_PRESET_TOLERANCE): EarthPositionPreset? =
        EarthPositionPreset.entries.firstOrNull { preset ->
            abs(earthOffsetX - preset.offsetX) <= tolerance &&
                abs(earthOffsetY - preset.offsetY) <= tolerance
        }

    fun sanitized(): WallpaperConfig = copy(
        customLongitudeDeg = customLongitudeDeg?.let { lon ->
            if (lon.isFinite()) lon.coerceIn(MIN_LONGITUDE_DEG, MAX_LONGITUDE_DEG) else null
        },
        customLatitudeDeg = customLatitudeDeg?.let { lat ->
            if (lat.isFinite()) lat.coerceIn(MIN_LATITUDE_DEG, MAX_LATITUDE_DEG) else null
        },
        decorativeSpeedMultiplier = clampFinite(
            decorativeSpeedMultiplier, MIN_DECORATIVE_SPEED, MAX_DECORATIVE_SPEED, DEFAULT_DECORATIVE_SPEED,
        ),
        parallaxStrengthDeg = clampFinite(
            parallaxStrengthDeg, MIN_PARALLAX_DEG, MAX_PARALLAX_DEG, DEFAULT_PARALLAX_DEG,
        ),
        wowScaleMultiplier = clampFinite(wowScaleMultiplier, MIN_WOW_SCALE, MAX_WOW_SCALE, DEFAULT_WOW_SCALE),
        // Security invariant: Pro (network) clouds can never be active without explicit user consent.
        cloudMode = if (cloudMode == CloudMode.PRO_SATELLITE && !proCloudNetworkConsentGranted) {
            CloudMode.BASIC_PROCEDURAL
        } else {
            cloudMode
        },
        cloudCoverage = clampFinite(cloudCoverage, MIN_CLOUD_COVERAGE, MAX_CLOUD_COVERAGE, DEFAULT_CLOUD_COVERAGE),
        cloudSpeedMultiplier = clampFinite(
            cloudSpeedMultiplier, MIN_CLOUD_SPEED, MAX_CLOUD_SPEED, DEFAULT_CLOUD_SPEED,
        ),
        earthScalePercent = earthScalePercent.coerceIn(MIN_EARTH_SCALE_PERCENT, MAX_EARTH_SCALE_PERCENT),
        earthOffsetX = clampFinite(earthOffsetX, MIN_EARTH_OFFSET, MAX_EARTH_OFFSET, 0.0f),
        earthOffsetY = clampFinite(earthOffsetY, MIN_EARTH_OFFSET, MAX_EARTH_OFFSET, 0.0f),
    )

    companion object {
        const val MIN_LONGITUDE_DEG: Float = -180.0f
        const val MAX_LONGITUDE_DEG: Float = 180.0f
        const val MIN_LATITUDE_DEG: Float = -85.0f
        const val MAX_LATITUDE_DEG: Float = 85.0f
        const val MIN_DECORATIVE_SPEED: Float = 0.2f
        const val MAX_DECORATIVE_SPEED: Float = 5.0f
        const val DEFAULT_DECORATIVE_SPEED: Float = 1.0f
        const val MIN_PARALLAX_DEG: Float = 0.0f
        const val MAX_PARALLAX_DEG: Float = 10.0f
        const val DEFAULT_PARALLAX_DEG: Float = 7.0f
        const val MIN_WOW_SCALE: Float = 1.0f
        const val MAX_WOW_SCALE: Float = 3.5f
        const val DEFAULT_WOW_SCALE: Float = 2.0f

        // Revision 0002
        const val MIN_CLOUD_COVERAGE: Float = 0.15f
        const val MAX_CLOUD_COVERAGE: Float = 0.90f
        const val DEFAULT_CLOUD_COVERAGE: Float = 0.55f
        const val MIN_CLOUD_SPEED: Float = 0.0f
        const val MAX_CLOUD_SPEED: Float = 3.0f
        const val DEFAULT_CLOUD_SPEED: Float = 1.0f
        const val MIN_EARTH_SCALE_PERCENT: Int = 30
        const val MAX_EARTH_SCALE_PERCENT: Int = 150
        const val DEFAULT_EARTH_SCALE_PERCENT: Int = 100
        const val CLOUD_AUTO_SCALE_PERCENT: Int = 120
        const val MIN_EARTH_OFFSET: Float = -1.0f
        const val MAX_EARTH_OFFSET: Float = 1.0f
        const val DEFAULT_PRESET_TOLERANCE: Float = 0.03f

        private fun clampFinite(value: Float, min: Float, max: Float, fallback: Float): Float =
            if (value.isFinite()) value.coerceIn(min, max) else fallback
    }
}
