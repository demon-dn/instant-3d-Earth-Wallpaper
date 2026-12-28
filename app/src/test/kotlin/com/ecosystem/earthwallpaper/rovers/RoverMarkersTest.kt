package com.ecosystem.earthwallpaper.rovers

import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WallpaperMode
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoverMarkersTest {

    @Test
    fun parseCanonicalAndRealRoversJsonIfPresent() {
        val canonical = RoverCatalogLoader.parse(
            ByteArrayInputStream(RoverCatalogLoader.CANONICAL_ROVERS_JSON.toByteArray(Charsets.UTF_8)),
        )
        assertEquals(7, canonical.size)
        assertValidCatalog(canonical)

        val realFile = listOf(
            File("src/main/assets/catalogs/rovers.json"),
            File("app/src/main/assets/catalogs/rovers.json"),
        ).firstOrNull { it.exists() }
        if (realFile != null) {
            val fromFile = realFile.inputStream().use { RoverCatalogLoader.parse(it) }
            assertEquals(7, fromFile.size)
            assertValidCatalog(fromFile)
        }
    }

    private fun assertValidCatalog(rovers: List<RoverEntry>) {
        val ids = rovers.map { it.id }.toSet()
        assertTrue(
            ids.containsAll(
                listOf("pathfinder", "spirit", "opportunity", "curiosity", "perseverance", "zhurong", "ingenuity"),
            ),
        )
        for (rover in rovers) {
            assertTrue("${rover.id} lat out of range", rover.latDeg in -90f..90f)
            assertTrue("${rover.id} lon finite", rover.lonEastDeg.isFinite())
            assertNotNull("${rover.id} must have valid ISO date", rover.lastContactDateIso)
            assertNotNull(
                "${rover.id} date must format dd.MM.yyyy",
                RoverCatalogLoader.formatLastContactDate(rover.lastContactDateIso),
            )
        }
        val ingenuity = rovers.first { it.id == "ingenuity" }
        assertEquals(RoverKind.HELICOPTER, ingenuity.kind)
        assertEquals(RoverStatus.INACTIVE, ingenuity.status)
    }

    @Test
    fun formatLastContactDateStrictDdMmYyyyAndNullOnInvalid() {
        assertEquals("27.09.1997", RoverCatalogLoader.formatLastContactDate("1997-09-27", Locale.US))
        assertEquals("22.03.2010", RoverCatalogLoader.formatLastContactDate("2010-03-22", Locale.forLanguageTag("ru")))
        assertEquals("10.06.2018", RoverCatalogLoader.formatLastContactDate("2018-06-10"))
        assertNull(RoverCatalogLoader.formatLastContactDate(null))
        assertNull(RoverCatalogLoader.formatLastContactDate(""))
        assertNull(RoverCatalogLoader.formatLastContactDate("   "))
        assertNull(RoverCatalogLoader.formatLastContactDate("invalid"))
        assertNull(RoverCatalogLoader.formatLastContactDate("2026-13-45"))
    }

    @Test
    fun backHemisphereCulledAndFocusConeSmooth() {
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )

        // Sub-camera point (lat=0, lon=0 -> +Z) facing camera at (0, 0, 5)
        val front = RoverFocusMath.evaluateMarker(
            latDeg = 0f,
            lonEastDeg = 0f,
            modelMatrix = identity,
            camX = 0f,
            camY = 0f,
            camZ = 5f,
            labelsEnabled = true,
        )
        assertTrue(front.visible)
        assertTrue(front.ndv > 0.99f)
        assertEquals(1.0f, front.targetAlpha, 0.01f)

        // Far-hemisphere point (lat=0, lon=180 -> -Z)
        val back = RoverFocusMath.evaluateMarker(
            latDeg = 0f,
            lonEastDeg = 180f,
            modelMatrix = identity,
            camX = 0f,
            camY = 0f,
            camZ = 5f,
            labelsEnabled = true,
        )
        assertFalse(back.visible)
        assertEquals(0.0f, back.targetAlpha, 0.0f)

        // Focus cone angles
        assertEquals(1.0f, RoverFocusMath.computeFocusTargetAlpha(0f, ndv = 0.9f), 0.01f)
        val midAlpha = RoverFocusMath.computeFocusTargetAlpha(12f, ndv = 0.9f)
        assertTrue("Expected mid alpha in (0, 1), got $midAlpha", midAlpha > 0.05f && midAlpha < 0.95f)
        assertEquals(0.0f, RoverFocusMath.computeFocusTargetAlpha(20f, ndv = 0.9f), 0.001f)

        // Temporal damping moves monotonically toward target
        val damped = RoverFocusMath.dampAlpha(0f, 1f, dtSec = 0.14f)
        assertTrue("Expected ~0.632 after 1 tau, got $damped", damped in 0.55f..0.72f)
    }

    @Test
    fun inactiveDatesImmutableAndSyncBlockedWithoutConsent() = runBlocking {
        val base = RoverCatalogLoader.canonicalDefaults()
        val overrides = mapOf(
            "opportunity" to CachedRoverUpdate(
                id = "opportunity",
                latDeg = 0f,
                lonEastDeg = 0f,
                lastContactDateIso = "2099-12-31",
            ),
            "pathfinder" to CachedRoverUpdate(
                id = "pathfinder",
                latDeg = 0f,
                lonEastDeg = 0f,
                lastContactDateIso = "2099-12-31",
            ),
            "curiosity" to CachedRoverUpdate(
                id = "curiosity",
                latDeg = -4.72f,
                lonEastDeg = 137.45f,
                lastContactDateIso = "2027-01-05",
            ),
        )
        val merged = RoverSyncCoordinator.mergeCachedOverlays(base, overrides)
        val opportunity = merged.first { it.id == "opportunity" }
        val pathfinder = merged.first { it.id == "pathfinder" }
        val curiosity = merged.first { it.id == "curiosity" }

        assertEquals("2018-06-10", opportunity.lastContactDateIso)
        assertEquals("1997-09-27", pathfinder.lastContactDateIso)
        assertEquals("2027-01-05", curiosity.lastContactDateIso)
        assertEquals(-4.72f, curiosity.latDeg, 0.001f)

        // Sync coordinator performs 0 network calls without consent
        var fetchCalls = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coordinator = RoverSyncCoordinator(
                scope = scope,
                baseRovers = base,
                cacheFile = null,
                fetcher = { _, _, _ ->
                    fetchCalls++
                    RoverFetchResult(waypoint = null, errorReason = "should not be called")
                },
                ioDispatcher = Dispatchers.Unconfined,
            )
            coordinator.onEngineVisibilityChanged("main", true)
            coordinator.onConfigUpdated(
                WallpaperConfig(
                    wallpaperMode = WallpaperMode.MARS,
                    marsRoverOnlineSyncEnabled = true,
                    marsRoverNetworkConsentGranted = false,
                ),
            )
            coordinator.requestManualRefresh()
            assertEquals(0, fetchCalls)
            assertEquals(RoverSyncStatus.Disabled, coordinator.statusFlow.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun parseMmgisGeoJsonExtractsLastPoint() {
        val sampleGeoJson = """{
          "type": "FeatureCollection",
          "features": [
            {"type": "Feature", "geometry": {"type": "Point", "coordinates": [137.40, -4.60]}, "properties": {"date": "2026-01-01"}},
            {"type": "Feature", "geometry": {"type": "Point", "coordinates": [137.445, -4.712]}, "properties": {"date": "2026-12-27"}}
          ]
        }"""
        val wp = RoverCatalogLoader.parseLatestMmgisFeature(sampleGeoJson)
        assertNotNull(wp)
        assertEquals(137.445f, wp!!.lonEastDeg, 0.0001f)
        assertEquals(-4.712f, wp.latDeg, 0.0001f)
        assertEquals("2026-12-27", wp.dateIso)
    }
}
