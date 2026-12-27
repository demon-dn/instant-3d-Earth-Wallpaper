package com.ecosystem.earthwallpaper.astronomy

import com.ecosystem.earthwallpaper.model.ObserverGeoCoord
import com.ecosystem.earthwallpaper.settings.WallpaperConfig

/**
 * Pure JVM zero-permission observer coordinate estimator mapping Russian and major global IANA
 * timezones to realistic `(latDeg, lonDeg)` coordinates when explicit user overrides are absent.
 */
object ObserverLocationEstimator {

    private data class CityCoord(val latDeg: Float, val lonDeg: Float)

    private val TIMEZONE_COORDS: Map<String, CityCoord> = mapOf(
        // Russian Federation (all 11 zones + aliases)
        "Europe/Kaliningrad" to CityCoord(54.71f, 20.51f),
        "Europe/Moscow" to CityCoord(55.76f, 37.62f),
        "W-SU" to CityCoord(55.76f, 37.62f),
        "Europe/Kirov" to CityCoord(58.60f, 49.66f),
        "Europe/Volgograd" to CityCoord(48.70f, 44.51f),
        "Europe/Simferopol" to CityCoord(44.95f, 34.10f),
        "Europe/Samara" to CityCoord(53.20f, 50.15f),
        "Europe/Saratov" to CityCoord(51.53f, 46.03f),
        "Europe/Astrakhan" to CityCoord(46.35f, 48.04f),
        "Europe/Ulyanovsk" to CityCoord(54.31f, 48.40f),
        "Asia/Yekaterinburg" to CityCoord(56.84f, 60.60f),
        "Asia/Omsk" to CityCoord(54.99f, 73.37f),
        "Asia/Novosibirsk" to CityCoord(55.01f, 82.93f),
        "Asia/Barnaul" to CityCoord(53.35f, 83.78f),
        "Asia/Tomsk" to CityCoord(56.50f, 84.97f),
        "Asia/Novokuznetsk" to CityCoord(53.76f, 87.11f),
        "Asia/Krasnoyarsk" to CityCoord(56.01f, 92.87f),
        "Asia/Irkutsk" to CityCoord(52.29f, 104.30f),
        "Asia/Chita" to CityCoord(52.03f, 113.50f),
        "Asia/Yakutsk" to CityCoord(62.03f, 129.73f),
        "Asia/Khandyga" to CityCoord(62.66f, 135.55f),
        "Asia/Vladivostok" to CityCoord(43.12f, 131.89f),
        "Asia/Ust-Nera" to CityCoord(64.57f, 143.23f),
        "Asia/Magadan" to CityCoord(59.56f, 150.80f),
        "Asia/Sakhalin" to CityCoord(46.96f, 142.73f),
        "Asia/Srednekolymsk" to CityCoord(67.45f, 153.70f),
        "Asia/Kamchatka" to CityCoord(53.04f, 158.65f),
        "Asia/Anadyr" to CityCoord(64.73f, 177.51f),

        // Major global timezones
        "Europe/London" to CityCoord(51.51f, -0.13f),
        "Europe/Dublin" to CityCoord(53.35f, -6.26f),
        "Europe/Lisbon" to CityCoord(38.72f, -9.14f),
        "Europe/Paris" to CityCoord(48.86f, 2.35f),
        "Europe/Berlin" to CityCoord(52.52f, 13.40f),
        "Europe/Rome" to CityCoord(41.90f, 12.50f),
        "Europe/Madrid" to CityCoord(40.42f, -3.70f),
        "Europe/Warsaw" to CityCoord(52.23f, 21.01f),
        "Europe/Kyiv" to CityCoord(50.45f, 30.52f),
        "Europe/Kiev" to CityCoord(50.45f, 30.52f),
        "Europe/Minsk" to CityCoord(53.90f, 27.56f),
        "Europe/Istanbul" to CityCoord(41.01f, 28.98f),
        "Europe/Athens" to CityCoord(37.98f, 23.73f),
        "Europe/Helsinki" to CityCoord(60.17f, 24.94f),
        "Asia/Almaty" to CityCoord(43.24f, 76.89f),
        "Asia/Tashkent" to CityCoord(41.30f, 69.24f),
        "Asia/Dubai" to CityCoord(25.20f, 55.27f),
        "Asia/Tbilisi" to CityCoord(41.72f, 44.78f),
        "Asia/Yerevan" to CityCoord(40.18f, 44.51f),
        "Asia/Baku" to CityCoord(40.41f, 49.87f),
        "Asia/Kolkata" to CityCoord(28.61f, 77.21f),
        "Asia/Bangkok" to CityCoord(13.76f, 100.50f),
        "Asia/Singapore" to CityCoord(1.35f, 103.82f),
        "Asia/Shanghai" to CityCoord(31.23f, 121.47f),
        "Asia/Tokyo" to CityCoord(35.68f, 139.69f),
        "Asia/Seoul" to CityCoord(37.57f, 126.98f),
        "Australia/Sydney" to CityCoord(-33.87f, 151.21f),
        "Pacific/Auckland" to CityCoord(-36.85f, 174.76f),
        "America/New_York" to CityCoord(40.71f, -74.01f),
        "America/Chicago" to CityCoord(41.88f, -87.63f),
        "America/Denver" to CityCoord(39.74f, -104.99f),
        "America/Los_Angeles" to CityCoord(34.05f, -118.24f),
        "America/Toronto" to CityCoord(43.65f, -79.38f),
        "America/Sao_Paulo" to CityCoord(-23.55f, -46.63f),
        "America/Argentina/Buenos_Aires" to CityCoord(-34.60f, -58.38f),
        "Africa/Cairo" to CityCoord(30.04f, 31.24f),
        "Africa/Johannesburg" to CityCoord(-26.20f, 28.05f),
    )

