package com.ecosystem.earthwallpaper.rovers

import android.content.Context
import android.os.SystemClock
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WallpaperMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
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

data class CachedRoverUpdate(
    val id: String,
    val latDeg: Float,
    val lonEastDeg: Float,
    val lastContactDateIso: String?,
    val etag: String? = null,
    val lastModified: String? = null,
)

data class RoverFetchResult(
    val waypoint: MmgisWaypoint?,
    val etag: String? = null,
    val lastModifiedHeader: String? = null,
    val notModified304: Boolean = false,
    val errorReason: String? = null,
)

/**
 * Privacy- and battery-safe optional online sync coordinator for active Mars rovers
 * (Curiosity / Perseverance).
 *
 * Guarantees:
 * - 0 network calls unless `marsRoverOnlineSyncEnabled && marsRoverNetworkConsentGranted &&
 *   wallpaperMode == WallpaperMode.MARS`.
 * - Minimum 24-hour automatic sync interval; runs only while at least one wallpaper `Engine`
 *   is visible.
 * - No `WakeLock`, no `WorkManager`, no background service.
 * - HTTPS only, 6 s connect timeout, 8 s read timeout, 512 KB response cap.
 * - Historical `INACTIVE` rover dates are strictly immutable and never overwritten by cache/network.
 */
