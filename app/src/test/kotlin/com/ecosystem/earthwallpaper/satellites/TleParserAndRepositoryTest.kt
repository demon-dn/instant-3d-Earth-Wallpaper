package com.ecosystem.earthwallpaper.satellites

import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WallpaperMode
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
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

class TleParserAndRepositoryTest {

    private fun resolveBundledTleFile(): File {
        val candidates = listOf(
            File("src/main/assets/tle/stations_fallback.tle"),
            File("app/src/main/assets/tle/stations_fallback.tle"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Missing bundled stations_fallback.tle in ${File(".").absolutePath}")
    }

    private fun withAdjustedChecksum(line68Or69: String): String {
        val body = line68Or69.substring(0, 68)
        return body + TleParser.checksumMod10(body).toString()
    }

    @Test
    fun bundledStationsFallbackTleParsesIssAndTiangongWithExactChecksums() {
        val text = resolveBundledTleFile().readText(Charsets.UTF_8)
        assertTrue("Expected bundled header dated 2026-12-28", text.contains("2026-12-28"))

        val set = TleParser.parseStations(text, TleDataOrigin.BUNDLED_ASSET, 0L)
        assertFalse(set.isEmpty)

        val iss = set.iss
        val tiangong = set.tiangong
        assertNotNull("ISS (25544) must be parsed", iss)
        assertNotNull("TIANGONG (48274) must be parsed", tiangong)

        assertEquals(25544, iss!!.noradId)
        assertEquals(StationId.ISS, iss.stationId)
        assertTrue(TleParser.isChecksumValid(iss.line1))
        assertTrue(TleParser.isChecksumValid(iss.line2))

        assertEquals(48274, tiangong!!.noradId)
        assertEquals(StationId.TIANGONG, tiangong.stationId)
        assertTrue(TleParser.isChecksumValid(tiangong.line1))
        assertTrue(TleParser.isChecksumValid(tiangong.line2))

        val yearIss = Instant.ofEpochMilli(iss.epochUtcMillis).atZone(ZoneOffset.UTC).year
        assertEquals(2026, yearIss)
    }

    @Test
    fun parserSupportsTwoLineFormatNameFallbackYear19xxAndRejectsBrokenChecksumOrMismatchedIds() {
        val bundled = TleParser.parseStations(
            resolveBundledTleFile().readText(Charsets.UTF_8),
            TleDataOrigin.BUNDLED_ASSET,
            0L,
        )
        val iss = bundled.iss!!

        // 1. Corrupt checksum in line 2 -> rejected
        val lastDigit = iss.line2.last() - '0'
        val badDigit = ((lastDigit + 1) % 10).digitToChar()
        val corruptedLine2 = iss.line2.substring(0, 68) + badDigit
        val rejectedChecksum = TleParser.parseStations(
            "ISS (ZARYA)\n${iss.line1}\n$corruptedLine2\n",
            TleDataOrigin.BUNDLED_ASSET,
            0L,
        )
        assertNull(rejectedChecksum.iss)
        assertTrue(rejectedChecksum.isEmpty)

        // 2. Mismatched NORAD IDs between line 1 and line 2 -> rejected
        val mismatchedLine2 = withAdjustedChecksum("2 99999" + iss.line2.substring(7, 68))
        val rejectedMismatch = TleParser.parseRecords("ISS (ZARYA)\n${iss.line1}\n$mismatchedLine2")
        assertTrue(rejectedMismatch.isEmpty())

        // 3. 2-line format (no title line) matched strictly by NORAD ID
        val twoLineParsed = TleParser.parseStations(
            "${iss.line1}\n${iss.line2}\n",
            TleDataOrigin.NETWORK_CACHE,
            1234L,
        )
        assertNotNull(twoLineParsed.iss)
        assertEquals(25544, twoLineParsed.iss!!.noradId)

        // 4. Priority 2 case-insensitive name fallback when NORAD ID is non-standard + 1998 epoch (yy>=57)
        val l1_1998 = withAdjustedChecksum("1 99991U 98067A   98324.28472222  .00005241  00000+0  99677-4 0  9990")
        val l2_1998 = withAdjustedChecksum("2 99991" + iss.line2.substring(7, 68))
        val nameFallback = TleParser.parseRecords("  zarya  \n$l1_1998\n$l2_1998")
        assertEquals(1, nameFallback.size)
        assertEquals(StationId.ISS, nameFallback[0].stationId)
        val year1998 = Instant.ofEpochMilli(nameFallback[0].epochUtcMillis).atZone(ZoneOffset.UTC).year
        assertEquals(1998, year1998)
    }

    @Test
    fun repositoryMakesZeroNetworkCallsUnlessAllFourConsentModeAndStationGatesPass() {
        val tempDir = Files.createTempDirectory("tle_consent_gate").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var fetchCalls = 0
            val bundledText = resolveBundledTleFile().readText(Charsets.UTF_8)
            val parsedBundled = TleParser.parseStations(bundledText, TleDataOrigin.BUNDLED_ASSET, 0L)
            val nowMs = parsedBundled.latestEpochUtcMillis + 24L * 3600_000L

            val repo = TleRepository(
                scope = scope,
                filesDir = tempDir,
                bundledTleLoader = { bundledText },
                fetcher = { _, _, _ ->
                    fetchCalls++
                    TleFetchResult(rawTleText = bundledText)
                },
                clockMs = { nowMs },
                ioDispatcher = Dispatchers.Unconfined,
            )

            // Startup: 0 network bytes, BundledOffline
            assertEquals(0, fetchCalls)
            val initialStatus = repo.statusFlow.value
            assertTrue(initialStatus is TleSyncStatus.BundledOffline)
            assertFalse((initialStatus as TleSyncStatus.BundledOffline).isStaleOver7Days)

            repo.onEngineVisibilityChanged("home_engine", true)
            assertEquals(0, fetchCalls)

            // Missing consent
            repo.onConfigUpdated(
                WallpaperConfig(
                    wallpaperMode = WallpaperMode.EARTH,
                    orbitShowIss = true,
                    orbitTleAutoUpdateEnabled = true,
                    orbitTleNetworkConsentGranted = false,
                ),
            )
            repo.requestManualRefresh()
            assertEquals(0, fetchCalls)

            // Consent granted, but autoUpdate disabled
            repo.onConfigUpdated(
                WallpaperConfig(
                    wallpaperMode = WallpaperMode.EARTH,
                    orbitShowIss = true,
                    orbitTleAutoUpdateEnabled = false,
                    orbitTleNetworkConsentGranted = true,
                ),
            )
            assertEquals(0, fetchCalls)

            // Non-Earth mode (MARS)
            repo.onConfigUpdated(
                WallpaperConfig(
                    wallpaperMode = WallpaperMode.MARS,
                    orbitShowIss = true,
                    orbitTleAutoUpdateEnabled = true,
                    orbitTleNetworkConsentGranted = true,
                ),
            )
            assertEquals(0, fetchCalls)

            // Both stations disabled
            repo.onConfigUpdated(
                WallpaperConfig(
                    wallpaperMode = WallpaperMode.EARTH,
                    orbitShowIss = false,
                    orbitShowTiangong = false,
                    orbitTleAutoUpdateEnabled = true,
                    orbitTleNetworkConsentGranted = true,
                ),
            )
            assertEquals(0, fetchCalls)
            assertTrue(repo.statusFlow.value is TleSyncStatus.BundledOffline)
        } finally {
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun repositoryPersistsCacheSurvivesRestartRespects12hThrottle304And8DayStaleFlag() {
        val tempDir = Files.createTempDirectory("tle_cache_persist").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val bundledText = resolveBundledTleFile().readText(Charsets.UTF_8)
            val epochMs = TleParser.parseStations(bundledText, TleDataOrigin.BUNDLED_ASSET, 0L)
                .latestEpochUtcMillis
            var clock = epochMs + 2L * 3600_000L // +2 hours after TLE epoch

            var fetchCalls = 0
            var receivedEtag: String? = null
            var return304 = false

            val enabledConfig = WallpaperConfig(
                wallpaperMode = WallpaperMode.EARTH_MOON_SPACE,
                orbitShowIss = true,
                orbitShowTiangong = true,
                orbitTleAutoUpdateEnabled = true,
                orbitTleNetworkConsentGranted = true,
            )

            val repo1 = TleRepository(
                scope = scope,
                filesDir = tempDir,
                bundledTleLoader = { bundledText },
                fetcher = { _, etag, _ ->
                    fetchCalls++
                    receivedEtag = etag
                    if (return304) {
                        TleFetchResult(rawTleText = null, etag = "\"v1\"", notModified304 = true)
                    } else {
                        TleFetchResult(
                            rawTleText = bundledText,
                            etag = "\"v1\"",
                            lastModifiedHeader = "Sun, 27 Dec 2026 18:00:00 GMT",
                        )
                    }
                },
                clockMs = { clock },
                ioDispatcher = Dispatchers.Unconfined,
            )

            repo1.onConfigUpdated(enabledConfig)
            // Engine not visible yet -> 0 auto-sync calls
            assertEquals(0, fetchCalls)

            repo1.onEngineVisibilityChanged("lock_engine", true)
            assertEquals(1, fetchCalls)
            assertEquals(TleDataOrigin.NETWORK_CACHE, repo1.currentTleSet().sourceTag)
            val cached1 = repo1.statusFlow.value as TleSyncStatus.Cached
            assertEquals(clock, cached1.updatedAtMillis)
            assertFalse(cached1.isStaleOver7Days)
            assertTrue(File(tempDir, TleRepository.CACHE_FILE_NAME).isFile)

            // Restart a brand-new TleRepository instance 4 hours later (< 12h) on the same tempDir
            clock += 4L * 3600_000L
            val repo2 = TleRepository(
                scope = scope,
                filesDir = tempDir,
                bundledTleLoader = { bundledText },
                fetcher = { _, etag, _ ->
                    fetchCalls++
                    receivedEtag = etag
                    if (return304) {
                        TleFetchResult(rawTleText = null, etag = "\"v1\"", notModified304 = true)
                    } else {
                        TleFetchResult(rawTleText = bundledText, etag = "\"v1\"")
                    }
                },
                clockMs = { clock },
                ioDispatcher = Dispatchers.Unconfined,
            )

            // Loaded from disk cache immediately on startup with 0 network calls
            assertEquals(1, fetchCalls)
            assertEquals(TleDataOrigin.NETWORK_CACHE, repo2.currentTleSet().sourceTag)
            assertTrue(repo2.statusFlow.value is TleSyncStatus.Cached)

            // Enabling sync + visible engine within 12h window must NOT hit network
            repo2.onConfigUpdated(enabledConfig)
            repo2.onEngineVisibilityChanged("home_engine", true)
            assertEquals(1, fetchCalls)

            // Advance past 12h AND make epoch 8 days old -> triggers ETag 304 refresh & sets isStaleOver7Days=true
            return304 = true
            clock = epochMs + 8L * 24L * 3600_000L
            repo2.onEngineVisibilityChanged("home_engine", false)
            repo2.onEngineVisibilityChanged("home_engine", true)

            assertEquals(2, fetchCalls)
            assertEquals("\"v1\"", receivedEtag)
            val staleCached = repo2.statusFlow.value as TleSyncStatus.Cached
            assertEquals(clock, staleCached.updatedAtMillis)
            assertTrue("8-day-old TLE epoch must set isStaleOver7Days=true", staleCached.isStaleOver7Days)
        } finally {
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun repositoryCancelsActiveSyncJobWhenHiddenAndFallsBackToBundledOnNetworkFailure() = runBlocking {
        val tempDir = Files.createTempDirectory("tle_cancel_vis").toFile()
        val slowScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val unconfinedScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val bundledText = resolveBundledTleFile().readText(Charsets.UTF_8)
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()

            val enabledConfig = WallpaperConfig(
                wallpaperMode = WallpaperMode.EARTH,
                orbitShowIss = true,
                orbitTleAutoUpdateEnabled = true,
                orbitTleNetworkConsentGranted = true,
            )

            val slowRepo = TleRepository(
                scope = slowScope,
                filesDir = tempDir,
                bundledTleLoader = { bundledText },
                fetcher = { _, _, _ ->
                    started.complete(Unit)
                    runBlocking { gate.await() }
                    TleFetchResult(rawTleText = bundledText)
                },
            )
            slowRepo.onConfigUpdated(enabledConfig)
            slowRepo.onEngineVisibilityChanged("preview_engine", true)
            started.await()
            assertEquals(TleSyncStatus.Syncing, slowRepo.statusFlow.value)

            // Hiding the last engine must immediately cancel syncJob and revert status to BundledOffline
            slowRepo.onEngineVisibilityChanged("preview_engine", false)
            assertTrue(
                "Expected status to leave Syncing immediately when visibleEngines is empty",
                slowRepo.statusFlow.value is TleSyncStatus.BundledOffline,
            )
            gate.complete(Unit)

            // Network error with no disk cache -> FallbackBundled(..., networkErrorHint = true)
            val offlineRepo = TleRepository(
                scope = unconfinedScope,
                filesDir = tempDir,
                bundledTleLoader = { bundledText },
                fetcher = { _, _, _ -> TleFetchResult(rawTleText = null, errorReason = "UnknownHostException") },
                ioDispatcher = Dispatchers.Unconfined,
            )
            offlineRepo.onConfigUpdated(enabledConfig)
            offlineRepo.onEngineVisibilityChanged("home_engine", true)
            val fb = offlineRepo.statusFlow.value
            assertTrue("Expected FallbackBundled on network error, got $fb", fb is TleSyncStatus.FallbackBundled)
            assertTrue((fb as TleSyncStatus.FallbackBundled).networkErrorHint)
            assertNotNull(offlineRepo.currentTleSet().iss)
            assertNotNull(offlineRepo.currentTleSet().tiangong)
        } finally {
            slowScope.cancel()
            unconfinedScope.cancel()
            tempDir.deleteRecursively()
        }
    }
}
