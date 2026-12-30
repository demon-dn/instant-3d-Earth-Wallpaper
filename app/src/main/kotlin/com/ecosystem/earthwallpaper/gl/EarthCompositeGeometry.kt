package com.ecosystem.earthwallpaper.gl

import com.ecosystem.earthwallpaper.model.CameraParallaxState
import com.ecosystem.earthwallpaper.model.CelestialFrameState
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.CameraAnchor
import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.SyncMode
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.tan

/**
 * Pure (GL-free, JVM-testable) geometry of the Rev 0002 Earth composite: scale-driven camera
 * distance, asymmetric frustum shift for the Earth position, exponential pose damping, exact
 * viewport-corner coverage test and the 1.00x / 0.28x dual parallax.
 */
object EarthCompositeGeometry {

    const val EARTH_BASE_CAMERA_DISTANCE: Float = 3.40f
    const val MIN_CAMERA_DISTANCE: Float = 1.42f
    const val COMPOSITE_MIN_CAMERA_DISTANCE: Float = 5.00f
    const val COMPOSITE_MIN_TELEPHOTO_FOV_DEG: Double = 18.0
    const val MAX_EARTH_MOON_SCALE: Float = WallpaperConfig.MAX_EARTH_MOON_SCALE_PERCENT / 100f
    const val MAX_NDC_CENTER_SHIFT: Float = 0.78f
    const val POSE_SMOOTHING_TAU_SEC: Float = 0.12f
    const val OPAQUE_EARTH_RADIUS: Float = 0.985f
    const val STAR_PARALLAX_FACTOR: Float = 0.28f
    const val CENTER_OFFSET_EPSILON: Float = 0.01f

    private const val MIN_SCALE: Float = WallpaperConfig.MIN_EARTH_SCALE_PERCENT / 100f
    private const val MAX_SCALE: Float = WallpaperConfig.MAX_EARTH_SCALE_PERCENT / 100f
    private const val MAX_DT_SEC: Float = 0.25f

    private const val MAX_BASE_LAT_DEG: Float = 74.0f
    private const val TERMINATOR_LAT_BLEND: Float = 0.65f
    private const val MAX_ORBIT_PITCH_DEG: Float = 25.0f
    private const val MAX_TOTAL_CAMERA_PITCH_DEG: Float = 82.0f
    private const val MAX_ORBIT_YAW_DEG: Float = 45.0f

    data class CompositeCameraOptics(
        val cameraDistance: Float,
        val minAxisFovDeg: Double,
    )

    /** `d(s) = max(1.42, dBase / (s * safeZoom * lockScale))`; `s = 1.0` reproduces Phase 1 exactly. */
    fun computeCameraDistance(
        scale: Float,
        safeZoom: Float,
        lockScale: Float,
        baseDistance: Float = EARTH_BASE_CAMERA_DISTANCE,
    ): Float {
        val s = sanitizeScale(scale)
        val zoom = if (safeZoom.isFinite() && safeZoom > 0.1f) safeZoom else 1.0f
        val lock = if (lockScale.isFinite() && lockScale > 0f) lockScale else 1.0f
        return max(MIN_CAMERA_DISTANCE, baseDistance / (s * zoom * lock))
    }

    /**
     * Mode 3 (`EARTH_MOON_SPACE`) camera distance + smooth optical telephoto (`46 deg -> 18 deg`)
     * once the target distance drops below [COMPOSITE_MIN_CAMERA_DISTANCE] (`5.00 R`), keeping near
     * Moon transits (`<= 2.811 R`) safely ahead of `NEAR_PLANE` and unclipped inside the frame.
     */
    fun computeCompositeOptics(
        scale: Float,
        safeZoom: Float,
        lockScale: Float,
        baseDistance: Float,
        baseFovDeg: Double,
    ): CompositeCameraOptics {
        val s = sanitizeScale(scale, MAX_EARTH_MOON_SCALE)
        val zoom = if (safeZoom.isFinite() && safeZoom > 0.1f) safeZoom else 1.0f
        val lock = if (lockScale.isFinite() && lockScale > 0f) lockScale else 1.0f
        val safeBaseDist = if (baseDistance.isFinite() && baseDistance > 0f) {
            baseDistance
        } else {
            COMPOSITE_MIN_CAMERA_DISTANCE
        }
        val safeBaseFov = if (baseFovDeg.isFinite() && baseFovDeg > COMPOSITE_MIN_TELEPHOTO_FOV_DEG) {
            baseFovDeg
        } else {
            46.0
        }
        val rawD = safeBaseDist / (s * zoom * lock)
        if (rawD >= COMPOSITE_MIN_CAMERA_DISTANCE) {
            return CompositeCameraOptics(
                cameraDistance = rawD,
                minAxisFovDeg = safeBaseFov,
            )
        }
        val tanHalf = tan(Math.toRadians(safeBaseFov * 0.5)) *
            (rawD.toDouble() / COMPOSITE_MIN_CAMERA_DISTANCE.toDouble())
        val fovDeg = (2.0 * Math.toDegrees(atan(tanHalf)))
            .coerceIn(COMPOSITE_MIN_TELEPHOTO_FOV_DEG, safeBaseFov)
        return CompositeCameraOptics(
            cameraDistance = COMPOSITE_MIN_CAMERA_DISTANCE,
            minAxisFovDeg = fovDeg,
        )
    }

