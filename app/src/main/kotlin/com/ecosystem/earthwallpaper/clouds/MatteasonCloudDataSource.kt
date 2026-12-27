package com.ecosystem.earthwallpaper.clouds

import com.ecosystem.earthwallpaper.settings.ProCloudSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val CLOUD_CONNECT_TIMEOUT_MS: Int = 10_000
internal const val CLOUD_READ_TIMEOUT_MS: Int = 15_000
internal const val CLOUD_MAX_DOWNLOAD_BYTES: Int = 12 * 1024 * 1024
internal const val CLOUD_USER_AGENT: String = "Earth3DWallpaper/0.3 (Android 16; CC0 EUMETSAT attribution)"

/** Reads at most [max] bytes; throws [IOException] when the stream is larger. */
internal fun InputStream.readCapped(max: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (true) {
        val n = read(buf)
        if (n < 0) break
        if (out.size() + n > max) throw IOException("Response exceeds $max bytes")
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/**
 * Opens [urlString] over HTTPS only and maps the response to [CloudFetchResult].
 * Never throws except [CancellationException].
 */
internal suspend fun httpsFetch(
    urlString: String,
    etag: String?,
    lastModified: String?,
): CloudFetchResult = withContext(Dispatchers.IO) {
    var connection: HttpURLConnection? = null
    try {
        val url = URL(urlString)
        require(url.protocol.equals("https", ignoreCase = true)) { "Only https is allowed" }
        connection = url.openConnection() as HttpsURLConnection
        connection.connectTimeout = CLOUD_CONNECT_TIMEOUT_MS
        connection.readTimeout = CLOUD_READ_TIMEOUT_MS
        connection.setRequestProperty("User-Agent", CLOUD_USER_AGENT)
        if (!etag.isNullOrEmpty()) connection.setRequestProperty("If-None-Match", etag)
        if (!lastModified.isNullOrEmpty()) connection.setRequestProperty("If-Modified-Since", lastModified)
        when (val code = connection.responseCode) {
            HttpURLConnection.HTTP_NOT_MODIFIED -> CloudFetchResult.NotModified(urlString)
            HttpURLConnection.HTTP_OK -> {
                if (connection.contentLengthLong > CLOUD_MAX_DOWNLOAD_BYTES) {
                    CloudFetchResult.Failure("Response too large", urlString)
                } else {
                    val bytes = connection.inputStream.use { it.readCapped(CLOUD_MAX_DOWNLOAD_BYTES) }
                    CloudFetchResult.Updated(
                        bytes = bytes,
                        contentType = connection.contentType,
                        etag = connection.getHeaderField("ETag"),
                        lastModified = connection.getHeaderField("Last-Modified"),
                        endpointUrl = urlString,
                    )
                }
            }
            else -> CloudFetchResult.Failure("HTTP $code", urlString)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        CloudFetchResult.Failure(e.javaClass.simpleName + ": " + (e.message ?: ""), urlString)
    } finally {
        connection?.disconnect()
    }
}

/** Primary source: EUMETSAT-derived CC0 global cloud map. */
class MatteasonCloudDataSource : CloudDataSource {
    override val sourceId: ProCloudSource = ProCloudSource.MATTEASON_EUMETSAT
    override val endpointHost: String = "https://clouds.matteason.co.uk"

    override suspend fun fetchGlobalClouds(
        resolution: CloudRasterResolution,
        etag: String?,
        lastModified: String?,
    ): CloudFetchResult =
        httpsFetch("$endpointHost/images/${resolution.matteasonSegment}/clouds.jpg", etag, lastModified)
}