class RoverSyncCoordinator(
    private val scope: CoroutineScope,
    private val baseRovers: List<RoverEntry>,
    private val cacheFile: File?,
    private val fetcher: (url: String, etag: String?, lastModified: String?) -> RoverFetchResult = ::fetchMmgisHttps,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val monoClockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : RoverStateSource {

    private val lock = Any()
    private val visibleEngines = mutableSetOf<String>()
    private var config: WallpaperConfig = WallpaperConfig()
    private var syncJob: Job? = null
    private var lastAttemptMonoMs: Long? = null
    private var cacheLoaded = false
    private val cachedUpdates = HashMap<String, CachedRoverUpdate>(4)
    private var lastUpdatedEpochMs: Long = 0L

    @Volatile
    private var mergedRovers: List<RoverEntry> = baseRovers

    private val status = MutableStateFlow<RoverSyncStatus>(RoverSyncStatus.Disabled)
    override val statusFlow: StateFlow<RoverSyncStatus> = status.asStateFlow()

    override fun currentRovers(): List<RoverEntry> = mergedRovers

    override fun onConfigUpdated(config: WallpaperConfig) {
        synchronized(lock) {
            val wasActive = isSyncAllowedLocked()
            this.config = config
            if (!isSyncAllowedLocked()) {
                cancelSyncLocked()
                status.value = RoverSyncStatus.Disabled
                return
            }
            if (!wasActive) {
                lastAttemptMonoMs = null
            }
            maybeAutoSyncLocked()
        }
    }

    override fun onEngineVisibilityChanged(engineTag: String, visible: Boolean) {
        synchronized(lock) {
            if (visible) visibleEngines.add(engineTag) else visibleEngines.remove(engineTag)
            if (visibleEngines.isEmpty()) {
                cancelSyncLocked()
            } else {
                maybeAutoSyncLocked()
            }
        }
    }

    override fun requestManualRefresh() {
        synchronized(lock) {
            if (!isSyncAllowedLocked()) {
                status.value = RoverSyncStatus.Disabled
                return
            }
            if (syncJob?.isActive == true) return
            lastAttemptMonoMs = monoClockMs()
            startSyncLocked()
        }
    }

    private fun isSyncAllowedLocked(): Boolean =
        config.marsRoverOnlineSyncEnabled &&
            config.marsRoverNetworkConsentGranted &&
            config.wallpaperMode == WallpaperMode.MARS

    private fun maybeAutoSyncLocked() {
        if (!isSyncAllowedLocked() || visibleEngines.isEmpty() || syncJob?.isActive == true) return
        val nowMono = monoClockMs()
        val last = lastAttemptMonoMs
        if (last != null && nowMono - last < MIN_SYNC_INTERVAL_MS) return
        lastAttemptMonoMs = nowMono
        startSyncLocked()
    }

    private fun startSyncLocked() {
        status.value = RoverSyncStatus.Syncing
        syncJob = scope.launch { runSync() }
    }

    private fun cancelSyncLocked() {
        val job = syncJob ?: return
        syncJob = null
        if (job.isActive) {
            job.cancel()
            lastAttemptMonoMs = null
            if (status.value is RoverSyncStatus.Syncing) {
                status.value = if (lastUpdatedEpochMs > 0L) {
                    RoverSyncStatus.Cached(lastUpdatedEpochMs)
                } else {
                    RoverSyncStatus.Disabled
                }
            }
        }
    }

    private suspend fun runSync() {
        withContext(ioDispatcher) {
            ensureCacheLoaded()
        }

        var updatedAny = false
        var lastError: String? = null

        for ((roverId, url) in ACTIVE_ROVER_ENDPOINTS) {
            val baseEntry = baseRovers.firstOrNull { it.id == roverId } ?: continue
            // Safety invariant: never query/overwrite non-active rovers.
            if (baseEntry.status != RoverStatus.ACTIVE) continue

            val prev = synchronized(lock) { cachedUpdates[roverId] }
            val result = try {
                withContext(ioDispatcher) {
                    fetcher(url, prev?.etag, prev?.lastModified)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RoverFetchResult(waypoint = null, errorReason = e.javaClass.simpleName)
            }

            if (result.notModified304) {
                updatedAny = true
                continue
            }

            val wp = result.waypoint
            if (wp != null) {
                val headerDate = parseHttpLastModifiedToIso(result.lastModifiedHeader)
                val candidateDate = wp.dateIso ?: headerDate
                val finalDate = pickNewestIsoDate(baseEntry.lastContactDateIso, candidateDate)
                synchronized(lock) {
                    cachedUpdates[roverId] = CachedRoverUpdate(
                        id = roverId,
                        latDeg = wp.latDeg,
                        lonEastDeg = wp.lonEastDeg,
                        lastContactDateIso = finalDate,
                        etag = result.etag ?: prev?.etag,
                        lastModified = result.lastModifiedHeader ?: prev?.lastModified,
                    )
                }
                updatedAny = true
            } else if (result.errorReason != null) {
                lastError = result.errorReason
            }
        }

        val nowWall = wallClockMs()
        val snapshotMap: Map<String, CachedRoverUpdate>
        synchronized(lock) {
            if (updatedAny) {
                lastUpdatedEpochMs = nowWall
            }
            snapshotMap = HashMap(cachedUpdates)
            mergedRovers = mergeCachedOverlays(baseRovers, snapshotMap)
        }

        if (updatedAny) {
            withContext(ioDispatcher) {
                writeCacheToDisk(snapshotMap, lastUpdatedEpochMs)
            }
            status.value = RoverSyncStatus.Cached(nowWall)
        } else {
            val reason = lastError ?: "offline"
            status.value = RoverSyncStatus.FallbackOffline(reason)
        }
    }

    private fun ensureCacheLoaded() {
        synchronized(lock) {
            if (cacheLoaded) return
            cacheLoaded = true
        }
        val file = cacheFile ?: return
        if (!file.exists()) return
        val props = Properties()
        try {
            FileInputStream(file).use { props.load(it) }
        } catch (_: Exception) {
            return
        }

        val loadedUpdatedMs = props.getProperty("updatedEpochMs")?.toLongOrNull() ?: 0L
        val loaded = HashMap<String, CachedRoverUpdate>()
        for (roverId in ACTIVE_ROVER_ENDPOINTS.keys) {
            val lat = props.getProperty("$roverId.lat")?.toFloatOrNull() ?: continue
            val lon = props.getProperty("$roverId.lon")?.toFloatOrNull() ?: continue
            if (!lat.isFinite() || !lon.isFinite()) continue
            loaded[roverId] = CachedRoverUpdate(
                id = roverId,
                latDeg = lat,
                lonEastDeg = lon,
                lastContactDateIso = RoverCatalogLoader.normalizeIsoDate(
                    props.getProperty("$roverId.date"),
                ),
                etag = props.getProperty("$roverId.etag"),
                lastModified = props.getProperty("$roverId.lastModified"),
            )
        }
        if (loaded.isNotEmpty()) {
            synchronized(lock) {
                cachedUpdates.putAll(loaded)
                if (loadedUpdatedMs > 0L) lastUpdatedEpochMs = loadedUpdatedMs
                mergedRovers = mergeCachedOverlays(baseRovers, cachedUpdates)
            }
        }
    }

    private fun writeCacheToDisk(updates: Map<String, CachedRoverUpdate>, updatedMs: Long) {
        val file = cacheFile ?: return
        val props = Properties()
        props.setProperty("updatedEpochMs", updatedMs.toString())
        for ((id, item) in updates) {
            props.setProperty("$id.lat", item.latDeg.toString())
            props.setProperty("$id.lon", item.lonEastDeg.toString())
            item.lastContactDateIso?.let { props.setProperty("$id.date", it) }
            item.etag?.let { props.setProperty("$id.etag", it) }
            item.lastModified?.let { props.setProperty("$id.lastModified", it) }
        }
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(tmp).use { props.store(it, "Earth3DWallpaper Mars active rover cache") }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Best-effort cache write; ignore storage errors on wallpaper process.
        }
    }

    companion object {
        const val MIN_SYNC_INTERVAL_MS: Long = 24L * 60L * 60L * 1000L
        const val CONNECT_TIMEOUT_MS: Int = 6_000
        const val READ_TIMEOUT_MS: Int = 8_000
        const val MAX_RESPONSE_BYTES: Int = 512 * 1024
        const val CACHE_FILE_NAME: String = "mars_rovers_cache.properties"

        val ACTIVE_ROVER_ENDPOINTS: Map<String, String> = linkedMapOf(
            "curiosity" to "https://mars.nasa.gov/mmgis-maps/MSL/Layers/json/MSL_waypoints_current.json",
            "perseverance" to "https://mars.nasa.gov/mmgis-maps/M20/Layers/json/M20_waypoints_current.json",
        )

        /**
         * Overlays cached online updates strictly onto `ACTIVE` rovers.
         * Historical `INACTIVE` rover records are NEVER modified.
         */
        fun mergeCachedOverlays(
            base: List<RoverEntry>,
            overrides: Map<String, CachedRoverUpdate>,
        ): List<RoverEntry> = base.map { entry ->
            if (entry.status != RoverStatus.ACTIVE) {
                entry
            } else {
                val ov = overrides[entry.id] ?: return@map entry
                entry.copy(
                    latDeg = if (ov.latDeg.isFinite()) ov.latDeg.coerceIn(-90f, 90f) else entry.latDeg,
                    lonEastDeg = if (ov.lonEastDeg.isFinite()) ov.lonEastDeg else entry.lonEastDeg,
                    lastContactDateIso = pickNewestIsoDate(
                        entry.lastContactDateIso,
                        ov.lastContactDateIso,
                    ),
                )
            }
        }

        fun pickNewestIsoDate(baseIso: String?, candidateIso: String?): String? {
            val baseNorm = RoverCatalogLoader.normalizeIsoDate(baseIso)
            val candNorm = RoverCatalogLoader.normalizeIsoDate(candidateIso)
            if (candNorm == null) return baseNorm
            if (baseNorm == null) return candNorm
            val baseDate = LocalDate.parse(baseNorm)
            val candDate = LocalDate.parse(candNorm)
            return if (candDate.isAfter(baseDate)) candNorm else baseNorm
        }

        fun parseHttpLastModifiedToIso(header: String?): String? {
            if (header.isNullOrBlank()) return null
            return try {
                val zdt = ZonedDateTime.parse(header.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
                Instant.from(zdt).atZone(ZoneOffset.UTC).toLocalDate().toString()
            } catch (_: Exception) {
                null
            }
        }

        private fun fetchMmgisHttps(
            url: String,
            etag: String?,
            lastModified: String?,
        ): RoverFetchResult {
            if (!url.startsWith("https://")) {
                return RoverFetchResult(waypoint = null, errorReason = "non-https URL rejected")
            }
            var conn: HttpsURLConnection? = null
            return try {
                conn = (URL(url).openConnection() as HttpsURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "Earth3DWallpaper/1.0 (Android)")
                    if (!etag.isNullOrBlank()) setRequestProperty("If-None-Match", etag)
                    if (!lastModified.isNullOrBlank()) setRequestProperty("If-Modified-Since", lastModified)
                }
                when (val code = conn.responseCode) {
                    HttpsURLConnection.HTTP_NOT_MODIFIED -> RoverFetchResult(
                        waypoint = null,
                        etag = conn.getHeaderField("ETag"),
                        lastModifiedHeader = conn.getHeaderField("Last-Modified"),
                        notModified304 = true,
                    )
                    HttpsURLConnection.HTTP_OK -> {
                        val contentLength = conn.contentLengthLong
                        if (contentLength > MAX_RESPONSE_BYTES) {
                            return RoverFetchResult(waypoint = null, errorReason = "response too large")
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
                                    return RoverFetchResult(
                                        waypoint = null,
                                        errorReason = "response exceeded 512KB",
                                    )
                                }
                                out.write(buf, 0, read)
                            }
                            out.toByteArray()
                        }
                        val json = bytes.toString(Charsets.UTF_8)
                        val wp = RoverCatalogLoader.parseLatestMmgisFeature(json)
                        RoverFetchResult(
                            waypoint = wp,
                            etag = conn.getHeaderField("ETag"),
                            lastModifiedHeader = conn.getHeaderField("Last-Modified"),
                            errorReason = if (wp == null) "no waypoint in GeoJSON" else null,
                        )
                    }
                    else -> RoverFetchResult(waypoint = null, errorReason = "HTTP $code")
                }
            } catch (e: Exception) {
                RoverFetchResult(waypoint = null, errorReason = e.javaClass.simpleName)
            } finally {
                conn?.disconnect()
            }
        }

        @Volatile
        private var instance: RoverSyncCoordinator? = null

        fun getInstance(context: Context): RoverSyncCoordinator =
            instance ?: synchronized(this) {
                instance ?: RoverSyncCoordinator(
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
                    baseRovers = RoverCatalogLoader.loadFromAssets(context.applicationContext),
                    cacheFile = File(context.applicationContext.filesDir, CACHE_FILE_NAME),
                ).also { instance = it }
            }
    }
}
