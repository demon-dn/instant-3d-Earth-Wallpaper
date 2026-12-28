package com.ecosystem.earthwallpaper.gl

import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import kotlin.math.cos
import kotlin.math.sin

/**
 * Areocentric state of a Martian natural satellite (Phobos or Deimos) in Mars-centered equatorial
 * coordinates expressed in units of Mars mean radius (`R_Mars = 3389.5 km`).
 */
data class MarsMoonState(
    val id: String,
    val nameRu: String,
    val nameEn: String,
    val posMarsRadiiX: Float,
    val posMarsRadiiY: Float,
    val posMarsRadiiZ: Float,
    val meanRadiusMarsRadii: Float,
    val orbitSemiMajorMarsRadii: Float,
    val orbitInclinationRad: Float,
    val orbitNodeRad: Float,
    val spinAngleRad: Float,
)

/**
 * Instantaneous Mars solar illumination, axial rotation, and satellite ephemeris for Mode 4 (`MARS`).
 */
data class MarsCelestialState(
    val sunDirX: Float,
    val sunDirY: Float,
    val sunDirZ: Float,
    val marsRotationRad: Float,
    val subsolarLonEastDeg: Float,
    val subsolarLatDeg: Float,
    val phobos: MarsMoonState,
    val deimos: MarsMoonState,
) {
    companion object {
        val DEFAULT: MarsCelestialState = MarsCelestialState(
            sunDirX = 0.85f,
            sunDirY = 0.25f,
            sunDirZ = 0.46f,
            marsRotationRad = 0f,
            subsolarLonEastDeg = 0f,
            subsolarLatDeg = 0f,
            phobos = MarsMoonState(
                id = "phobos",
                nameRu = "Фобос",
                nameEn = "Phobos",
                posMarsRadiiX = 2.760f,
                posMarsRadiiY = 0f,
                posMarsRadiiZ = 0f,
                meanRadiusMarsRadii = 0.00332f,
                orbitSemiMajorMarsRadii = 2.760f,
                orbitInclinationRad = 0.01908f,
                orbitNodeRad = 0f,
                spinAngleRad = 0f,
            ),
            deimos = MarsMoonState(
                id = "deimos",
                nameRu = "Деймос",
                nameEn = "Deimos",
                posMarsRadiiX = -6.909f,
                posMarsRadiiY = 0f,
                posMarsRadiiZ = 0f,
                meanRadiusMarsRadii = 0.00183f,
                orbitSemiMajorMarsRadii = 6.909f,
                orbitInclinationRad = 0.01623f,
                orbitNodeRad = 0f,
                spinAngleRad = 0f,
            ),
        )
    }
}

data class GlMarsTextureBundle(
    val albedoTexId: Int,
    val normDispTexId: Int,
    val loadedMipSkip: Int,
)

/**
 * Pure coordinate conversion helpers matching `SphereMesh` UV seam alignment
 * (Airy-0 prime meridian `0° E` at `u = 0.5`, signed range `[-180°, +180°]`).
 */
object MarsCoordinates {
    fun wrapSigned180(lonDeg: Float): Float {
        if (!lonDeg.isFinite()) return 0f
        var wrapped = ((lonDeg + 180f) % 360f)
        if (wrapped < 0f) wrapped += 360f
        return wrapped - 180f
    }

    fun planetocentricToUnitSphere(
        latDeg: Float,
        lonEastDeg: Float,
        out: FloatArray = FloatArray(3),
    ): FloatArray {
        val lambda = Math.toRadians(wrapSigned180(lonEastDeg).toDouble())
        val lat = Math.toRadians(latDeg.coerceIn(-90f, 90f).toDouble())
        val cosLat = cos(lat)
        out[0] = (cosLat * sin(lambda)).toFloat()
        out[1] = sin(lat).toFloat()
        out[2] = (cosLat * cos(lambda)).toFloat()
        return out
    }
}

/**
 * Overlay pass drawn in Mars model space after the Mars globe (e.g. rover markers and labels).
 */
interface MarsOverlayLayer {
    fun onSurfaceChanged(width: Int, height: Int) {}
    fun drawOnMars(
        frame: WallpaperFrameContext,
        modelMatrix: FloatArray,
        viewMatrix: FloatArray,
        projMatrix: FloatArray,
        viewProjMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        marsCenterX: Float = 0f,
        marsCenterY: Float = 0f,
        marsCenterZ: Float = 0f,
    )
    fun release(contextLost: Boolean)
}
