package com.ecosystem.earthwallpaper.model

import android.content.Context
import com.ecosystem.earthwallpaper.gl.MarsCelestialState
import com.ecosystem.earthwallpaper.settings.StarCatalogTier
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class SolarState(
    val subsolarLonDeg: Float,
    val declinationDeg: Float,
    val earthYawRad: Float,
    val cloudDriftRad: Float,
    val sunDirX: Float,
    val sunDirY: Float,
    val sunDirZ: Float,
    val utcLabel: String,
)

data class CameraParallaxState(
    val pitchDeg: Float,
    val rollDeg: Float,
    val swipeOffsetLonDeg: Float,
    val zoomFactor: Float,
    val starParallaxX: Float,
    val starParallaxY: Float,
    val skyPitchDeg: Float = 0f,
    val skyYawDeg: Float = 0f,
)

data class GlTextureBundle(
    val dayTexId: Int,
    val nightTexId: Int,
    val cloudsTexId: Int,
    val normSpecTexId: Int,
    val loadedMipSkip: Int,
)

data class SceneFrameState(
    val solar: SolarState,
    val parallax: CameraParallaxState,
)

data class ObserverGeoCoord(
    val latDeg: Float,
    val lonDeg: Float,
    val isCustom: Boolean,
)

/**
 * Bright planet item in J2000 equatorial unit coordinates:
 * `eqX = cos(dec) * sin(ra)`, `eqY = sin(dec)` (+Y North), `eqZ = cos(dec) * cos(ra)` (+Z Vernal Equinox).
 */
data class PlanetRenderItem(
    val id: String,
    val eqX: Float,
    val eqY: Float,
    val eqZ: Float,
    val vmag: Float,
    val r: Float,
    val g: Float,
    val b: Float,
    val angularDiameterRad: Float = 0.00015f,
    val defaultNameRu: String = id,
    val defaultNameEn: String = id,
    val hasRings: Boolean = false,
)

/**
 * Real-time geocentric lunar state in J2000 equatorial unit coordinates (`eqX`, `eqY`, `eqZ`),
 * distance in Earth radii (`~60.27f` mean), solar phase angle (`0°` Full Moon .. `180°` New Moon),
 * and illuminated fraction (`0.0f..1.0f`).
 */
data class MoonRenderState(
    val eqX: Float,
    val eqY: Float,
    val eqZ: Float,
    val distanceEarthRadii: Float,
    val phaseAngleDeg: Float,
    val illuminatedFraction: Float,
)

/**
 * Real-time astronomical celestial state for Modes 2 (`STARRY_SKY`) and 3 (`EARTH_MOON_SPACE`).
 *
 * [eqToHorizontalMatrix] is a column-major 4x4 OpenGL matrix transforming J2000 equatorial
 * directions into the observer's right-handed horizontal frame (`+X = East`, `+Y = Zenith`,
 * `+Z = South`, `-Z = North`).
 */
data class CelestialFrameState(
    val observer: ObserverGeoCoord,
    val gmstRad: Float,
    val lmstRad: Float,
    val eqToHorizontalMatrix: FloatArray,
    val moon: MoonRenderState,
    val planets: List<PlanetRenderItem>,
    val areocentricPlanets: List<PlanetRenderItem> = emptyList(),
    val marsState: MarsCelestialState = MarsCelestialState.DEFAULT,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CelestialFrameState) return false
        return observer == other.observer &&
            gmstRad == other.gmstRad &&
            lmstRad == other.lmstRad &&
            eqToHorizontalMatrix.contentEquals(other.eqToHorizontalMatrix) &&
            moon == other.moon &&
            planets == other.planets &&
            areocentricPlanets == other.areocentricPlanets &&
            marsState == other.marsState
    }

    override fun hashCode(): Int {
        var result = observer.hashCode()
        result = 31 * result + gmstRad.hashCode()
        result = 31 * result + lmstRad.hashCode()
        result = 31 * result + eqToHorizontalMatrix.contentHashCode()
        result = 31 * result + moon.hashCode()
        result = 31 * result + planets.hashCode()
        result = 31 * result + areocentricPlanets.hashCode()
        result = 31 * result + marsState.hashCode()
        return result
    }

    companion object {
        const val DEFAULT_OBSERVER_LAT_DEG: Float = 55.7558f
        const val DEFAULT_OBSERVER_LON_DEG: Float = 37.6173f
        const val MEAN_MOON_DISTANCE_EARTH_RADII: Float = 60.27f

        val EMPTY: CelestialFrameState = CelestialFrameState(
            observer = ObserverGeoCoord(
                latDeg = DEFAULT_OBSERVER_LAT_DEG,
                lonDeg = DEFAULT_OBSERVER_LON_DEG,
                isCustom = false,
            ),
            gmstRad = 0f,
            lmstRad = 0f,
            eqToHorizontalMatrix = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 0f, 0f, 1f,
            ),
            moon = MoonRenderState(
                eqX = 0f,
                eqY = 0f,
                eqZ = 1f,
                distanceEarthRadii = MEAN_MOON_DISTANCE_EARTH_RADII,
                phaseAngleDeg = 90f,
                illuminatedFraction = 0.5f,
            ),
            planets = emptyList(),
        )
    }
}

/**
 * Curated Deep Sky Object definition for the «Wow-Layer» (`M31`, `M42`, `M45`, `LMC`, `SMC`, etc.).
 */
data class DeepSkyObjectDef(
    val id: String,
    val raHours: Float,
    val decDeg: Float,
    val eqX: Float,
    val eqY: Float,
    val eqZ: Float,
    val baseAngularRadiusRad: Float,
    val kind: Int,
    val r: Float,
    val g: Float,
    val b: Float,
    val defaultNameRu: String,
    val defaultNameEn: String,
) {
    companion object {
        const val KIND_GALAXY: Int = 0
        const val KIND_NEBULA: Int = 1
        const val KIND_CLUSTER: Int = 2
    }
}

/**
 * Packed star catalog VBO buffer: [starCount] interleaved records of 5 little-endian `float32`
 * values `(eqX, eqY, eqZ, vmag, bvIndex)` (`20` bytes per star, `STR1` binary layout).
 */
data class StarCatalogData(
    val tier: StarCatalogTier,
    val starCount: Int,
    val vertexFloatBuffer: ByteBuffer,
) {
    companion object {
        const val FLOATS_PER_STAR: Int = 5
        const val BYTES_PER_STAR: Int = FLOATS_PER_STAR * Float.SIZE_BYTES
    }
}

interface StarCatalogProvider {
    fun loadCatalog(context: Context, tier: StarCatalogTier): StarCatalogData
    fun deepSkyObjects(): List<DeepSkyObjectDef>
}

object EmptyStarCatalogProvider : StarCatalogProvider {
    private val emptyBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN).asReadOnlyBuffer()

    override fun loadCatalog(context: Context, tier: StarCatalogTier): StarCatalogData =
        StarCatalogData(
            tier = tier,
            starCount = 0,
            vertexFloatBuffer = emptyBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN),
        )

    override fun deepSkyObjects(): List<DeepSkyObjectDef> = emptyList()
}

data class WallpaperFrameContext(
    val config: WallpaperConfig,
    val solar: SolarState,
    val parallax: CameraParallaxState,
    val celestial: CelestialFrameState = CelestialFrameState.EMPTY,
    val isLockScreen: Boolean = false,
    val elapsedTimeSec: Float = 0f,
    val isBatterySaver: Boolean = false,
)