    fun resolveObserver(
        config: WallpaperConfig,
        timeZoneId: String,
        timeZoneOffsetMillis: Int,
    ): ObserverGeoCoord {
        val safe = config.sanitized()
        val estimated = estimateFromTimezone(timeZoneId, timeZoneOffsetMillis)
        val latDeg = (safe.customLatitudeDeg ?: estimated.latDeg)
            .coerceIn(WallpaperConfig.MIN_LATITUDE_DEG, WallpaperConfig.MAX_LATITUDE_DEG)
        val lonDeg = (safe.customLongitudeDeg ?: estimated.lonDeg)
            .coerceIn(WallpaperConfig.MIN_LONGITUDE_DEG, WallpaperConfig.MAX_LONGITUDE_DEG)
        val isCustom = safe.customLatitudeDeg != null || safe.customLongitudeDeg != null
        return ObserverGeoCoord(
            latDeg = latDeg,
            lonDeg = lonDeg,
            isCustom = isCustom,
        )
    }

    fun estimateFromTimezone(timeZoneId: String, timeZoneOffsetMillis: Int): ObserverGeoCoord {
        val known = TIMEZONE_COORDS[timeZoneId]
        if (known != null) {
            return ObserverGeoCoord(
                latDeg = known.latDeg,
                lonDeg = known.lonDeg,
                isCustom = false,
            )
        }
        val tzOffsetHours = timeZoneOffsetMillis / 3_600_000.0
        val fallbackLon = (tzOffsetHours * 15.0)
            .toFloat()
            .coerceIn(WallpaperConfig.MIN_LONGITUDE_DEG, WallpaperConfig.MAX_LONGITUDE_DEG)
        return ObserverGeoCoord(
            latDeg = FALLBACK_LATITUDE_DEG,
            lonDeg = fallbackLon,
            isCustom = false,
        )
    }

    private const val FALLBACK_LATITUDE_DEG: Float = 45.0f
}
