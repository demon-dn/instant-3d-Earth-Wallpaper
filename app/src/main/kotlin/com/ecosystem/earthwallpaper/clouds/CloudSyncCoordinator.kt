package com.ecosystem.earthwallpaper.clouds

import android.content.Context
import android.os.SystemClock
import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.ProCloudSource
import com.ecosystem.earthwallpaper.settings.TextureQuality
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-wide Pro cloud sync. No WakeLock, WorkManager or Service: network runs only while an
 * engine is visible (or on explicit [refreshNow]) and only with user consent.
 */
class CloudSyncCoordinator(
    private val scope: CoroutineScope,
    private val cache: DiskCloudCache,
    private val matteasonSource: CloudDataSource = MatteasonCloudDataSource(),
    private val nasaGibsSource: CloudDataSource = NasaGibsCloudDataSource(),
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val monoClockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : CloudStateSource {

    private val lock = Any()
    private val visibleEngines = mutableSetOf<String>()
    private var config: WallpaperConfig = WallpaperConfig()
    private var syncJob: Job? = null
    private var lastAutoCheckMono: Long? = null
    private var statusBeforeSync: ProCloudStatus = ProCloudStatus.Disabled
    private var diskLoaded = false

    @Volatile
    private var snapshot: CloudTexturePairSnapshot = CloudTexturePairSnapshot.EMPTY
    private val status = MutableStateFlow<ProCloudStatus>(ProCloudStatus.Disabled)

    override val statusFlow: StateFlow<ProCloudStatus> = status.asStateFlow()

    override fun latestSnapshot(): CloudTexturePairSnapshot = snapshot

    override fun onConfigUpdated(config: WallpaperConfig) {
        synchronized(lock) {
            this.config = config
            if (!isActive()) {
                cancelSyncLocked()
                status.value = if (config.cloudMode == CloudMode.PRO_SATELLITE) {
                    ProCloudStatus.AwaitingNetworkConsent
                } else {
                    ProCloudStatus.Disabled
                }
            } else {
                if (status.value is ProCloudStatus.Disabled || status.value is ProCloudStatus.AwaitingNetworkConsent) {
                    // Newly enabled: allow an immediate check.
                    lastAutoCheckMono = null
                }
                maybeAutoSyncLocked()
            }
        }
    }

    override fun onEngineVisibilityChanged(engineId: String, visible: Boolean) {
        synchronized(lock) {
            if (visible) visibleEngines.add(engineId) else visibleEngines.remove(engineId)
            if (visibleEngines.isEmpty()) cancelSyncLocked() else maybeAutoSyncLocked()
        }
    }

    override fun refreshNow(force: Boolean) {
        synchronized(lock) {
            if (!isActive()) return
            if (syncJob?.isActive == true) {
                if (!force) return
                cancelSyncLocked()
            }
            startSyncLocked()
        }
    }

    private fun isActive(): Boolean =
        config.cloudMode == CloudMode.PRO_SATELLITE && config.proCloudNetworkConsentGranted

    private fun maybeAutoSyncLocked() {
        if (!isActive() || visibleEngines.isEmpty() || syncJob?.isActive == true) return
        val now = monoClockMs()
        val last = lastAutoCheckMono
        if (last != null && now - last < MIN_AUTO_CHECK_INTERVAL_MS) return
        lastAutoCheckMono = now
        startSyncLocked()
    }

    private fun startSyncLocked() {
        statusBeforeSync = status.value
        val cfg = config
        syncJob = scope.launch { runSync(cfg) }
    }

    private fun cancelSyncLocked() {
        val job = syncJob ?: return
        syncJob = null
        if (job.isActive) {
            job.cancel()
            lastAutoCheckMono = null
            if (status.value is ProCloudStatus.Updating) status.value = statusBeforeSync
        }
    }

    private fun resolutionFor(cfg: WallpaperConfig): CloudRasterResolution =
        if (cfg.isPreviewOverride || cfg.textureQuality == TextureQuality.LOW_1K) {
            CloudRasterResolution.LOW_1024
        } else {
            CloudRasterResolution.MED_2048
        }

    private suspend fun runSync(cfg: WallpaperConfig) {
        val resolution = resolutionFor(cfg)
        val sources = if (cfg.proCloudSource == ProCloudSource.NASA_GIBS) {
            listOf(nasaGibsSource, matteasonSource)
        } else {
            listOf(matteasonSource, nasaGibsSource)
        }
        val meta = withContext(ioDispatcher) { cache.readMeta() }
        var lastEndpoint = sources.first().endpointHost
        var lastReason = "no source"

        for (source in sources) {
            lastEndpoint = source.endpointHost
            status.value = ProCloudStatus.Updating(source.sourceId, source.endpointHost, wallClockMs())
            val validators = meta?.takeIf {
                it.source == source.sourceId && it.width == resolution.width && it.height == resolution.height
            }
            val result = try {
                source.fetchGlobalClouds(resolution, validators?.etag, validators?.lastModified)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudFetchResult.Failure(e.javaClass.simpleName, source.endpointHost)
            }
            when (result) {
                is CloudFetchResult.Updated -> {
                    if (publishUpdate(result, source.sourceId, resolution, meta)) return
                    lastEndpoint = result.endpointUrl
                    lastReason = "decode/store failed"
                }
                is CloudFetchResult.NotModified -> {
                    if (publishNotModified(result, source.sourceId)) return
                    lastEndpoint = result.endpointUrl
                    lastReason = "304 without cached image"
                }
                is CloudFetchResult.Failure -> {
                    lastEndpoint = result.endpointUrl
                    lastReason = result.reason
                }
            }
        }
        publishOffline(lastEndpoint, lastReason)
    }

    private suspend fun publishUpdate(
        result: CloudFetchResult.Updated,
        sourceId: ProCloudSource,
        resolution: CloudRasterResolution,
        oldMeta: CloudCacheMeta?,
    ): Boolean {
        val now = wallClockMs()
        val generation = maxOf(snapshot.current?.generationId ?: 0L, oldMeta?.generationId ?: 0L) + 1
        val frame = withContext(ioDispatcher) {
            val decoded = cache.decode(result.bytes, resolution, generation, now, sourceId) ?: return@withContext null
            try {
                cache.store(
                    result.bytes,
                    CloudCacheMeta(
                        result.etag, result.lastModified, now, now, sourceId,
                        resolution.width, resolution.height, generation,
                    ),
                )
                decoded
            } catch (_: java.io.IOException) {
                null
            }
        } ?: return false
        synchronized(lock) {
            snapshot = CloudTexturePairSnapshot(
                previous = snapshot.current,
                current = frame,
                transitionStartRealtimeMs = monoClockMs(),
            )
            status.value = ProCloudStatus.LiveUpdated(sourceId, result.endpointUrl, now)
        }
        return true
    }

    private suspend fun publishNotModified(result: CloudFetchResult.NotModified, sourceId: ProCloudSource): Boolean {
        val now = wallClockMs()
        if (snapshot.current == null && !loadFromDisk()) return false
        withContext(ioDispatcher) { cache.touchChecked(now) }
        status.value = ProCloudStatus.LiveUpdated(sourceId, result.endpointUrl, now, notModified304 = true)
        return true
    }

    private suspend fun publishOffline(endpointUrl: String, reason: String) {
        val now = wallClockMs()
        if (snapshot.current != null || loadFromDisk()) {
            val source = snapshot.current?.source ?: ProCloudSource.MATTEASON_EUMETSAT
            status.value = ProCloudStatus.FromCache(source, endpointUrl, now, reason)
        } else {
            status.value = ProCloudStatus.FallbackProcedural(reason, endpointUrl, now)
        }
    }

    /** Loads the disk cache into the snapshot. Returns `true` when a current frame is available. */
    private suspend fun loadFromDisk(): Boolean {
        val (prev, curr) = withContext(ioDispatcher) { cache.loadFrames() }
        if (curr == null) return false
        synchronized(lock) {
            if (snapshot.current == null) {
                snapshot = CloudTexturePairSnapshot(previous = prev, current = curr, transitionStartRealtimeMs = monoClockMs())
            }
        }
        return true
    }

    companion object {
        const val MIN_AUTO_CHECK_INTERVAL_MS: Long = 30 * 60_000L

        @Volatile
        private var instance: CloudSyncCoordinator? = null

        fun getInstance(context: Context): CloudSyncCoordinator =
            instance ?: synchronized(this) {
                instance ?: CloudSyncCoordinator(
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
                    cache = DiskCloudCache(File(context.applicationContext.cacheDir, "clouds")),
                ).also { instance = it }
            }
    }
}
