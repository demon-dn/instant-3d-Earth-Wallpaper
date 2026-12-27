package com.ecosystem.earthwallpaper.clouds

import com.ecosystem.earthwallpaper.settings.ProCloudSource
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** Fallback source: keyless NASA GIBS WMS 1.3.0 MODIS Terra cloud fraction (PNG with transparent gaps). */
class NasaGibsCloudDataSource(
    private val wallClockMs: () -> Long = System::currentTimeMillis,
) : CloudDataSource {
    override val sourceId: ProCloudSource = ProCloudSource.NASA_GIBS
    override val endpointHost: String = "https://gibs.earthdata.nasa.gov"

    override suspend fun fetchGlobalClouds(
        resolution: CloudRasterResolution,
        etag: String?,
        lastModified: String?,
    ): CloudFetchResult = httpsFetch(buildUrl(resolution), etag, lastModified)

    internal fun buildUrl(resolution: CloudRasterResolution): String {
        // Terra swath for "today" is incomplete; use the previous, complete UTC day.
        val isoDateUtc = Instant.ofEpochMilli(wallClockMs()).minus(Duration.ofHours(18))
            .atZone(ZoneOffset.UTC).toLocalDate().toString()
        return "$endpointHost/wms/epsg4326/best/wms.cgi?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap" +
            "&LAYERS=MODIS_Terra_Cloud_Fraction_Day&STYLES=&CRS=EPSG:4326&BBOX=-90,-180,90,180" +
            "&WIDTH=${resolution.width}&HEIGHT=${resolution.height}&FORMAT=image/png&TRANSPARENT=TRUE" +
            "&TIME=$isoDateUtc"
    }
}
