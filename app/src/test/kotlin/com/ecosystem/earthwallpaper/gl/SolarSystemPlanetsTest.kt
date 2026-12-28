package com.ecosystem.earthwallpaper.gl

import com.ecosystem.earthwallpaper.model.CelestialFrameState
import com.ecosystem.earthwallpaper.model.PlanetRenderItem
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WallpaperMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SolarSystemPlanetsTest {

    @Test
    fun discSizeRespectsMinAndMaxBoundsAcrossScaleMultipliers() {
        val screenDim = 1080f
        val pixelScale = SolarSystemPlanetsLayer.computePixelScale(screenDim)
        assertEquals(1.0f, pixelScale, 1e-4f)

        val expectedMin = SolarSystemPlanetsLayer.MIN_SIZE_PX * pixelScale
        val expectedMax = SolarSystemPlanetsLayer.MAX_SIZE_PX * pixelScale

        val scales = listOf(1.0f, 2.0f, 3.5f, 5.0f)
        val diameters = listOf(
            0.0f,
            0.000011f, // Neptune
            0.000017f, // Uranus
            0.00009f,  // Saturn
            0.00018f,  // Venus
            0.00024f,  // Jupiter
            0.01f,     // extreme value to verify upper cap
        )

        for (diam in diameters) {
            var prev = 0f
            for (scale in scales) {
                val size = SolarSystemPlanetsLayer.computeDiscSizePx(diam, screenDim, scale)
                assertTrue("size=$size must be >= $expectedMin (diam=$diam, scale=$scale)", size >= expectedMin - 1e-4f)
                assertTrue("size=$size must be <= $expectedMax (diam=$diam, scale=$scale)", size <= expectedMax + 1e-4f)
                assertTrue("size must be non-decreasing with scaleMultiplier", size >= prev - 1e-4f)
                prev = size
            }
        }

        // High-DPI clamping check
        assertEquals(0.55f, SolarSystemPlanetsLayer.computePixelScale(100f), 1e-4f)
        assertEquals(2.4f, SolarSystemPlanetsLayer.computePixelScale(4000f), 1e-4f)
    }

    @Test
    fun fluxFactorOrdersBrightnessByVisualMagnitude() {
        val venus = SolarSystemPlanetsLayer.computeFluxFactor(-4.4f)
        val jupiter = SolarSystemPlanetsLayer.computeFluxFactor(-2.6f)
        val saturn = SolarSystemPlanetsLayer.computeFluxFactor(0.4f)
        val neptune = SolarSystemPlanetsLayer.computeFluxFactor(7.8f)

        assertTrue("Venus ($venus) > Jupiter ($jupiter)", venus > jupiter)
        assertTrue("Jupiter ($jupiter) > Saturn ($saturn)", jupiter > saturn)
        assertTrue("Saturn ($saturn) > Neptune ($neptune)", saturn > neptune)
        assertTrue("Neptune ($neptune) > 0.40", neptune > 0.40f)
        assertEquals(0.42f, neptune, 1e-4f)
    }

    @Test
    fun selectPlanetsUsesAreocentricListInMarsModeAndGeocentricOtherwise() {
        val geocentric = listOf(
            planet("venus"),
            planet("mars"),
            planet("jupiter"),
        )
        val areocentric = listOf(
            planet("venus"),
            planet("earth"),
            planet("jupiter"),
        )
        val celestial = CelestialFrameState.EMPTY.copy(
            planets = geocentric,
            areocentricPlanets = areocentric,
        )

        // MARS mode picks areocentric list, Mars scale and Mars label toggle
        val marsConfig = WallpaperConfig(
            wallpaperMode = WallpaperMode.MARS,
            marsSolarPlanetsEnabled = true,
            marsSolarPlanetsScaleMultiplier = 3.5f,
            marsSolarPlanetLabelsEnabled = true,
        )
        val marsSel = SolarSystemPlanetsLayer.selectPlanets(marsConfig, celestial)
        assertTrue(marsSel.planets.any { it.id == "earth" })
        assertFalse(marsSel.planets.any { it.id == "mars" })
        assertEquals(3.5f, marsSel.scaleMultiplier, 1e-4f)
        assertTrue(marsSel.labelsEnabled)

        // MARS fallback when areocentric list is empty filters out "mars"
        val fallbackSel = SolarSystemPlanetsLayer.selectPlanets(
            marsConfig,
            celestial.copy(areocentricPlanets = emptyList()),
        )
        assertFalse(fallbackSel.planets.any { it.id == "mars" })
        assertEquals(listOf("venus", "jupiter"), fallbackSel.planets.map { it.id })

        // MARS disabled returns empty list
        val marsDisabled = SolarSystemPlanetsLayer.selectPlanets(
            marsConfig.copy(marsSolarPlanetsEnabled = false),
            celestial,
        )
        assertTrue(marsDisabled.planets.isEmpty())

        // Non-Mars modes pick geocentric list with default 2.0x scale and labels disabled
        for (mode in listOf(WallpaperMode.EARTH, WallpaperMode.EARTH_MOON_SPACE, WallpaperMode.STARRY_SKY)) {
            val cfg = WallpaperConfig(
                wallpaperMode = mode,
                planetsEnabled = true,
                marsSolarPlanetsScaleMultiplier = 4.5f,
                marsSolarPlanetLabelsEnabled = true,
            )
            val sel = SolarSystemPlanetsLayer.selectPlanets(cfg, celestial)
            assertTrue(sel.planets.any { it.id == "mars" })
            assertFalse(sel.planets.any { it.id == "earth" })
            assertEquals(WallpaperConfig.DEFAULT_SOLAR_PLANETS_SCALE, sel.scaleMultiplier, 1e-4f)
            assertFalse(sel.labelsEnabled)

            val disabled = SolarSystemPlanetsLayer.selectPlanets(cfg.copy(planetsEnabled = false), celestial)
            assertTrue(disabled.planets.isEmpty())
        }
    }

    private fun planet(id: String): PlanetRenderItem = PlanetRenderItem(
        id = id,
        eqX = 0f,
        eqY = 0f,
        eqZ = 1f,
        vmag = 0f,
        r = 1f,
        g = 0.9f,
        b = 0.8f,
    )
}
