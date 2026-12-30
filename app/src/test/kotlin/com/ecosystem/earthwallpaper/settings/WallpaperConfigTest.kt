package com.ecosystem.earthwallpaper.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ecosystem.earthwallpaper.gl.CloudEarthShadowBinding
import com.ecosystem.earthwallpaper.gl.EarthCloudUniforms
import com.ecosystem.earthwallpaper.gl.LightningGpuFeed
import com.ecosystem.earthwallpaper.gl.LightningStrokeDrawItem
import com.ecosystem.earthwallpaper.gl.MAX_LIGHTNING_LIGHTS
import com.ecosystem.earthwallpaper.gl.MAX_STROKES_PER_EVENT
import com.ecosystem.earthwallpaper.gl.NoOpCloudLayer
import com.ecosystem.earthwallpaper.gl.NoOpLightningSimulation
import com.ecosystem.earthwallpaper.model.CameraParallaxState
import com.ecosystem.earthwallpaper.model.CelestialFrameState
import com.ecosystem.earthwallpaper.model.EmptyStarCatalogProvider
import com.ecosystem.earthwallpaper.settings.DataStoreSettingsRepository.Companion.resetToDefaultConfig
import com.ecosystem.earthwallpaper.settings.DataStoreSettingsRepository.Companion.toWallpaperConfig
import com.ecosystem.earthwallpaper.settings.DataStoreSettingsRepository.Companion.writeWallpaperConfig
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("DEPRECATION")
class WallpaperConfigTest {

    @Test
    fun defaultsMatchSpecification() {
        val config = WallpaperConfig()

        assertEquals(SyncMode.REAL_TIME_UTC, config.syncMode)
        assertEquals(CameraAnchor.USER_TIMEZONE, config.cameraAnchor)
        assertNull(config.customLongitudeDeg)
        assertEquals(1.0f, config.decorativeSpeedMultiplier, 1e-6f)
        assertEquals(7.0f, config.parallaxStrengthDeg, 1e-6f)
        assertTrue(config.autoCenterEnabled)
        assertTrue(config.launcherSwipeParallax)
        assertEquals(TextureQuality.HIGH_4K, config.textureQuality)
        assertEquals(CloudQuality.DETAILED_WITH_SHADOWS, config.cloudQuality)
        assertEquals(FpsTarget.ECO_30, config.fpsTarget)
        assertEquals(30, config.fpsTarget.fps)
        assertEquals(60, FpsTarget.SMOOTH_60.fps)

        // Revision 2612 defaults
        assertEquals(WallpaperMode.EARTH, config.wallpaperMode)
        assertNull(config.customLatitudeDeg)
        assertTrue(config.decorativeTiltSpinEnabled)
        assertEquals(StarCatalogTier.BSC5_STANDARD, config.starCatalogTier)
        assertTrue(config.starBloomEnabled)
        assertTrue(config.milkyWayEnabled)
        assertTrue(config.planetsEnabled)
        assertTrue(config.wowLayerEnabled)
        assertTrue(config.wowLabelsEnabled)
        assertEquals(WowLabelMode.ON_AIM, config.wowLabelMode)
        assertEquals(2.0f, config.wowScaleMultiplier, 1e-6f)
        assertEquals(MoonOrbitScale.SCENIC, config.moonOrbitScale)
        assertFalse(config.isPreviewOverride)
    }

    @Test
    fun textureQualityMipSkipAndVramBudgetsMatchSpec() {
        assertEquals(0, TextureQuality.HIGH_4K.mipSkip)
        assertEquals("4K", TextureQuality.HIGH_4K.labelRes)
        assertEquals(42, TextureQuality.HIGH_4K.approxVramMb)

        assertEquals(1, TextureQuality.MEDIUM_2K.mipSkip)
        assertEquals("2K", TextureQuality.MEDIUM_2K.labelRes)
        assertEquals(11, TextureQuality.MEDIUM_2K.approxVramMb)

        assertEquals(2, TextureQuality.LOW_1K.mipSkip)
        assertEquals("1K", TextureQuality.LOW_1K.labelRes)
        assertEquals(3, TextureQuality.LOW_1K.approxVramMb)
    }

    @Test
    fun sanitizedClampsOutOfRangeValues() {
        val low = WallpaperConfig(
            customLongitudeDeg = -275.0f,
            customLatitudeDeg = -95.0f,
            decorativeSpeedMultiplier = 0.01f,
            parallaxStrengthDeg = -4.5f,
            wowScaleMultiplier = 0.25f,
        ).sanitized()

        assertEquals(-180.0f, low.customLongitudeDeg ?: 0f, 1e-6f)
        assertEquals(-85.0f, low.customLatitudeDeg ?: 0f, 1e-6f)
        assertEquals(0.2f, low.decorativeSpeedMultiplier, 1e-6f)
        assertEquals(0.0f, low.parallaxStrengthDeg, 1e-6f)
        assertEquals(1.0f, low.wowScaleMultiplier, 1e-6f)

        val high = WallpaperConfig(
            customLongitudeDeg = 320.0f,
            customLatitudeDeg = 120.0f,
            decorativeSpeedMultiplier = 9.5f,
            parallaxStrengthDeg = 18.0f,
            wowScaleMultiplier = 7.5f,
        ).sanitized()

        assertEquals(180.0f, high.customLongitudeDeg ?: 0f, 1e-6f)
        assertEquals(85.0f, high.customLatitudeDeg ?: 0f, 1e-6f)
        assertEquals(5.0f, high.decorativeSpeedMultiplier, 1e-6f)
        assertEquals(10.0f, high.parallaxStrengthDeg, 1e-6f)
        assertEquals(3.5f, high.wowScaleMultiplier, 1e-6f)
    }

    @Test
    fun sanitizedPreservesValidAndHandlesNonFiniteValues() {
        val valid = WallpaperConfig(
            customLongitudeDeg = 37.6173f,
            customLatitudeDeg = 55.7558f,
            decorativeSpeedMultiplier = 2.5f,
            parallaxStrengthDeg = 4.25f,
            wowScaleMultiplier = 2.4f,
        ).sanitized()

        assertEquals(37.6173f, valid.customLongitudeDeg ?: 0f, 1e-5f)
        assertEquals(55.7558f, valid.customLatitudeDeg ?: 0f, 1e-5f)
        assertEquals(2.5f, valid.decorativeSpeedMultiplier, 1e-6f)
        assertEquals(4.25f, valid.parallaxStrengthDeg, 1e-6f)
        assertEquals(2.4f, valid.wowScaleMultiplier, 1e-6f)

        val nonFinite = WallpaperConfig(
            customLongitudeDeg = Float.NaN,
            customLatitudeDeg = Float.NEGATIVE_INFINITY,
            decorativeSpeedMultiplier = Float.POSITIVE_INFINITY,
            parallaxStrengthDeg = Float.NaN,
            wowScaleMultiplier = Float.NaN,
        ).sanitized()

        assertNull(nonFinite.customLongitudeDeg)
        assertNull(nonFinite.customLatitudeDeg)
        assertEquals(1.0f, nonFinite.decorativeSpeedMultiplier, 1e-6f)
        assertEquals(7.0f, nonFinite.parallaxStrengthDeg, 1e-6f)
        assertEquals(2.0f, nonFinite.wowScaleMultiplier, 1e-6f)
    }