    /** Scales world-space `lockOffsetY` so its NDC shift `offset / (d * tan(fov/2))` stays invariant. */
    fun scaleLockOffsetForOptics(
        baseLockOffsetY: Float,
        optics: CompositeCameraOptics,
        baseDistance: Float,
        baseFovDeg: Double,
    ): Float {
        if (!baseLockOffsetY.isFinite() || baseLockOffsetY == 0f) return 0f
        val safeBaseDist = if (baseDistance.isFinite() && baseDistance > 0f) {
            baseDistance
        } else {
            COMPOSITE_MIN_CAMERA_DISTANCE
        }
        val baseTan = tan(Math.toRadians(baseFovDeg * 0.5))
        if (!baseTan.isFinite() || baseTan <= 1e-6) return baseLockOffsetY
        val fovScale = tan(Math.toRadians(optics.minAxisFovDeg * 0.5)) / baseTan
        return (baseLockOffsetY * (optics.cameraDistance / safeBaseDist) * fovScale).toFloat()
    }

    /** NDC position of the Earth center for a normalized `[-1, +1]` offset. */
    fun offsetToNdcShift(offset: Float): Float = sanitizeOffset(offset) * MAX_NDC_CENTER_SHIFT

    /**
     * Copies [baseProjection] into [outProjection] and shifts its principal point so the world origin
     * lands at NDC `(shiftNdcX, shiftNdcY)`. With `clip.x = m0 * x + m8 * z` and `w = -z`, the origin
     * maps to `ndc.x = -m8`, hence `m8 = -shiftNdcX` (`m9` likewise). The camera stays on the normal,
     * so the Earth silhouette and Rayleigh halo remain circular.
     */
    fun applyFrustumShift(
        baseProjection: FloatArray,
        outProjection: FloatArray,
        shiftNdcX: Float,
        shiftNdcY: Float,
    ) {
        System.arraycopy(baseProjection, 0, outProjection, 0, 16)
        outProjection[8] = baseProjection[8] - shiftNdcX
        outProjection[9] = baseProjection[9] - shiftNdcY
    }

    /**
     * Exact ray-sphere coverage of the 4 NDC corners for a camera at `(0, 0, d)` looking at the
     * origin. [shiftNdcX]/[shiftNdcY] are the NDC position of the Earth center (see [applyFrustumShift]).
     */
    fun doesEarthCoverAllViewportCorners(
        cameraDistance: Float,
        tanHalfFovY: Float,
        aspect: Float,
        shiftNdcX: Float,
        shiftNdcY: Float,
        opaqueRadius: Float = OPAQUE_EARTH_RADIUS,
    ): Boolean = doesSphereCoverAllViewportCorners(
        centerX = 0f,
        centerY = 0f,
        centerZ = -cameraDistance,
        invProjX = tanHalfFovY * aspect,
        invProjY = tanHalfFovY,
        shiftNdcX = shiftNdcX,
        shiftNdcY = shiftNdcY,
        radius = opaqueRadius,
    )

    /**
     * Same test for a sphere centered at view-space `(centerX, centerY, centerZ)` (camera at origin,
     * looking down `-Z`). [invProjX] = `tanHalfFovY * aspect` = `1 / P[0]`, [invProjY] = `1 / P[5]`.
     * No `sqrt`/`asin`: the ray `t * r` hits the sphere iff `(r.c)^2 - |r|^2 (|c|^2 - R^2) >= 0`, `r.c > 0`.
     */
    fun doesSphereCoverAllViewportCorners(
        centerX: Float,
        centerY: Float,
        centerZ: Float,
        invProjX: Float,
        invProjY: Float,
        shiftNdcX: Float,
        shiftNdcY: Float,
        radius: Float = OPAQUE_EARTH_RADIUS,
    ): Boolean {
        if (!centerX.isFinite() || !centerY.isFinite() || !centerZ.isFinite()) return false
        val c2MinusR2 = centerX * centerX + centerY * centerY + centerZ * centerZ - radius * radius
        if (c2MinusR2 <= 0f) return true // camera inside the opaque sphere
        for (corner in 0 until 4) {
            val nx = if (corner and 1 == 0) -1f else 1f
            val ny = if (corner and 2 == 0) -1f else 1f
            val rx = (nx - shiftNdcX) * invProjX
            val ry = (ny - shiftNdcY) * invProjY
            val rz = -1f
            val rDotC = rx * centerX + ry * centerY + rz * centerZ
            if (rDotC <= 0f) return false
            val discriminant = rDotC * rDotC - (rx * rx + ry * ry + rz * rz) * c2MinusR2
            if (discriminant < 0f) return false
        }
        return true
    }

