package com.ecosystem.earthwallpaper.satellites

import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Tracked Earth-orbit space stations (Rev 2000). */
enum class StationId(val noradId: Int, val canonicalCode: String) {
    ISS(noradId = 25544, canonicalCode = "iss"),
    TIANGONG(noradId = 48274, canonicalCode = "tiangong"),
}

/** Where a [StationTleSet] came from. */
enum class TleDataOrigin {
    NETWORK_CACHE,
    BUNDLED_ASSET,
}

/** One parsed two-line element set. [epochUtcMillis] is the TLE epoch in UTC epoch milliseconds. */
data class TleRecord(
    val stationId: StationId,
    val name: String,
    val noradId: Int,
    val line1: String,
    val line2: String,
    val epochUtcMillis: Long,
)

data class StationTleSet(
    val iss: TleRecord?,
    val tiangong: TleRecord?,
    val sourceTag: TleDataOrigin,
    val fetchedAtUtcMillis: Long,
) {
    val isEmpty: Boolean get() = iss == null && tiangong == null

    /** Newest epoch among present records, or `0L` when [isEmpty]. */
    val latestEpochUtcMillis: Long
        get() = maxOf(iss?.epochUtcMillis ?: 0L, tiangong?.epochUtcMillis ?: 0L)
}

/** User-visible TLE synchronization state. */
sealed interface TleSyncStatus {
    /** Online sync disabled; bundled `assets/tle/stations_fallback.tle` in use. */
    data class BundledOffline(val tleEpochMillis: Long, val isStaleOver7Days: Boolean) : TleSyncStatus

    data object Syncing : TleSyncStatus

    data class Cached(
        val updatedAtMillis: Long,
        val tleEpochMillis: Long,
        val isStaleOver7Days: Boolean,
    ) : TleSyncStatus

    /** Online sync enabled but failed or offline; bundled TLE in use. */
    data class FallbackBundled(
        val tleEpochMillis: Long,
        val isStaleOver7Days: Boolean,
        val networkErrorHint: Boolean,
    ) : TleSyncStatus

    data object Unavailable : TleSyncStatus
}

/**
 * Station state in the local Earth frame (`R_earth = 1.0f`), ready for rendering.
 * [sunlitFactor]: `1.0f` in sunlight, `0.0f` in full Earth shadow, smooth penumbra between.
 */
data class StationOrbitalPose(
    val stationId: StationId,
    val localPosX: Float,
    val localPosY: Float,
    val localPosZ: Float,
    val localVelDirX: Float,
    val localVelDirY: Float,
    val localVelDirZ: Float,
    val latDeg: Float,
    val lonEastDeg: Float,
    val altKm: Float,
    val sunlitFactor: Float,
)

/** Process-wide TLE provider shared by all wallpaper engines (never holds per-engine time). */
interface OrbitalTleSource {
    val statusFlow: StateFlow<TleSyncStatus>

    fun currentTleSet(): StationTleSet

    fun onConfigUpdated(config: WallpaperConfig)

    fun onEngineVisibilityChanged(engineTag: String, visible: Boolean)

    fun requestManualRefresh()
}

/** Safe stub for previews and tests: empty TLE set, [TleSyncStatus.Unavailable], no network. */
object NoOpOrbitalTleSource : OrbitalTleSource {
    private val status = MutableStateFlow<TleSyncStatus>(TleSyncStatus.Unavailable).asStateFlow()
    private val empty = StationTleSet(null, null, TleDataOrigin.BUNDLED_ASSET, 0L)

    override val statusFlow: StateFlow<TleSyncStatus> get() = status

    override fun currentTleSet(): StationTleSet = empty

    override fun onConfigUpdated(config: WallpaperConfig) = Unit

    override fun onEngineVisibilityChanged(engineTag: String, visible: Boolean) = Unit

    override fun requestManualRefresh() = Unit
}

/** Per-engine propagation session; owns its own continuous time accumulator. */
interface OrbitalEngineSession {
    fun evaluateStationPoses(
        tleSet: StationTleSet,
        showIss: Boolean,
        showTiangong: Boolean,
        realUtcMillis: Long,
        dtSec: Float,
        speedMultiplier: Float,
        sunLocalX: Float,
        sunLocalY: Float,
        sunLocalZ: Float,
    ): List<StationOrbitalPose>

    fun reset()
}

/** Factory for per-engine [OrbitalEngineSession]s (implemented by the SGP4 stage). */
interface OrbitalPropagatorEngine {
    fun createEngineSession(): OrbitalEngineSession
}

object NoOpOrbitalPropagatorEngine : OrbitalPropagatorEngine {
    private object NoOpSession : OrbitalEngineSession {
        override fun evaluateStationPoses(
            tleSet: StationTleSet,
            showIss: Boolean,
            showTiangong: Boolean,
            realUtcMillis: Long,
            dtSec: Float,
            speedMultiplier: Float,
            sunLocalX: Float,
            sunLocalY: Float,
            sunLocalZ: Float,
        ): List<StationOrbitalPose> = emptyList()

        override fun reset() = Unit
    }

    override fun createEngineSession(): OrbitalEngineSession = NoOpSession
}