    @Test
    fun withPreviewCapsEnforcesLightweightPreviewWithoutTouchingUserFields() {
        val heavy = WallpaperConfig(
            wallpaperMode = WallpaperMode.EARTH_MOON_SPACE,
            textureQuality = TextureQuality.HIGH_4K,
            fpsTarget = FpsTarget.SMOOTH_60,
            starCatalogTier = StarCatalogTier.HYG_HIGH,
            customLatitudeDeg = 55.75f,
            customLongitudeDeg = 37.62f,
            wowScaleMultiplier = 3.0f,
            moonOrbitScale = MoonOrbitScale.TRUE_SCALE,
            isPreviewOverride = false,
        )

        val preview = heavy.withPreviewCaps()

        assertEquals(TextureQuality.LOW_1K, preview.textureQuality)
        assertEquals(FpsTarget.ECO_30, preview.fpsTarget)
        assertEquals(StarCatalogTier.BSC5_STANDARD, preview.starCatalogTier)
        assertTrue(preview.isPreviewOverride)
        assertEquals(WallpaperMode.EARTH_MOON_SPACE, preview.wallpaperMode)
        assertEquals(55.75f, preview.customLatitudeDeg ?: 0f, 1e-5f)
        assertEquals(37.62f, preview.customLongitudeDeg ?: 0f, 1e-5f)
        assertEquals(3.0f, preview.wowScaleMultiplier, 1e-6f)
        assertEquals(MoonOrbitScale.TRUE_SCALE, preview.moonOrbitScale)
    }

    @Test
    fun preferencesRoundTripNullResetAndNonPersistedPreviewFlagWork() {
        val prefs = mutablePreferencesOf()
        val custom = WallpaperConfig(
            syncMode = SyncMode.DECORATIVE,
            cameraAnchor = CameraAnchor.TERMINATOR_VIEW,
            customLongitudeDeg = 139.69f,
            decorativeSpeedMultiplier = 3.0f,
            parallaxStrengthDeg = 0.0f,
            autoCenterEnabled = false,
            launcherSwipeParallax = false,
            textureQuality = TextureQuality.MEDIUM_2K,
            cloudQuality = CloudQuality.SIMPLE,
            fpsTarget = FpsTarget.SMOOTH_60,
            wallpaperMode = WallpaperMode.STARRY_SKY,
            customLatitudeDeg = 59.93f,
            decorativeTiltSpinEnabled = false,
            starCatalogTier = StarCatalogTier.HYG_HIGH,
            starBloomEnabled = false,
            milkyWayEnabled = false,
            planetsEnabled = false,
            wowLayerEnabled = false,
            wowLabelsEnabled = false,
            wowLabelMode = WowLabelMode.TIMED_PULSE,
            wowScaleMultiplier = 3.2f,
            moonOrbitScale = MoonOrbitScale.TRUE_SCALE,
            isPreviewOverride = true,
        )
        prefs.writeWallpaperConfig(custom)
        val restored = prefs.toWallpaperConfig()

        // Runtime-only isPreviewOverride is never persisted to DataStore
        assertFalse(restored.isPreviewOverride)
        assertEquals(custom.copy(isPreviewOverride = false), restored)

        val resetCoords = restored.copy(
            customLongitudeDeg = null,
            customLatitudeDeg = null,
        )
        prefs.writeWallpaperConfig(resetCoords)
        val afterReset = prefs.toWallpaperConfig()
        assertNull(afterReset.customLongitudeDeg)
        assertNull(afterReset.customLatitudeDeg)
    }

    @Test
    fun celestialEmptyAndParallaxDefaultsAreValid() {
        val empty = CelestialFrameState.EMPTY
        assertEquals(16, empty.eqToHorizontalMatrix.size)
        assertArrayEquals(
            floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 0f, 0f, 1f,
            ),
            empty.eqToHorizontalMatrix,
            1e-6f,
        )
        assertFalse(empty.observer.isCustom)
        assertTrue(empty.planets.isEmpty())
        assertTrue(EmptyStarCatalogProvider.deepSkyObjects().isEmpty())