    /** Star backdrop rule for Mode 1 (`EARTH`); `100 % + center + OFF` keeps pure `#000000` OLED. */
    fun shouldRenderSkyBackground(
        cloudMode: CloudMode,
        effectiveScalePercent: Float,
        offsetX: Float,
        offsetY: Float,
        coversAllCorners: Boolean,
    ): Boolean = when {
        coversAllCorners -> false
        cloudMode != CloudMode.OFF -> true
        else -> effectiveScalePercent < 100f ||
            abs(offsetX) >= CENTER_OFFSET_EPSILON ||
            abs(offsetY) >= CENTER_OFFSET_EPSILON
    }

    /** Camera pitch: observer latitude anchor + parallax pitch delta scaled by [factor] (`1.00x` Earth). */
    fun computeObserverCameraPitchDeg(frame: WallpaperFrameContext, factor: Float = 1.0f): Float {
        val rawObserverLat = frame.config.customLatitudeDeg ?: frame.celestial.observer.latDeg
        val baseLatDeg = sanitizeFinite(rawObserverLat, CelestialFrameState.DEFAULT_OBSERVER_LAT_DEG)
            .coerceIn(-MAX_BASE_LAT_DEG, MAX_BASE_LAT_DEG)

        val anchorLatDeg = if (
            frame.config.syncMode == SyncMode.REAL_TIME_UTC &&
            frame.config.cameraAnchor == CameraAnchor.TERMINATOR_VIEW
        ) {
            baseLatDeg * TERMINATOR_LAT_BLEND
        } else {
            baseLatDeg
        }

        val pitchOffset = sanitizeFinite(frame.parallax.pitchDeg, 0f)
            .coerceIn(-MAX_ORBIT_PITCH_DEG, MAX_ORBIT_PITCH_DEG)

        return (anchorLatDeg + pitchOffset * factor)
            .coerceIn(-MAX_TOTAL_CAMERA_PITCH_DEG, MAX_TOTAL_CAMERA_PITCH_DEG)
    }

    /** Camera orbit longitude (tilt roll + launcher swipe) scaled by [factor]. */
    fun computeCameraOrbitLonDeg(parallax: CameraParallaxState, factor: Float = 1.0f): Float =
        (sanitizeFinite(parallax.rollDeg, 0f) + sanitizeFinite(parallax.swipeOffsetLonDeg, 0f))
            .coerceIn(-MAX_ORBIT_YAW_DEG, MAX_ORBIT_YAW_DEG) * factor

    fun computeSkyPitchDeg(frame: WallpaperFrameContext, factor: Float = STAR_PARALLAX_FACTOR): Float =
        computeObserverCameraPitchDeg(frame, factor)

    fun computeSkyOrbitLonDeg(parallax: CameraParallaxState, factor: Float = STAR_PARALLAX_FACTOR): Float =
        computeCameraOrbitLonDeg(parallax, factor)

    internal fun sanitizeScale(scale: Float, maxScale: Float = MAX_SCALE): Float =
        if (scale.isFinite()) scale.coerceIn(MIN_SCALE, maxScale) else 1.0f

    internal fun sanitizeOffset(offset: Float): Float =
        if (offset.isFinite()) offset.coerceIn(-1f, 1f) else 0f

    private fun sanitizeFinite(value: Float, default: Float): Float = if (value.isFinite()) value else default

    /**
     * Exponentially damped Earth pose (scale + offset). First update snaps to the target; then
     * `alpha = 1 - exp(-dt / 0.12)`. Values within [SNAP_EPSILON] snap so predicates settle exactly.
     */
    class SmoothedPoseState(
        private val maxScale: Float = MAX_SCALE,
    ) {
        var currentScale: Float = 1.0f
            private set
        var currentOffsetX: Float = 0.0f
            private set
        var currentOffsetY: Float = 0.0f
            private set
        var initialized: Boolean = false
            private set

        fun update(targetScale: Float, targetOffsetX: Float, targetOffsetY: Float, dtSec: Float) {
            val s = sanitizeScale(targetScale, maxScale)
            val x = sanitizeOffset(targetOffsetX)
            val y = sanitizeOffset(targetOffsetY)
            if (!initialized) {
                currentScale = s
                currentOffsetX = x
                currentOffsetY = y
                initialized = true
                return
            }
            val safeDt = if (dtSec.isFinite()) dtSec.coerceIn(0f, MAX_DT_SEC) else 0f
            val alpha = 1f - exp(-safeDt / POSE_SMOOTHING_TAU_SEC)
            currentScale = approach(currentScale, s, alpha)
            currentOffsetX = approach(currentOffsetX, x, alpha)
            currentOffsetY = approach(currentOffsetY, y, alpha)
        }

        fun reset() {
            initialized = false
        }

        private fun approach(current: Float, target: Float, alpha: Float): Float {
            val next = current + (target - current) * alpha
            return if (abs(target - next) < SNAP_EPSILON) target else next
        }

        companion object {
            const val SNAP_EPSILON: Float = 1e-3f
        }
    }
}
