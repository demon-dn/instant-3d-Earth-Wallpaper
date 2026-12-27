package com.ecosystem.earthwallpaper.clouds

import com.ecosystem.earthwallpaper.settings.ProCloudSource
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Satellite cloud raster size. `MED_2048` is the hard upper bound: two cross-fade `GL_R8` slots
 * with mipmaps stay within ~5.6 MB VRAM and `glGenerateMipmap` never stalls the GL thread.
 */
enum class CloudRasterResolution(
    val width: Int,
    val height: Int,
    val matteasonSegment: String,
) {
    LOW_1024(1024, 512, "1024x512"),
    MED_2048(2048, 1024, "2048x1024"),
}

/**
 * Decoded single-channel equirectangular cloud raster ready for `GLES30.GL_R8` upload.
 * [luminanceBuffer] holds exactly `width * height` bytes; [generationId] changes on every new image.
 */
class CloudLuminanceFrame(
    val generationId: Long,
    val width: Int,
    val height: Int,
    val fetchedAtEpochMs: Long,
    val source: ProCloudSource,
    val luminanceBuffer: ByteBuffer,
)

/** Immutable pair of cloud rasters for the GPU cross-fade (`previous -> current`). */
data class CloudTexturePairSnapshot(
    val previous: CloudLuminanceFrame? = null,
    val current: CloudLuminanceFrame? = null,
    val transitionStartRealtimeMs: Long = 0L,
    val transitionDurationMs: Long = 2_400L,
) {
    companion object {
        val EMPTY = CloudTexturePairSnapshot()
    }
}

/** Live, user-visible state of Pro (satellite) clouds, including the exact endpoint contacted. */
sealed interface ProCloudStatus {
    /** Pro clouds are not selected; no network activity. */
    data object Disabled : ProCloudStatus

    /** Pro clouds selected but the user has not granted network consent; zero bytes of traffic. */
    data object AwaitingNetworkConsent : ProCloudStatus

    data class Updating(
        val source: ProCloudSource,
        val endpointUrl: String,
        val timestampEpochMs: Long,
    ) : ProCloudStatus

    data class LiveUpdated(
        val source: ProCloudSource,
        val endpointUrl: String,
        val timestampEpochMs: Long,
        val notModified304: Boolean = false,
    ) : ProCloudStatus

    data class FromCache(
        val source: ProCloudSource,
        val endpointUrl: String,
        val timestampEpochMs: Long,
        val reason: String,
    ) : ProCloudStatus

    /** Both sources failed and the disk cache is empty: the renderer shows procedural clouds. */
    data class FallbackProcedural(
        val reason: String,
        val endpointUrl: String,
        val timestampEpochMs: Long,
    ) : ProCloudStatus
}

sealed interface CloudFetchResult {
    val endpointUrl: String

    class Updated(
        val bytes: ByteArray,
        val contentType: String?,
        val etag: String?,
        val lastModified: String?,
        override val endpointUrl: String,
    ) : CloudFetchResult

    data class NotModified(override val endpointUrl: String) : CloudFetchResult

    data class Failure(val reason: String, override val endpointUrl: String) : CloudFetchResult
}

/** HTTPS-only global cloud raster source. Implementations must never throw; return [CloudFetchResult.Failure]. */
interface CloudDataSource {
    val sourceId: ProCloudSource
    val endpointHost: String

    suspend fun fetchGlobalClouds(
        resolution: CloudRasterResolution,
        etag: String?,
        lastModified: String?,
    ): CloudFetchResult
}

/**
 * Variant B extension point: coarse wind flow field estimated between two rasters for
 * semi-Lagrangian advection. Returns interleaved `(u, v)` per cell in UV units per second,
 * `GRID_WIDTH * GRID_HEIGHT * 2` floats, or `null` when unavailable.
 */
interface CloudFlowFieldProvider {
    fun estimateFlowField(previous: CloudLuminanceFrame, current: CloudLuminanceFrame): FloatArray?

    companion object {
        const val GRID_WIDTH: Int = 64
        const val GRID_HEIGHT: Int = 32
    }
}

object NoOpFlowFieldProvider : CloudFlowFieldProvider {
    override fun estimateFlowField(previous: CloudLuminanceFrame, current: CloudLuminanceFrame): FloatArray? =
        null
}

/**
 * Process-wide Pro cloud state shared by every wallpaper/preview engine.
 * [latestSnapshot] is called from GL threads every frame and must be cheap and non-blocking.
 */
interface CloudStateSource {
    val statusFlow: StateFlow<ProCloudStatus>

    fun latestSnapshot(): CloudTexturePairSnapshot

    /** User-initiated refresh; still a no-op without `proCloudNetworkConsentGranted`. */
    fun refreshNow(force: Boolean = true)

    fun onEngineVisibilityChanged(engineId: String, visible: Boolean)

    fun onConfigUpdated(config: WallpaperConfig)
}

object NoOpCloudStateSource : CloudStateSource {
    override val statusFlow: StateFlow<ProCloudStatus> =
        MutableStateFlow<ProCloudStatus>(ProCloudStatus.Disabled).asStateFlow()

    override fun latestSnapshot(): CloudTexturePairSnapshot = CloudTexturePairSnapshot.EMPTY

    override fun refreshNow(force: Boolean) = Unit

    override fun onEngineVisibilityChanged(engineId: String, visible: Boolean) = Unit

    override fun onConfigUpdated(config: WallpaperConfig) = Unit
}