        val parallax = CameraParallaxState(
            pitchDeg = 1f,
            rollDeg = 2f,
            swipeOffsetLonDeg = 0f,
            zoomFactor = 1f,
            starParallaxX = 0f,
            starParallaxY = 0f,
        )
        assertEquals(0f, parallax.skyPitchDeg, 1e-6f)
        assertEquals(0f, parallax.skyYawDeg, 1e-6f)
    }

    // ---- Revision 0002 ----

    @Test
    fun rev0002DefaultsMatchSpecification() {
        val config = WallpaperConfig()

        assertEquals(CloudMode.BASIC_PROCEDURAL, config.cloudMode)
        assertEquals(0.55f, config.cloudCoverage, 1e-6f)
        assertEquals(1.0f, config.cloudSpeedMultiplier, 1e-6f)
        assertTrue(config.cloudShadowsEnabled)
        assertEquals(ProCloudSource.MATTEASON_EUMETSAT, config.proCloudSource)
        assertFalse(config.proCloudNetworkConsentGranted)
        assertEquals(100, config.earthScalePercent)
        assertTrue(config.earthCloudAutoScaleEnabled)
        assertEquals(0f, config.earthOffsetX, 1e-6f)
        assertEquals(0f, config.earthOffsetY, 1e-6f)
        assertTrue(config.moonEnabled)
        assertFalse(config.dynamicColorEnabled)
        assertEquals(config, config.sanitized())
    }

    @Test
    fun effectiveEarthScaleIsAuto120WhileCloudsOnElseManualClamped() {
        assertEquals(120, WallpaperConfig().effectiveEarthScalePercent())
        assertEquals(
            120,
            WallpaperConfig(cloudMode = CloudMode.PRO_SATELLITE, earthScalePercent = 40)
                .effectiveEarthScalePercent(),
        )
        assertEquals(
            100,
            WallpaperConfig(cloudMode = CloudMode.OFF).effectiveEarthScalePercent(),
        )
        assertEquals(
            45,
            WallpaperConfig(earthScalePercent = 45, earthCloudAutoScaleEnabled = false)
                .effectiveEarthScalePercent(),
        )
        assertEquals(
            150,
            WallpaperConfig(cloudMode = CloudMode.OFF, earthScalePercent = 400).effectiveEarthScalePercent(),
        )
        assertEquals(
            30,
            WallpaperConfig(cloudMode = CloudMode.OFF, earthScalePercent = 5).effectiveEarthScalePercent(),
        )
    }

    @Test
    fun sanitizedForcesProceduralWhenProSatelliteLacksNetworkConsent() {
        val noConsent = WallpaperConfig(cloudMode = CloudMode.PRO_SATELLITE).sanitized()
        assertEquals(CloudMode.BASIC_PROCEDURAL, noConsent.cloudMode)

        val granted = WallpaperConfig(
            cloudMode = CloudMode.PRO_SATELLITE,
            proCloudNetworkConsentGranted = true,
        ).sanitized()
        assertEquals(CloudMode.PRO_SATELLITE, granted.cloudMode)

        // Persisted PRO_SATELLITE without consent is downgraded on read as well.
        val prefs = mutablePreferencesOf()
        prefs.writeWallpaperConfig(granted.copy(proCloudNetworkConsentGranted = false))
        assertEquals(CloudMode.BASIC_PROCEDURAL, prefs.toWallpaperConfig().cloudMode)

        assertEquals(CloudMode.OFF, WallpaperConfig(cloudMode = CloudMode.OFF).sanitized().cloudMode)
    }

    @Test
    fun sanitizedClampsRev0002Fields() {
        val low = WallpaperConfig(
            cloudCoverage = 0.01f,
            cloudSpeedMultiplier = -2f,
            earthScalePercent = 1,
            earthOffsetX = -3f,
            earthOffsetY = -1.5f,
        ).sanitized()
        assertEquals(0.15f, low.cloudCoverage, 1e-6f)
        assertEquals(0.0f, low.cloudSpeedMultiplier, 1e-6f)
        assertEquals(30, low.earthScalePercent)
        assertEquals(-1f, low.earthOffsetX, 1e-6f)
        assertEquals(-1f, low.earthOffsetY, 1e-6f)

        val high = WallpaperConfig(
            cloudCoverage = 2f,
            cloudSpeedMultiplier = 9f,
            earthScalePercent = 999,
            earthOffsetX = 4f,
            earthOffsetY = 1.2f,
        ).sanitized()
        assertEquals(0.90f, high.cloudCoverage, 1e-6f)
        assertEquals(3.0f, high.cloudSpeedMultiplier, 1e-6f)
        assertEquals(150, high.earthScalePercent)
        assertEquals(1f, high.earthOffsetX, 1e-6f)
        assertEquals(1f, high.earthOffsetY, 1e-6f)

        val nonFinite = WallpaperConfig(
            cloudCoverage = Float.NaN,
            cloudSpeedMultiplier = Float.POSITIVE_INFINITY,
            earthOffsetX = Float.NaN,
            earthOffsetY = Float.NEGATIVE_INFINITY,
        ).sanitized()
        assertEquals(0.55f, nonFinite.cloudCoverage, 1e-6f)
        assertEquals(1.0f, nonFinite.cloudSpeedMultiplier, 1e-6f)
        assertEquals(0f, nonFinite.earthOffsetX, 1e-6f)
        assertEquals(0f, nonFinite.earthOffsetY, 1e-6f)
    }

    @Test
    fun activePositionPresetMatchesWithinToleranceElseNull() {
        assertEquals(EarthPositionPreset.CENTER, WallpaperConfig().activePositionPreset())
        EarthPositionPreset.entries.forEach { preset ->
            val config = WallpaperConfig(earthOffsetX = preset.offsetX, earthOffsetY = preset.offsetY)
            assertEquals(preset, config.activePositionPreset())
        }
        assertEquals(
            EarthPositionPreset.BOTTOM_RIGHT,
            WallpaperConfig(earthOffsetX = 0.48f, earthOffsetY = -0.42f).activePositionPreset(),
        )
        assertNull(WallpaperConfig(earthOffsetX = 0.25f, earthOffsetY = 0.1f).activePositionPreset())
        assertNull(
            WallpaperConfig(earthOffsetX = 0.02f).activePositionPreset(tolerance = 0.01f),
        )
        assertEquals(-0.52f, EarthPositionPreset.BOTTOM.offsetY, 1e-6f)
        assertEquals(0.52f, EarthPositionPreset.TOP.offsetY, 1e-6f)
        assertEquals(-0.46f, EarthPositionPreset.BOTTOM_LEFT.offsetX, 1e-6f)
        assertEquals(-0.44f, EarthPositionPreset.BOTTOM_LEFT.offsetY, 1e-6f)
    }

    @Test
    fun moonEnabledAndRev0002FieldsRoundTripThroughPreferences() {
        val prefs = mutablePreferencesOf()
        val custom = WallpaperConfig(
            cloudMode = CloudMode.PRO_SATELLITE,
            cloudCoverage = 0.8f,
            cloudSpeedMultiplier = 2.5f,
            cloudShadowsEnabled = false,
            proCloudSource = ProCloudSource.NASA_GIBS,
            proCloudNetworkConsentGranted = true,
            earthScalePercent = 67,
            earthCloudAutoScaleEnabled = false,
            earthOffsetX = 0.46f,
            earthOffsetY = -0.44f,
            moonEnabled = false,
            dynamicColorEnabled = true,
        )
        prefs.writeWallpaperConfig(custom)
        val restored = prefs.toWallpaperConfig()

        assertEquals(custom, restored)
        assertFalse(restored.moonEnabled)
        assertEquals(67, restored.effectiveEarthScalePercent())
        assertEquals(EarthPositionPreset.BOTTOM_RIGHT, restored.activePositionPreset())
    }

    @Test
    fun legacyCloudQualityMigratesToCloudModeAndShadows() {
        val legacyKey = stringPreferencesKey("cloud_quality")

        val fromOff = mutablePreferencesOf(legacyKey to CloudQuality.OFF.name).toWallpaperConfig()
        assertEquals(CloudMode.OFF, fromOff.cloudMode)
        assertTrue(fromOff.cloudShadowsEnabled)

        val fromSimple = mutablePreferencesOf(legacyKey to CloudQuality.SIMPLE.name).toWallpaperConfig()
        assertEquals(CloudMode.BASIC_PROCEDURAL, fromSimple.cloudMode)
        assertFalse(fromSimple.cloudShadowsEnabled)

        val fromDetailed = mutablePreferencesOf(legacyKey to CloudQuality.DETAILED_WITH_SHADOWS.name)
            .toWallpaperConfig()
        assertEquals(CloudMode.BASIC_PROCEDURAL, fromDetailed.cloudMode)
        assertTrue(fromDetailed.cloudShadowsEnabled)

        // Fresh install: no legacy key, Rev 0002 defaults apply.
        val fresh = mutablePreferencesOf().toWallpaperConfig()
        assertEquals(CloudMode.BASIC_PROCEDURAL, fresh.cloudMode)
        assertTrue(fresh.cloudShadowsEnabled)

        // Explicit new keys win over the legacy key.
        val explicit = mutablePreferencesOf(
            legacyKey to CloudQuality.OFF.name,
            stringPreferencesKey("cloud_mode") to CloudMode.BASIC_PROCEDURAL.name,
            booleanPreferencesKey("cloud_shadows_enabled") to false,
        ).toWallpaperConfig()
        assertEquals(CloudMode.BASIC_PROCEDURAL, explicit.cloudMode)
        assertFalse(explicit.cloudShadowsEnabled)
    }

    @Test
    fun resetToDefaultsRestoresDefaultConfig() {
        val prefs = mutablePreferencesOf()
        prefs.writeWallpaperConfig(
            WallpaperConfig(
                wallpaperMode = WallpaperMode.EARTH_MOON_SPACE,
                customLatitudeDeg = 10f,
                customLongitudeDeg = 20f,
                cloudMode = CloudMode.PRO_SATELLITE,
                proCloudNetworkConsentGranted = true,
                earthScalePercent = 33,
                moonEnabled = false,
                dynamicColorEnabled = true,
            ),
        )

        prefs.resetToDefaultConfig()
        val restored = prefs.toWallpaperConfig()

        assertEquals(WallpaperConfig(), restored)
        assertFalse(restored.proCloudNetworkConsentGranted)
        assertNull(restored.customLatitudeDeg)
    }

    @Test
    fun withPreviewCapsKeepsRev0002UserFields() {
        val config = WallpaperConfig(
            cloudMode = CloudMode.OFF,
            earthScalePercent = 50,
            earthOffsetY = -0.52f,
            moonEnabled = false,
        ).withPreviewCaps()

        assertTrue(config.isPreviewOverride)
        assertEquals(TextureQuality.LOW_1K, config.textureQuality)
        assertEquals(CloudMode.OFF, config.cloudMode)
        assertEquals(50, config.effectiveEarthScalePercent())
        assertEquals(EarthPositionPreset.BOTTOM, config.activePositionPreset())
        assertFalse(config.moonEnabled)
    }

    // ---- Revision 1000 ----

    @Test
    fun rev1000DefaultModeRemainsEarth() {
        val config = WallpaperConfig()
        assertEquals(WallpaperMode.EARTH, config.wallpaperMode)
        assertEquals(4, WallpaperMode.entries.size)
        assertEquals(
            listOf(
                WallpaperMode.EARTH,
                WallpaperMode.STARRY_SKY,
                WallpaperMode.EARTH_MOON_SPACE,
                WallpaperMode.MARS,
            ),
            WallpaperMode.entries.toList(),
        )
    }

    @Test
    fun rev1000ChangingMarsFieldsDoesNotAlterEarthCloudMoonOrStarFields() {
        val baseline = WallpaperConfig()
        val mutated = baseline.copy(
            marsScalePercent = 135,
            marsOffsetX = 0.4f,
            marsOffsetY = -0.35f,
            marsSyncMode = SyncMode.DECORATIVE,
            marsCameraAnchor = CameraAnchor.USER_TIMEZONE,
            marsCustomLongitudeDeg = 123.4f,
            marsDecorativeSpeedMultiplier = 2.5f,
            marsDecorativeTiltSpinEnabled = false,
            marsOlympusHighlightEnabled = false,
            marsMoonsEnabled = false,
            marsMoonsScaleMultiplier = 4.5f,
            marsOrbitLinesEnabled = true,
            marsMoonLabelsEnabled = false,
            marsRoversEnabled = false,
            marsRoverLabelsEnabled = false,
            marsRoverShowLastContactDate = false,
            marsRoverShowInactive = false,
            marsRoverMarkerSize = 1.8f,
            marsShowIngenuity = true,
            marsRoverOnlineSyncEnabled = true,
            marsRoverNetworkConsentGranted = true,
            marsStarCatalogTier = StarCatalogTier.HYG_HIGH,
            marsMilkyWayEnabled = false,
            marsWowLayerEnabled = false,
            marsWowLabelsEnabled = false,
            marsWowLabelMode = WowLabelMode.ALWAYS,
            marsWowScaleMultiplier = 3.2f,
            marsSolarPlanetsEnabled = false,
            marsSolarPlanetsScaleMultiplier = 4.0f,
            marsSolarPlanetLabelsEnabled = true,
        )

        assertEquals(baseline.earthScalePercent, mutated.earthScalePercent)
        assertEquals(baseline.earthCloudAutoScaleEnabled, mutated.earthCloudAutoScaleEnabled)
        assertEquals(baseline.earthOffsetX, mutated.earthOffsetX, 1e-6f)
        assertEquals(baseline.earthOffsetY, mutated.earthOffsetY, 1e-6f)
        assertEquals(baseline.cloudMode, mutated.cloudMode)
        assertEquals(baseline.cloudCoverage, mutated.cloudCoverage, 1e-6f)
        assertEquals(baseline.cloudSpeedMultiplier, mutated.cloudSpeedMultiplier, 1e-6f)
        assertEquals(baseline.cloudShadowsEnabled, mutated.cloudShadowsEnabled)
        assertEquals(baseline.moonEnabled, mutated.moonEnabled)
        assertEquals(baseline.moonOrbitScale, mutated.moonOrbitScale)
        assertEquals(baseline.syncMode, mutated.syncMode)
        assertEquals(baseline.cameraAnchor, mutated.cameraAnchor)
        assertEquals(baseline.customLongitudeDeg, mutated.customLongitudeDeg)
        assertEquals(baseline.starCatalogTier, mutated.starCatalogTier)
        assertEquals(baseline.milkyWayEnabled, mutated.milkyWayEnabled)
        assertEquals(baseline.planetsEnabled, mutated.planetsEnabled)
        assertEquals(baseline.wowLayerEnabled, mutated.wowLayerEnabled)
        assertEquals(baseline.wowLabelsEnabled, mutated.wowLabelsEnabled)
        assertEquals(baseline.wowLabelMode, mutated.wowLabelMode)
        assertEquals(baseline.wowScaleMultiplier, mutated.wowScaleMultiplier, 1e-6f)

        val prefs = mutablePreferencesOf()
        prefs.writeWallpaperConfig(mutated)
        val restored = prefs.toWallpaperConfig()
        assertEquals(mutated, restored)
    }

    @Test
    fun rev1000SanitizedForcesMarsRoverOnlineSyncOffWithoutConsent() {
        val noConsent = WallpaperConfig(
            marsRoverOnlineSyncEnabled = true,
            marsRoverNetworkConsentGranted = false,
        ).sanitized()
        assertFalse(noConsent.marsRoverOnlineSyncEnabled)

        val granted = WallpaperConfig(
            marsRoverOnlineSyncEnabled = true,
            marsRoverNetworkConsentGranted = true,
        ).sanitized()
        assertTrue(granted.marsRoverOnlineSyncEnabled)
    }

    @Test
    fun rev1000ToMarsSkyProjectedConfigDoesNotMutateOriginal() {
        val original = WallpaperConfig(
            starCatalogTier = StarCatalogTier.BSC5_STANDARD,
            milkyWayEnabled = true,
            planetsEnabled = true,
            wowLayerEnabled = true,
            wowLabelsEnabled = true,
            wowLabelMode = WowLabelMode.ON_AIM,
            wowScaleMultiplier = 2.0f,
            marsStarCatalogTier = StarCatalogTier.HYG_HIGH,
            marsMilkyWayEnabled = false,
            marsSolarPlanetsEnabled = false,
            marsWowLayerEnabled = false,
            marsWowLabelsEnabled = false,
            marsWowLabelMode = WowLabelMode.ALWAYS,
            marsWowScaleMultiplier = 3.1f,
        )

        val projected = original.toMarsSkyProjectedConfig()
        assertEquals(StarCatalogTier.HYG_HIGH, projected.starCatalogTier)
        assertFalse(projected.milkyWayEnabled)
        assertFalse(projected.planetsEnabled)
        assertFalse(projected.wowLayerEnabled)
        assertFalse(projected.wowLabelsEnabled)
        assertEquals(WowLabelMode.ALWAYS, projected.wowLabelMode)
        assertEquals(3.1f, projected.wowScaleMultiplier, 1e-6f)

        // Original non-Mars fields untouched
        assertEquals(StarCatalogTier.BSC5_STANDARD, original.starCatalogTier)
        assertTrue(original.milkyWayEnabled)
        assertTrue(original.planetsEnabled)
        assertTrue(original.wowLayerEnabled)
        assertTrue(original.wowLabelsEnabled)
        assertEquals(WowLabelMode.ON_AIM, original.wowLabelMode)
        assertEquals(2.0f, original.wowScaleMultiplier, 1e-6f)

        // Preview caps also cap Mars star catalog tier
        val preview = original.withPreviewCaps()
        assertEquals(StarCatalogTier.BSC5_STANDARD, preview.marsStarCatalogTier)
    }

    @Test
    fun orbitDefaultsMatchSpecification() {
        val config = WallpaperConfig()
        assertTrue(config.orbitShowIss)
        assertTrue(config.orbitShowTiangong)
        assertEquals(1.0f, config.orbitSpeedMultiplier, 1e-6f)
        assertEquals(OrbitStationSizePreset.MEDIUM, config.orbitStationSizePreset)
        assertTrue(config.orbitLabelsEnabled)
        assertFalse(config.orbitTleAutoUpdateEnabled)
        assertFalse(config.orbitTleNetworkConsentGranted)
        assertEquals(0.72f, OrbitStationSizePreset.SMALL.scaleFactor, 1e-6f)
        assertEquals(1.00f, OrbitStationSizePreset.MEDIUM.scaleFactor, 1e-6f)
        assertEquals(1.35f, OrbitStationSizePreset.LARGE.scaleFactor, 1e-6f)
    }

    @Test
    fun orbitSpeedIsClampedToOneToTen() {
        assertEquals(10.0f, WallpaperConfig(orbitSpeedMultiplier = 99f).sanitized().orbitSpeedMultiplier, 1e-6f)
        assertEquals(1.0f, WallpaperConfig(orbitSpeedMultiplier = 0.1f).sanitized().orbitSpeedMultiplier, 1e-6f)
        assertEquals(4.5f, WallpaperConfig(orbitSpeedMultiplier = 4.5f).sanitized().orbitSpeedMultiplier, 1e-6f)
        assertEquals(
            WallpaperConfig.DEFAULT_ORBIT_SPEED,
            WallpaperConfig(orbitSpeedMultiplier = Float.NaN).sanitized().orbitSpeedMultiplier,
            1e-6f,
        )
    }

    @Test
    fun orbitTleAutoUpdateRequiresConsent() {
        assertFalse(
            WallpaperConfig(orbitTleAutoUpdateEnabled = true, orbitTleNetworkConsentGranted = false)
                .sanitized().orbitTleAutoUpdateEnabled,
        )
        assertTrue(
            WallpaperConfig(orbitTleAutoUpdateEnabled = true, orbitTleNetworkConsentGranted = true)
                .sanitized().orbitTleAutoUpdateEnabled,
        )
    }

    @Test
    fun isEarthOrbitActiveModeCoversAllModes() {
        assertTrue(WallpaperConfig(wallpaperMode = WallpaperMode.EARTH).isEarthOrbitActiveMode())
        assertTrue(WallpaperConfig(wallpaperMode = WallpaperMode.EARTH_MOON_SPACE).isEarthOrbitActiveMode())
        assertFalse(WallpaperConfig(wallpaperMode = WallpaperMode.STARRY_SKY).isEarthOrbitActiveMode())
        assertFalse(WallpaperConfig(wallpaperMode = WallpaperMode.MARS).isEarthOrbitActiveMode())
    }

    @Test
    fun hasAnyOrbitalStationEnabledAndPreviewCapsKeepStations() {
        assertTrue(WallpaperConfig().hasAnyOrbitalStationEnabled())
        assertTrue(WallpaperConfig(orbitShowIss = false).hasAnyOrbitalStationEnabled())
        assertTrue(WallpaperConfig(orbitShowTiangong = false).hasAnyOrbitalStationEnabled())
        assertFalse(WallpaperConfig(orbitShowIss = false, orbitShowTiangong = false).hasAnyOrbitalStationEnabled())

        val preview = WallpaperConfig(orbitSpeedMultiplier = 3f, orbitStationSizePreset = OrbitStationSizePreset.LARGE)
            .withPreviewCaps()
        assertTrue(preview.orbitShowIss)
        assertTrue(preview.orbitShowTiangong)
        assertEquals(3f, preview.orbitSpeedMultiplier, 1e-6f)
        assertEquals(OrbitStationSizePreset.LARGE, preview.orbitStationSizePreset)
    }

    @Test
    fun orbitKeysRoundTripThroughPreferencesAndReset() {
        val custom = WallpaperConfig(
            orbitShowIss = false,
            orbitShowTiangong = false,
            orbitSpeedMultiplier = 7.5f,
            orbitStationSizePreset = OrbitStationSizePreset.SMALL,
            orbitLabelsEnabled = false,
            orbitTleAutoUpdateEnabled = true,
            orbitTleNetworkConsentGranted = true,
        )
        val prefs = mutablePreferencesOf()
        prefs.writeWallpaperConfig(custom)
        assertEquals(custom, prefs.toWallpaperConfig())

        prefs.resetToDefaultConfig()
        assertEquals(WallpaperConfig(), prefs.toWallpaperConfig())

        val bad = mutablePreferencesOf(stringPreferencesKey("orbit_station_size_preset") to "HUGE")
        assertEquals(OrbitStationSizePreset.MEDIUM, bad.toWallpaperConfig().orbitStationSizePreset)
    }

    @Test
    fun rev2912DefaultsAreOptInAnd120() {
        val c = WallpaperConfig()
        assertFalse(c.cloudDynamicsEnabled)
        assertFalse(c.cloudStormCloudsEnabled)
        assertFalse(c.cloudLightningEnabled)
        assertEquals(120, c.earthMoonScalePercent)
        assertEquals(120, c.effectiveEarthMoonScalePercent())
    }

    @Test
    fun earthMoonScaleClampsAndIsIndependentOfEarthScale() {
        assertEquals(30, WallpaperConfig(earthMoonScalePercent = 10).sanitized().earthMoonScalePercent)
        assertEquals(260, WallpaperConfig(earthMoonScalePercent = 300).sanitized().earthMoonScalePercent)
        assertEquals(240, WallpaperConfig(earthMoonScalePercent = 240).sanitized().earthMoonScalePercent)
        assertEquals(30, WallpaperConfig(earthMoonScalePercent = 10).effectiveEarthMoonScalePercent())
        assertEquals(260, WallpaperConfig(earthMoonScalePercent = 300).effectiveEarthMoonScalePercent())
        assertEquals(240, WallpaperConfig(earthMoonScalePercent = 240).effectiveEarthMoonScalePercent())

        val c = WallpaperConfig(earthScalePercent = 200, earthCloudAutoScaleEnabled = false, earthMoonScalePercent = 240)
        assertEquals(150, c.sanitized().earthScalePercent)
        assertEquals(150, c.effectiveEarthScalePercent())
        assertEquals(240, c.sanitized().earthMoonScalePercent)
        val d = WallpaperConfig(earthScalePercent = 80, earthCloudAutoScaleEnabled = false, earthMoonScalePercent = 260)
        assertEquals(80, d.effectiveEarthScalePercent())
        assertEquals(260, d.effectiveEarthMoonScalePercent())
    }

    @Test
    fun previewCapsKeepRev2912And29121Fields() {
        val p = WallpaperConfig(
            cloudDynamicsEnabled = true,
            cloudStormCloudsEnabled = true,
            cloudLightningEnabled = true,
            earthMoonScalePercent = 240,
        ).withPreviewCaps()
        assertTrue(p.cloudDynamicsEnabled)
        assertTrue(p.cloudStormCloudsEnabled)
        assertTrue(p.cloudLightningEnabled)
        assertEquals(240, p.earthMoonScalePercent)
    }

    @Test
    fun rev2912KeysRoundTripAndReset() {
        val custom = WallpaperConfig(
            cloudDynamicsEnabled = true,
            cloudStormCloudsEnabled = true,
            cloudLightningEnabled = true,
            earthMoonScalePercent = 77,
        )
        val prefs = mutablePreferencesOf()
        prefs.writeWallpaperConfig(custom)
        assertEquals(custom, prefs.toWallpaperConfig())
        assertEquals(77, prefs[intPreferencesKey("earth_moon_scale_percent")])

        prefs.resetToDefaultConfig()
        val reset = prefs.toWallpaperConfig()
        assertFalse(reset.cloudDynamicsEnabled)
        assertFalse(reset.cloudStormCloudsEnabled)
        assertFalse(reset.cloudLightningEnabled)
        assertEquals(120, reset.earthMoonScalePercent)
        assertEquals(120, prefs[intPreferencesKey("earth_moon_scale_percent")])
    }

    @Test
    fun rev29121SplitStormCloudsAndLightningRoundTripIndependently() {
        val prefs = mutablePreferencesOf()

        val stormsOnly = WallpaperConfig(
            cloudStormCloudsEnabled = true,
            cloudLightningEnabled = false,
        )
        prefs.writeWallpaperConfig(stormsOnly)
        val restoredStormsOnly = prefs.toWallpaperConfig()
        assertEquals(stormsOnly, restoredStormsOnly)
        assertTrue(restoredStormsOnly.cloudStormCloudsEnabled)
        assertFalse(restoredStormsOnly.cloudLightningEnabled)

        val lightningOnly = WallpaperConfig(
            cloudStormCloudsEnabled = false,
            cloudLightningEnabled = true,
        )
        prefs.writeWallpaperConfig(lightningOnly)
        val restoredLightningOnly = prefs.toWallpaperConfig()
        assertEquals(lightningOnly, restoredLightningOnly)
        assertFalse(restoredLightningOnly.cloudStormCloudsEnabled)
        assertTrue(restoredLightningOnly.cloudLightningEnabled)
    }

    @Test
    fun rev29121LegacyStormsLightningKeyMigratesToBothFlagsAndIsRemovedOnWrite() {
        val legacyKey = booleanPreferencesKey("cloud_storms_lightning_enabled")
        val stormCloudsKey = booleanPreferencesKey("cloud_storm_clouds_enabled")
        val lightningKey = booleanPreferencesKey("cloud_lightning_enabled")

        // Legacy true -> enables both new flags on read while preserving MEDIUM preset default
        val prefs = mutablePreferencesOf(legacyKey to true)
        val migrated = prefs.toWallpaperConfig()
        assertTrue(migrated.cloudStormCloudsEnabled)
        assertTrue(migrated.cloudLightningEnabled)
        assertEquals(LightningIntensityPreset.MEDIUM, migrated.cloudLightningIntensityPreset)

        // Explicit new keys override legacy key individually
        val partialOverride = mutablePreferencesOf(
            legacyKey to true,
            stormCloudsKey to false,
        ).toWallpaperConfig()
        assertFalse(partialOverride.cloudStormCloudsEnabled)
        assertTrue(partialOverride.cloudLightningEnabled)

        // Writing removes the legacy key while persisting the new split keys
        prefs.writeWallpaperConfig(migrated.copy(cloudStormCloudsEnabled = false))
        assertNull(prefs[legacyKey])
        assertEquals(false, prefs[stormCloudsKey])
        assertEquals(true, prefs[lightningKey])
        val afterWrite = prefs.toWallpaperConfig()
        assertFalse(afterWrite.cloudStormCloudsEnabled)
        assertTrue(afterWrite.cloudLightningEnabled)
    }

    @Test
    fun migrationV100ToV110EarthMoonScale() {
        val scale = intPreferencesKey("earth_scale_percent")
        val auto = booleanPreferencesKey("earth_cloud_auto_scale_enabled")
        val mode = stringPreferencesKey("cloud_mode")

        // fresh install
        assertEquals(120, mutablePreferencesOf().toWallpaperConfig().earthMoonScalePercent)
        // default v1.0.0 must not shrink to 100
        val v100 = mutablePreferencesOf(scale to 100, auto to true, mode to CloudMode.BASIC_PROCEDURAL.name)
        assertEquals(120, v100.toWallpaperConfig().earthMoonScalePercent)
        // manual scale
        val manual = mutablePreferencesOf(scale to 80, auto to false)
        assertEquals(80, manual.toWallpaperConfig().earthMoonScalePercent)
        // clouds off
        val off = mutablePreferencesOf(scale to 100, auto to true, mode to CloudMode.OFF.name)
        assertEquals(100, off.toWallpaperConfig().earthMoonScalePercent)
        // explicit v1.1.0 key wins
        val explicit = mutablePreferencesOf(scale to 100, auto to true, intPreferencesKey("earth_moon_scale_percent") to 55)
        assertEquals(55, explicit.toWallpaperConfig().earthMoonScalePercent)
    }

    @Test
    fun rev2912And29121CloudLayerContractUniformsAndBindingDefaults() {
        assertEquals("uCloudDynamicsEnabled", EarthCloudUniforms.U_CLOUD_DYNAMICS_ENABLED)
        assertEquals("uCloudStormsEnabled", EarthCloudUniforms.U_CLOUD_STORMS_ENABLED)
        assertEquals("uCloudLightningEnabled", EarthCloudUniforms.U_CLOUD_LIGHTNING_ENABLED)
        assertEquals("uCloudFlowPhase", EarthCloudUniforms.U_CLOUD_FLOW_PHASE)

        val defaultBinding = CloudEarthShadowBinding(shaderMode = EarthCloudUniforms.SHADER_MODE_OFF)
        assertFalse(defaultBinding.dynamicsEnabled)
        assertFalse(defaultBinding.stormsEnabled)
        assertEquals(0.0f, defaultBinding.flowPhase, 1e-6f)
    }

    // ---- Revision 2912-2 ----

    @Test
    fun rev29122LightningDefaultsAndPresetsMatchSpecification() {
        val config = WallpaperConfig()
        assertEquals(LightningIntensityPreset.MEDIUM, config.cloudLightningIntensityPreset)
        assertEquals(LightningFlashSizePreset.MEDIUM, config.cloudLightningSizePreset)
        assertTrue(config.cloudLightningBranchingEnabled)
        assertTrue(config.cloudLightningCloudGlowEnabled)
        assertFalse(config.cloudLightningFallbackRandomEnabled)

        assertEquals(0.55f, LightningIntensityPreset.LOW.lambdaPerSec, 1e-6f)
        assertEquals(3, LightningIntensityPreset.LOW.maxConcurrent)
        assertEquals(2, LightningIntensityPreset.LOW.batterySaverMaxConcurrent)

        assertEquals(1.05f, LightningIntensityPreset.MEDIUM.lambdaPerSec, 1e-6f)
        assertEquals(5, LightningIntensityPreset.MEDIUM.maxConcurrent)
        assertEquals(2, LightningIntensityPreset.MEDIUM.batterySaverMaxConcurrent)

        assertEquals(1.95f, LightningIntensityPreset.HIGH.lambdaPerSec, 1e-6f)
        assertEquals(8, LightningIntensityPreset.HIGH.maxConcurrent)
        assertEquals(2, LightningIntensityPreset.HIGH.batterySaverMaxConcurrent)

        assertEquals(0.72f, LightningFlashSizePreset.SMALL.scaleFactor, 1e-6f)
        assertEquals(1.00f, LightningFlashSizePreset.MEDIUM.scaleFactor, 1e-6f)
        assertEquals(1.38f, LightningFlashSizePreset.LARGE.scaleFactor, 1e-6f)
    }

    @Test
    fun rev29122WithPreviewCapsPreservesAllNewLightningFields() {
        val custom = WallpaperConfig(
            cloudLightningEnabled = true,
            cloudLightningIntensityPreset = LightningIntensityPreset.HIGH,
            cloudLightningSizePreset = LightningFlashSizePreset.LARGE,
            cloudLightningBranchingEnabled = false,
            cloudLightningCloudGlowEnabled = false,
            cloudLightningFallbackRandomEnabled = true,
        )
        val preview = custom.withPreviewCaps()

        assertTrue(preview.isPreviewOverride)
        assertTrue(preview.cloudLightningEnabled)
        assertEquals(LightningIntensityPreset.HIGH, preview.cloudLightningIntensityPreset)
        assertEquals(LightningFlashSizePreset.LARGE, preview.cloudLightningSizePreset)
        assertFalse(preview.cloudLightningBranchingEnabled)
        assertFalse(preview.cloudLightningCloudGlowEnabled)
        assertTrue(preview.cloudLightningFallbackRandomEnabled)
    }

    @Test
    fun rev29122MigrationFrom29121PercentsAndRoundTripWork() {
        val legacyFreqKey = intPreferencesKey("cloud_lightning_frequency_percent")
        val legacyAmountKey = intPreferencesKey("cloud_lightning_amount_percent")
        val intensityKey = stringPreferencesKey("cloud_lightning_intensity_preset")
        val sizeKey = stringPreferencesKey("cloud_lightning_size_preset")

        // Fresh install defaults to MEDIUM
        assertEquals(
            LightningIntensityPreset.MEDIUM,
            mutablePreferencesOf().toWallpaperConfig().cloudLightningIntensityPreset,
        )

        // Legacy percent pairs map by average: < 30 -> LOW, <= 65 -> MEDIUM, > 65 -> HIGH
        assertEquals(
            LightningIntensityPreset.LOW,
            mutablePreferencesOf(legacyFreqKey to 15, legacyAmountKey to 20)
                .toWallpaperConfig().cloudLightningIntensityPreset,
        )
        assertEquals(
            LightningIntensityPreset.MEDIUM,
            mutablePreferencesOf(legacyFreqKey to 40, legacyAmountKey to 35)
                .toWallpaperConfig().cloudLightningIntensityPreset,
        )
        assertEquals(
            LightningIntensityPreset.HIGH,
            mutablePreferencesOf(legacyFreqKey to 80, legacyAmountKey to 85)
                .toWallpaperConfig().cloudLightningIntensityPreset,
        )
        // Exact threshold boundaries
        assertEquals(
            LightningIntensityPreset.LOW,
            mutablePreferencesOf(legacyFreqKey to 29, legacyAmountKey to 29)
                .toWallpaperConfig().cloudLightningIntensityPreset,
        )
        assertEquals(
            LightningIntensityPreset.MEDIUM,
            mutablePreferencesOf(legacyFreqKey to 30, legacyAmountKey to 30)
                .toWallpaperConfig().cloudLightningIntensityPreset,
        )
        assertEquals(
            LightningIntensityPreset.MEDIUM,
            mutablePreferencesOf(legacyFreqKey to 65, legacyAmountKey to 65)
                .toWallpaperConfig().cloudLightningIntensityPreset,
        )
        assertEquals(
            LightningIntensityPreset.HIGH,
            mutablePreferencesOf(legacyFreqKey to 66, legacyAmountKey to 66)
                .toWallpaperConfig().cloudLightningIntensityPreset,
        )
        // Single legacy key present uses legacy defaults (40 / 35) for the missing peer
        assertEquals(
            LightningIntensityPreset.LOW,
            mutablePreferencesOf(legacyFreqKey to 10)
                .toWallpaperConfig().cloudLightningIntensityPreset,
        )
        assertEquals(
            LightningIntensityPreset.HIGH,
            mutablePreferencesOf(legacyAmountKey to 100)
                .toWallpaperConfig().cloudLightningIntensityPreset,
        )

        // Explicit new preset key always wins over legacy percent keys
        val explicit = mutablePreferencesOf(
            legacyFreqKey to 95,
            legacyAmountKey to 95,
            intensityKey to LightningIntensityPreset.LOW.name,
        ).toWallpaperConfig()
        assertEquals(LightningIntensityPreset.LOW, explicit.cloudLightningIntensityPreset)

        // Unknown persisted enum values fall back safely to MEDIUM
        val corrupted = mutablePreferencesOf(
            intensityKey to "EXTREME",
            sizeKey to "GIANT",
        ).toWallpaperConfig()
        assertEquals(LightningIntensityPreset.MEDIUM, corrupted.cloudLightningIntensityPreset)
        assertEquals(LightningFlashSizePreset.MEDIUM, corrupted.cloudLightningSizePreset)

        // Round-trip save/read persists all 5 new keys and strips legacy percent keys
        val prefs = mutablePreferencesOf(legacyFreqKey to 80, legacyAmountKey to 85)
        val custom = WallpaperConfig(
            cloudLightningEnabled = true,
            cloudLightningIntensityPreset = LightningIntensityPreset.HIGH,
            cloudLightningSizePreset = LightningFlashSizePreset.SMALL,
            cloudLightningBranchingEnabled = false,
            cloudLightningCloudGlowEnabled = false,
            cloudLightningFallbackRandomEnabled = true,
        )
        prefs.writeWallpaperConfig(custom)
        assertNull(prefs[legacyFreqKey])
        assertNull(prefs[legacyAmountKey])
        assertEquals(custom, prefs.toWallpaperConfig())

        // Reset restores all 5 Rev 2912-2 defaults
        prefs.resetToDefaultConfig()
        val reset = prefs.toWallpaperConfig()
        assertEquals(LightningIntensityPreset.MEDIUM, reset.cloudLightningIntensityPreset)
        assertEquals(LightningFlashSizePreset.MEDIUM, reset.cloudLightningSizePreset)
        assertTrue(reset.cloudLightningBranchingEnabled)
        assertTrue(reset.cloudLightningCloudGlowEnabled)
        assertFalse(reset.cloudLightningFallbackRandomEnabled)
    }

    @Test
    fun rev29122LightningUniformsAndZeroGcContractsAreValid() {
        assertEquals("uLightningCount", EarthCloudUniforms.U_LIGHTNING_COUNT)
        assertEquals("uLightningPosRadius", EarthCloudUniforms.U_LIGHTNING_POS_RADIUS)
        assertEquals("uLightningIntensity", EarthCloudUniforms.U_LIGHTNING_INTENSITY)

        assertEquals(8, MAX_LIGHTNING_LIGHTS)
        assertEquals(4, MAX_STROKES_PER_EVENT)

        val feed = LightningGpuFeed()
        assertEquals(MAX_LIGHTNING_LIGHTS, feed.maxLights)
        assertEquals(MAX_LIGHTNING_LIGHTS * 4, feed.posRadiusVec4.size)
        assertEquals(MAX_LIGHTNING_LIGHTS * 4, feed.intensityVec4.size)
        feed.count = 3
        feed.clear()
        assertEquals(0, feed.count)

        assertEquals(0, LightningGpuFeed.EMPTY.count)
        assertEquals(0, NoOpLightningSimulation.activeEventCount)
        assertEquals(LightningGpuFeed.EMPTY, NoOpLightningSimulation.gpuFeed)

        var visited = false
        NoOpLightningSimulation.forEachActiveStroke(LightningStrokeDrawItem()) { visited = true }
        assertFalse(visited)
        NoOpLightningSimulation.reset()
        NoOpCloudLayer.setLightningFeed(feed)
    }
}
