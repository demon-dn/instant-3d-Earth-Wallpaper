package com.ecosystem.earthwallpaper.satellites

import android.content.Context
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URL
import java.util.Properties
import javax.net.ssl.HttpsURLConnection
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

data class TleFetchResult(
    val rawTleText: String?,
    val etag: String? = null,
    val lastModifiedHeader: String? = null,
    val notModified304: Boolean = false,
    val errorReason: String? = null,
)

/**
 * Consent-gated, battery-safe TLE provider for ISS (`25544`) and Tiangong (`48274`).
 *
 * Guarantees:
 * - 0 network bytes at startup and 0 network bytes unless
 *   `orbitTleAutoUpdateEnabled && orbitTleNetworkConsentGranted &&
 *   isEarthOrbitActiveMode() && hasAnyOrbitalStationEnabled()`.
 * - Automatic refresh runs only while at least one wallpaper `Engine` is visible, throttled
 *   to [MIN_SYNC_INTERVAL_MS] (`12 hours`).
 * - Instant `syncJob.cancel()` when the last visible `Engine` hides (no `WakeLock`, no background jobs).
 * - Persistent cache in `filesDir/orbital_tle_cache.properties` with `ETag` / `Last-Modified` (`HTTP 304`)
 *   and seamless offline fallback to `assets/tle/stations_fallback.tle`.
 */
