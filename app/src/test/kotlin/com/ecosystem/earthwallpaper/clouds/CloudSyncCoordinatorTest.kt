package com.ecosystem.earthwallpaper.clouds

import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.ProCloudSource
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.nio.ByteBuffer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSyncCoordinatorTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeClock(var now: Long = 1_000_000L) {
        fun advance(ms: Long) { now += ms }
    }

    private class FakeSource(
        override val sourceId: ProCloudSource,
        var results: MutableList<CloudFetchResult>,
        val delayMs: Long = 0L,
    ) : CloudDataSource {
        override val endpointHost: String = "https://${sourceId.name.lowercase()}.test"
        var calls = 0
        var lastEtag: String? = null

        override suspend fun fetchGlobalClouds(
            resolution: CloudRasterResolution,
            etag: String?,
            lastModified: String?,
        ): CloudFetchResult {
            calls++
            lastEtag = etag
            if (delayMs > 0) delay(delayMs)
            return if (results.size > 1) results.removeAt(0) else results.first()
        }
    }

    private fun updated(etag: String = "e1", tag: Byte = 1) =
        CloudFetchResult.Updated(byteArrayOf(tag), "image/jpeg", etag, "lm", "https://x.test/img")

    private val fail = CloudFetchResult.Failure("HTTP 500", "https://x.test/img")

    private class Env(
        val scope: TestScope,
        val clock: FakeClock,
        val matteason: FakeSource,
        val nasa: FakeSource,
        val coordinator: CloudSyncCoordinator,
        val decodeCount: () -> Int,
    )

    private fun TestScope.env(
        matteason: List<CloudFetchResult>,
        nasa: List<CloudFetchResult> = listOf(fail),
        matteasonDelayMs: Long = 0L,
    ): Env {
        val clock = FakeClock()
        val m = FakeSource(ProCloudSource.MATTEASON_EUMETSAT, matteason.toMutableList(), matteasonDelayMs)
        val n = FakeSource(ProCloudSource.NASA_GIBS, nasa.toMutableList())
        var decodes = 0
        val cache = DiskCloudCache(tmp.newFolder()) { _, _ -> decodes++; ByteBuffer.allocate(4) }
        val c = CloudSyncCoordinator(
            scope = this,
            cache = cache,
            matteasonSource = m,
            nasaGibsSource = n,
            wallClockMs = { clock.now },
            monoClockMs = { clock.now },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        return Env(this, clock, m, n, c) { decodes }
    }

    private fun pro(consent: Boolean) =
        WallpaperConfig(cloudMode = CloudMode.PRO_SATELLITE, proCloudNetworkConsentGranted = consent)

    @Test
    fun noConsent_zeroNetworkCalls() = runTest {
        val e = env(listOf(updated()))
        e.coordinator.onConfigUpdated(pro(false))
        e.coordinator.onEngineVisibilityChanged("a", true)
        e.coordinator.refreshNow(force = true)
        advanceUntilIdle()
        assertEquals(0, e.matteason.calls + e.nasa.calls)
        assertEquals(ProCloudStatus.AwaitingNetworkConsent, e.coordinator.statusFlow.value)
        e.coordinator.onConfigUpdated(WallpaperConfig())
        assertEquals(ProCloudStatus.Disabled, e.coordinator.statusFlow.value)
    }

    @Test
    fun success_shiftsPreviousAndCurrent() = runTest {
        val e = env(listOf(updated("e1"), updated("e2")))
        e.coordinator.onConfigUpdated(pro(true))
        e.coordinator.onEngineVisibilityChanged("a", true)
        advanceUntilIdle()
        val first = e.coordinator.latestSnapshot()
        assertNull(first.previous)
        assertNotNull(first.current)
        assertTrue(e.coordinator.statusFlow.value is ProCloudStatus.LiveUpdated)

        e.coordinator.refreshNow(force = true)
        advanceUntilIdle()
        val second = e.coordinator.latestSnapshot()
        assertEquals(first.current, second.previous)
        assertTrue(second.current!!.generationId > first.current!!.generationId)
    }

    @Test
    fun notModified_sendsEtagAndSkipsDecode() = runTest {
        val e = env(listOf(updated("etag-1"), CloudFetchResult.NotModified("https://x.test/img")))
        e.coordinator.onConfigUpdated(pro(true))
        e.coordinator.onEngineVisibilityChanged("a", true)
        advanceUntilIdle()
        val decodesAfterFirst = e.decodeCount()
        val current = e.coordinator.latestSnapshot().current

        e.coordinator.refreshNow(force = true)
        advanceUntilIdle()
        assertEquals("etag-1", e.matteason.lastEtag)
        assertEquals(decodesAfterFirst, e.decodeCount())
        assertEquals(current, e.coordinator.latestSnapshot().current)
        val st = e.coordinator.statusFlow.value as ProCloudStatus.LiveUpdated
        assertTrue(st.notModified304)
    }

    @Test
    fun throttle_30Minutes() = runTest {
        val e = env(listOf(updated()))
        e.coordinator.onConfigUpdated(pro(true))
        e.coordinator.onEngineVisibilityChanged("a", true)
        advanceUntilIdle()
        assertEquals(1, e.matteason.calls)

        e.coordinator.onEngineVisibilityChanged("a", false)
        e.clock.advance(10 * 60_000L)
        e.coordinator.onEngineVisibilityChanged("a", true)
        advanceUntilIdle()
        assertEquals(1, e.matteason.calls)

        e.coordinator.onEngineVisibilityChanged("a", false)
        e.clock.advance(CloudSyncCoordinator.MIN_AUTO_CHECK_INTERVAL_MS)
        e.coordinator.onEngineVisibilityChanged("a", true)
        advanceUntilIdle()
        assertEquals(2, e.matteason.calls)
    }

    @Test
    fun invisible_cancelsInFlightSync() = runTest {
        val e = env(listOf(updated()), matteasonDelayMs = 5_000L)
        e.coordinator.onConfigUpdated(pro(true))
        e.coordinator.onEngineVisibilityChanged("a", true)
        testScheduler.runCurrent()
        assertTrue(e.coordinator.statusFlow.value is ProCloudStatus.Updating)

        e.coordinator.onEngineVisibilityChanged("a", false)
        advanceUntilIdle()
        assertNull(e.coordinator.latestSnapshot().current)
        assertTrue(e.coordinator.statusFlow.value !is ProCloudStatus.Updating)
    }

    @Test
    fun matteasonFailure_fallsBackToNasa() = runTest {
        val e = env(listOf(fail), nasa = listOf(updated("n1")))
        e.coordinator.onConfigUpdated(pro(true))
        e.coordinator.onEngineVisibilityChanged("a", true)
        advanceUntilIdle()
        assertEquals(1, e.matteason.calls)
        assertEquals(1, e.nasa.calls)
        val st = e.coordinator.statusFlow.value as ProCloudStatus.LiveUpdated
        assertEquals(ProCloudSource.NASA_GIBS, st.source)
        assertNotNull(e.coordinator.latestSnapshot().current)
    }

    @Test
    fun bothFail_emptyCache_procedural_thenCache() = runTest {
        val e = env(listOf(fail))
        e.coordinator.onConfigUpdated(pro(true))
        e.coordinator.onEngineVisibilityChanged("a", true)
        advanceUntilIdle()
        assertTrue(e.coordinator.statusFlow.value is ProCloudStatus.FallbackProcedural)

        // Seed the disk cache through a working coordinator sharing the same cache dir.
        val dir = tmp.newFolder()
        val cache = DiskCloudCache(dir) { _, _ -> ByteBuffer.allocate(4) }
        val ok = CloudSyncCoordinator(
            this, cache, FakeSource(ProCloudSource.MATTEASON_EUMETSAT, mutableListOf(updated())),
            FakeSource(ProCloudSource.NASA_GIBS, mutableListOf(fail)),
            { 1L }, { 1L }, StandardTestDispatcher(testScheduler),
        )
        ok.onConfigUpdated(pro(true))
        ok.refreshNow(force = true)
        advanceUntilIdle()

        val offline = CloudSyncCoordinator(
            this, cache, FakeSource(ProCloudSource.MATTEASON_EUMETSAT, mutableListOf(fail)),
            FakeSource(ProCloudSource.NASA_GIBS, mutableListOf(fail)),
            { 2L }, { 2L }, StandardTestDispatcher(testScheduler),
        )
        offline.onConfigUpdated(pro(true))
        offline.refreshNow(force = true)
        advanceUntilIdle()
        assertTrue(offline.statusFlow.value is ProCloudStatus.FromCache)
        assertNotNull(offline.latestSnapshot().current)
    }
}