class TleRepository(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val filesDir: File? = null,
    private val bundledTleLoader: () -> String? = ::loadBundledTleFromProjectFiles,
    private val fetcher: (url: String, etag: String?, lastModified: String?) -> TleFetchResult = ::fetchCelestrakHttps,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : OrbitalTleSource {

    private val lock = Any()
    private val cacheFile: File? = filesDir?.let { File(it, CACHE_FILE_NAME) }
    private val visibleEngines = mutableSetOf<String>()
    private var config: WallpaperConfig = WallpaperConfig()
    private var syncJob: Job? = null

    private val bundledSet: StationTleSet
    private var cachedSet: StationTleSet? = null
    private var cachedEtag: String? = null
    private var cachedLastModified: String? = null
    private var lastAutoAttemptMs: Long? = null
    private var hadNetworkFailure: Boolean = false

    @Volatile
    private var activeSet: StationTleSet

    private val status: MutableStateFlow<TleSyncStatus>
    override val statusFlow: StateFlow<TleSyncStatus>

    init {
        val bundledRaw = try {
            bundledTleLoader()
        } catch (_: Exception) {
            null
        }
        bundledSet = if (!bundledRaw.isNullOrBlank()) {
            TleParser.parseStations(
                text = bundledRaw,
                sourceTag = TleDataOrigin.BUNDLED_ASSET,
                fetchedAtUtcMillis = 0L,
            )
        } else {
            EMPTY_BUNDLED_SET
        }

        val disk = readCacheFromDisk()
        if (disk != null) {
            cachedSet = disk.tleSet
            cachedEtag = disk.etag
            cachedLastModified = disk.lastModified
            if (disk.tleSet.fetchedAtUtcMillis > 0L) {
                lastAutoAttemptMs = disk.tleSet.fetchedAtUtcMillis
            }
        }

        val now = clockMs()
        val currentCached = cachedSet
        if (currentCached != null && !currentCached.isEmpty) {
            activeSet = currentCached
            status = MutableStateFlow(
                TleSyncStatus.Cached(
                    updatedAtMillis = currentCached.fetchedAtUtcMillis,
                    tleEpochMillis = currentCached.latestEpochUtcMillis,
                    isStaleOver7Days = isEpochStaleOver7Days(currentCached.latestEpochUtcMillis, now),
                ),
            )
        } else if (!bundledSet.isEmpty) {
            activeSet = bundledSet
            status = MutableStateFlow(
                TleSyncStatus.BundledOffline(
                    tleEpochMillis = bundledSet.latestEpochUtcMillis,
                    isStaleOver7Days = isEpochStaleOver7Days(bundledSet.latestEpochUtcMillis, now),
                ),
            )
        } else {
            activeSet = EMPTY_BUNDLED_SET
            status = MutableStateFlow(TleSyncStatus.Unavailable)
        }
        statusFlow = status.asStateFlow()
    }

    override fun currentTleSet(): StationTleSet = activeSet

    override fun onConfigUpdated(config: WallpaperConfig) {
        synchronized(lock) {
            val wasAllowed = isSyncAllowedLocked()
            this.config = config
            if (!isSyncAllowedLocked()) {
                hadNetworkFailure = false
                cancelSyncLocked()
                status.value = computeIdleStatusLocked(clockMs())
                return
            }
            if (!wasAllowed) {
                // Re-arm auto-check when newly enabled, while still respecting fresh disk cache (< 12h).
                lastAutoAttemptMs = cachedSet?.fetchedAtUtcMillis?.takeIf { it > 0L }
            }
            status.value = computeIdleStatusLocked(clockMs())
            maybeAutoSyncLocked()
        }
    }

    override fun onEngineVisibilityChanged(engineTag: String, visible: Boolean) {
        synchronized(lock) {
            if (visible) visibleEngines.add(engineTag) else visibleEngines.remove(engineTag)
            if (visibleEngines.isEmpty()) {
                cancelSyncLocked()
            } else {
                if (syncJob?.isActive != true) {
                    status.value = computeIdleStatusLocked(clockMs())
                }
                maybeAutoSyncLocked()
            }
        }
    }

    override fun requestManualRefresh() {
        synchronized(lock) {
            if (!isSyncAllowedLocked()) {
                status.value = computeIdleStatusLocked(clockMs())
                return
            }
            if (syncJob?.isActive == true) return
            lastAutoAttemptMs = clockMs()
            startSyncLocked()
        }
    }

    private fun isSyncAllowedLocked(): Boolean =
        config.orbitTleAutoUpdateEnabled &&
            config.orbitTleNetworkConsentGranted &&
            config.isEarthOrbitActiveMode() &&
            config.hasAnyOrbitalStationEnabled()

    private fun maybeAutoSyncLocked() {
        if (!isSyncAllowedLocked() || visibleEngines.isEmpty() || syncJob?.isActive == true) return
        val now = clockMs()
        val lastFetch = cachedSet?.fetchedAtUtcMillis ?: 0L
        if (lastFetch > 0L) {
            val sinceFetch = now - lastFetch
            if (sinceFetch in 0 until MIN_SYNC_INTERVAL_MS) return
        }
        val lastAttempt = lastAutoAttemptMs
        if (lastAttempt != null) {
            val sinceAttempt = now - lastAttempt
            if (sinceAttempt in 0 until MIN_SYNC_INTERVAL_MS) return
        }
        lastAutoAttemptMs = now
        startSyncLocked()
    }

    private fun startSyncLocked() {
        status.value = TleSyncStatus.Syncing
        syncJob = scope.launch { runSync() }
    }

    private fun cancelSyncLocked() {
        val job = syncJob ?: return
        syncJob = null
        if (job.isActive) {
            job.cancel()
            lastAutoAttemptMs = cachedSet?.fetchedAtUtcMillis?.takeIf { it > 0L }
            if (status.value is TleSyncStatus.Syncing) {
                status.value = computeIdleStatusLocked(clockMs())
            }
        }
    }

    private fun computeIdleStatusLocked(nowMs: Long): TleSyncStatus {
        val currentCached = cachedSet
        if (currentCached != null && !currentCached.isEmpty) {
            return TleSyncStatus.Cached(
                updatedAtMillis = currentCached.fetchedAtUtcMillis,
                tleEpochMillis = currentCached.latestEpochUtcMillis,
                isStaleOver7Days = isEpochStaleOver7Days(currentCached.latestEpochUtcMillis, nowMs),
            )
        }
        if (!bundledSet.isEmpty) {
            val stale = isEpochStaleOver7Days(bundledSet.latestEpochUtcMillis, nowMs)
            return if (hadNetworkFailure && isSyncAllowedLocked()) {
                TleSyncStatus.FallbackBundled(
                    tleEpochMillis = bundledSet.latestEpochUtcMillis,
                    isStaleOver7Days = stale,
                    networkErrorHint = true,
                )
            } else {
                TleSyncStatus.BundledOffline(
                    tleEpochMillis = bundledSet.latestEpochUtcMillis,
                    isStaleOver7Days = stale,
                )
            }
        }
        return TleSyncStatus.Unavailable
    }

    private suspend fun runSync() {
        val (prevSet, prevEtag, prevLastMod) = synchronized(lock) {
            val hasCache = cachedSet != null && cachedSet?.isEmpty == false
            Triple(
                cachedSet,
                if (hasCache) cachedEtag else null,
                if (hasCache) cachedLastModified else null,
            )
        }

        val result = try {
            withContext(ioDispatcher) {
                fetcher(CELESTRAK_STATIONS_URL, prevEtag, prevLastMod)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TleFetchResult(rawTleText = null, errorReason = e.javaClass.simpleName)
        }

        val now = clockMs()

        if (result.notModified304 && prevSet != null && !prevSet.isEmpty) {
            val refreshed = prevSet.copy(fetchedAtUtcMillis = now)
            val newEtag = result.etag ?: prevEtag
            val newLastMod = result.lastModifiedHeader ?: prevLastMod
            withContext(ioDispatcher) {
                writeCacheToDisk(refreshed, newEtag, newLastMod)
            }
            synchronized(lock) {
                cachedSet = refreshed
                cachedEtag = newEtag
                cachedLastModified = newLastMod
                lastAutoAttemptMs = now
                hadNetworkFailure = false
                activeSet = refreshed
                status.value = computeIdleStatusLocked(now)
            }
            return
        }

        val rawText = result.rawTleText
        val parsed = if (!rawText.isNullOrBlank()) {
            TleParser.parseStations(
                text = rawText,
                sourceTag = TleDataOrigin.NETWORK_CACHE,
                fetchedAtUtcMillis = now,
            )
        } else {
            null
        }

        if (parsed != null && !parsed.isEmpty) {
            val merged = StationTleSet(
                iss = parsed.iss ?: prevSet?.iss,
                tiangong = parsed.tiangong ?: prevSet?.tiangong,
                sourceTag = TleDataOrigin.NETWORK_CACHE,
                fetchedAtUtcMillis = now,
            )
            val newEtag = result.etag ?: prevEtag
            val newLastMod = result.lastModifiedHeader ?: prevLastMod
            withContext(ioDispatcher) {
                writeCacheToDisk(merged, newEtag, newLastMod)
            }
            synchronized(lock) {
                cachedSet = merged
                cachedEtag = newEtag
                cachedLastModified = newLastMod
                lastAutoAttemptMs = now
                hadNetworkFailure = false
                activeSet = merged
                status.value = computeIdleStatusLocked(now)
            }
        } else {
            synchronized(lock) {
                hadNetworkFailure = true
                status.value = computeIdleStatusLocked(now)
            }
        }
    }

    private data class DiskCacheSnapshot(
        val tleSet: StationTleSet,
        val etag: String?,
        val lastModified: String?,
    )

    private fun readCacheFromDisk(): DiskCacheSnapshot? {
        val file = cacheFile ?: return null
        if (!file.exists()) return null
        val props = Properties()
        try {
            FileInputStream(file).use { props.load(it) }
        } catch (_: Exception) {
            return null
        }

        val fetchedAtMs = props.getProperty("fetchedAtUtcMillis")?.toLongOrNull() ?: return null
        if (fetchedAtMs <= 0L) return null

        val sb = StringBuilder(320)
        appendCachedStationLines(props, "iss", sb)
        appendCachedStationLines(props, "tiangong", sb)
        if (sb.isEmpty()) return null

        val parsed = TleParser.parseStations(
            text = sb.toString(),
            sourceTag = TleDataOrigin.NETWORK_CACHE,
            fetchedAtUtcMillis = fetchedAtMs,
        )
        if (parsed.isEmpty) return null

        return DiskCacheSnapshot(
            tleSet = parsed,
            etag = props.getProperty("etag")?.takeIf { it.isNotBlank() },
            lastModified = props.getProperty("lastModified")?.takeIf { it.isNotBlank() },
        )
    }

    private fun appendCachedStationLines(props: Properties, prefix: String, out: StringBuilder) {
        val line1 = props.getProperty("$prefix.line1") ?: return
        val line2 = props.getProperty("$prefix.line2") ?: return
        val name = props.getProperty("$prefix.name")
        if (!name.isNullOrBlank()) {
            out.append(name).append('\n')
        }
        out.append(line1).append('\n')
        out.append(line2).append('\n')
    }

    private fun writeCacheToDisk(tleSet: StationTleSet, etag: String?, lastModified: String?) {
        val file = cacheFile ?: return
        val props = Properties()
        props.setProperty("fetchedAtUtcMillis", tleSet.fetchedAtUtcMillis.toString())
        etag?.takeIf { it.isNotBlank() }?.let { props.setProperty("etag", it) }
        lastModified?.takeIf { it.isNotBlank() }?.let { props.setProperty("lastModified", it) }
        tleSet.iss?.let { putStationProps(props, "iss", it) }
        tleSet.tiangong?.let { putStationProps(props, "tiangong", it) }

        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(tmp).use {
                props.store(it, "Earth3DWallpaper orbital TLE cache (ISS & Tiangong)")
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Best-effort persistence; never crash wallpaper process on storage errors.
        }
    }

    private fun putStationProps(props: Properties, prefix: String, record: TleRecord) {
        props.setProperty("$prefix.name", record.name)
        props.setProperty("$prefix.line1", record.line1)
        props.setProperty("$prefix.line2", record.line2)
    }

    companion object {
        const val CELESTRAK_STATIONS_URL: String =
            "https://celestrak.org/NORAD/elements/gp.php?GROUP=stations&FORMAT=tle"
        const val MIN_SYNC_INTERVAL_MS: Long = 12L * 60L * 60L * 1000L
        const val STALE_WARNING_AGE_MS: Long = 7L * 24L * 60L * 60L * 1000L
        const val CONNECT_TIMEOUT_MS: Int = 6_000
        const val READ_TIMEOUT_MS: Int = 8_000
        const val MAX_RESPONSE_BYTES: Int = 256 * 1024
        const val CACHE_FILE_NAME: String = "orbital_tle_cache.properties"
        const val BUNDLED_ASSET_PATH: String = "tle/stations_fallback.tle"

        private val EMPTY_BUNDLED_SET = StationTleSet(
            iss = null,
            tiangong = null,
            sourceTag = TleDataOrigin.BUNDLED_ASSET,
            fetchedAtUtcMillis = 0L,
        )

        fun isEpochStaleOver7Days(tleEpochMillis: Long, nowUtcMillis: Long): Boolean =
            tleEpochMillis <= 0L || (nowUtcMillis - tleEpochMillis) > STALE_WARNING_AGE_MS

        internal fun loadBundledTleFromProjectFiles(): String? {
            val candidates = listOf(
                File("src/main/assets/$BUNDLED_ASSET_PATH"),
                File("app/src/main/assets/$BUNDLED_ASSET_PATH"),
            )
            val found = candidates.firstOrNull { it.isFile } ?: return null
            return found.readText(Charsets.UTF_8)
        }

        private fun loadBundledTleFromAssets(context: Context): String? =
            try {
                context.assets.open(BUNDLED_ASSET_PATH).bufferedReader(Charsets.UTF_8).use {
                    it.readText()
                }
            } catch (_: Exception) {
                null
            }

        private fun fetchCelestrakHttps(
            url: String,
            etag: String?,
            lastModified: String?,
        ): TleFetchResult {
            if (!url.startsWith("https://")) {
                return TleFetchResult(rawTleText = null, errorReason = "non-https URL rejected")
            }
            var conn: HttpsURLConnection? = null
            return try {
                conn = (URL(url).openConnection() as HttpsURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "text/plain, */*")
                    setRequestProperty("User-Agent", "Earth3DWallpaper/1.1 (Android)")
                    if (!etag.isNullOrBlank()) setRequestProperty("If-None-Match", etag)
                    if (!lastModified.isNullOrBlank()) setRequestProperty("If-Modified-Since", lastModified)
                }
                when (val code = conn.responseCode) {
                    HttpsURLConnection.HTTP_NOT_MODIFIED -> TleFetchResult(
                        rawTleText = null,
                        etag = conn.getHeaderField("ETag"),
                        lastModifiedHeader = conn.getHeaderField("Last-Modified"),
                        notModified304 = true,
                    )
                    HttpsURLConnection.HTTP_OK -> {
                        val contentLength = conn.contentLengthLong
                        if (contentLength > MAX_RESPONSE_BYTES) {
                            return TleFetchResult(rawTleText = null, errorReason = "response too large")
                        }
                        val bytes = conn.inputStream.use { stream ->
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val read = stream.read(buf)
                                if (read <= 0) break
                                total += read
                                if (total > MAX_RESPONSE_BYTES) {
                                    return TleFetchResult(
                                        rawTleText = null,
                                        errorReason = "response exceeded 256KB",
                                    )
                                }
                                out.write(buf, 0, read)
                            }
                            out.toByteArray()
                        }
                        TleFetchResult(
                            rawTleText = bytes.toString(Charsets.UTF_8),
                            etag = conn.getHeaderField("ETag"),
                            lastModifiedHeader = conn.getHeaderField("Last-Modified"),
                        )
                    }
                    else -> TleFetchResult(rawTleText = null, errorReason = "HTTP $code")
                }
            } catch (e: Exception) {
                TleFetchResult(rawTleText = null, errorReason = e.javaClass.simpleName)
            } finally {
                conn?.disconnect()
            }
        }

        @Volatile
        private var instance: TleRepository? = null

        fun getInstance(context: Context): TleRepository =
            instance ?: synchronized(this) {
                val appContext = context.applicationContext
                instance ?: TleRepository(
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                    filesDir = appContext.filesDir,
                    bundledTleLoader = { loadBundledTleFromAssets(appContext) },
                ).also { instance = it }
            }
    }
}
