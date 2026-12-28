package com.ecosystem.earthwallpaper.rovers

import com.ecosystem.earthwallpaper.gl.MarsCoordinates
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Pure JVM-testable hemisphere occlusion and camera-focus math for Mars rover markers and labels.
 */
object RoverFocusMath {
    /** Radial lift above unit Mars sphere to avoid z-fighting and MOLA displacement clipping. */
    const val SURFACE_NORMAL_OFFSET: Float = 0.0045f

    /** Dot-product cutoff below which a marker lies on Mars' hidden far hemisphere. */
    const val BACK_HEMISPHERE_NDV_CULL: Float = 0.02f

    /** Dot-product where limb fade reaches full opacity. */
    const val LIMB_FADE_END_NDV: Float = 0.15f

    /** Minimum `dot(N, V)` required for a rover caption to become eligible to fade in. */
    const val FOCUS_LABEL_MIN_NDV: Float = 0.05f

    /** Outer focus cone angle in degrees (label alpha = 0). */
    const val FOCUS_OUTER_DEG: Float = 15.0f

    /** Inner focus cone angle in degrees (label alpha = 1). */
    const val FOCUS_INNER_DEG: Float = 8.5f

    /** Exponential smoothing time constant in seconds for caption fade in/out. */
    const val FOCUS_TEMPORAL_TAU_SEC: Float = 0.14f

    data class MarkerEval(
        val visible: Boolean,
        val worldX: Float,
        val worldY: Float,
        val worldZ: Float,
        val ndv: Float,
        val limbFade: Float,
        val focusAngleDeg: Float,
        val targetAlpha: Float,
    )

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge0 == edge1) return if (x < edge0) 0f else 1f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun dampAlpha(
        currentAlpha: Float,
        targetAlpha: Float,
        dtSec: Float,
        tauSec: Float = FOCUS_TEMPORAL_TAU_SEC,
    ): Float {
        if (dtSec <= 0f || !dtSec.isFinite()) return currentAlpha.coerceIn(0f, 1f)
        if (tauSec <= 0f) return targetAlpha.coerceIn(0f, 1f)
        val factor = 1f - exp((-dtSec / tauSec).toDouble()).toFloat()
        return (currentAlpha + (targetAlpha - currentAlpha) * factor).coerceIn(0f, 1f)
    }

    /**
     * Evaluates visibility, world-space position, limb fade, focus angle and target caption alpha
     * for a surface marker at `(latDeg, lonEastDeg)` on a Mars sphere transformed by column-major
     * [modelMatrix].
     */
    fun evaluateMarker(
        latDeg: Float,
        lonEastDeg: Float,
        modelMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        marsCenterX: Float = 0f,
        marsCenterY: Float = 0f,
        marsCenterZ: Float = 0f,
        labelsEnabled: Boolean = true,
        normalOffset: Float = SURFACE_NORMAL_OFFSET,
        scratchLocal: FloatArray = FloatArray(3),
    ): MarkerEval {
        MarsCoordinates.planetocentricToUnitSphere(latDeg, lonEastDeg, scratchLocal)
        val lx = scratchLocal[0]
        val ly = scratchLocal[1]
        val lz = scratchLocal[2]

        val r = 1.0f + normalOffset
        val sx = lx * r
        val sy = ly * r
        val sz = lz * r

        // Column-major 4x4 transform for position
        val wx = modelMatrix[0] * sx + modelMatrix[4] * sy + modelMatrix[8] * sz + modelMatrix[12]
        val wy = modelMatrix[1] * sx + modelMatrix[5] * sy + modelMatrix[9] * sz + modelMatrix[13]
        val wz = modelMatrix[2] * sx + modelMatrix[6] * sy + modelMatrix[10] * sz + modelMatrix[14]

        // Upper-left 3x3 transform for outward surface normal
        var nx = modelMatrix[0] * lx + modelMatrix[4] * ly + modelMatrix[8] * lz
        var ny = modelMatrix[1] * lx + modelMatrix[5] * ly + modelMatrix[9] * lz
        var nz = modelMatrix[2] * lx + modelMatrix[6] * ly + modelMatrix[10] * lz
        val nLen = sqrt(nx * nx + ny * ny + nz * nz)
        if (nLen > 1e-6f) {
            nx /= nLen
            ny /= nLen
            nz /= nLen
        }

        // View vector from surface marker toward camera
        var vx = camX - wx
        var vy = camY - wy
        var vz = camZ - wz
        val vLen = sqrt(vx * vx + vy * vy + vz * vz)
        if (vLen > 1e-6f) {
            vx /= vLen
            vy /= vLen
            vz /= vLen
        }

        val ndv = nx * vx + ny * vy + nz * vz
        if (ndv <= BACK_HEMISPHERE_NDV_CULL) {
            return MarkerEval(
                visible = false,
                worldX = wx,
                worldY = wy,
                worldZ = wz,
                ndv = ndv,
                limbFade = 0f,
                focusAngleDeg = 180f,
                targetAlpha = 0f,
            )
        }

        val limbFade = smoothstep(BACK_HEMISPHERE_NDV_CULL, LIMB_FADE_END_NDV, ndv)

        // Aim ray from Mars center toward camera (= -normalize(marsCenter - camPos))
        var ax = camX - marsCenterX
        var ay = camY - marsCenterY
        var az = camZ - marsCenterZ
        val aLen = sqrt(ax * ax + ay * ay + az * az)
        if (aLen > 1e-6f) {
            ax /= aLen
            ay /= aLen
            az /= aLen
        }

        val cosFocus = (nx * ax + ny * ay + nz * az).coerceIn(-1f, 1f)
        val focusAngleDeg = Math.toDegrees(acos(cosFocus.toDouble())).toFloat()
        val targetAlpha = if (labelsEnabled && ndv > FOCUS_LABEL_MIN_NDV) {
            smoothstep(FOCUS_OUTER_DEG, FOCUS_INNER_DEG, focusAngleDeg) * limbFade
        } else {
            0f
        }

        return MarkerEval(
            visible = true,
            worldX = wx,
            worldY = wy,
            worldZ = wz,
            ndv = ndv,
            limbFade = limbFade,
            focusAngleDeg = focusAngleDeg,
            targetAlpha = targetAlpha,
        )
    }

    /**
     * Convenience helper for unit tests operating directly on a pre-computed `focusAngleDeg` and `ndv`.
     */
    fun computeFocusTargetAlpha(
        focusAngleDeg: Float,
        ndv: Float,
        labelsEnabled: Boolean = true,
    ): Float {
        if (!labelsEnabled || ndv <= FOCUS_LABEL_MIN_NDV) return 0f
        val limbFade = smoothstep(BACK_HEMISPHERE_NDV_CULL, LIMB_FADE_END_NDV, ndv)
        return smoothstep(FOCUS_OUTER_DEG, FOCUS_INNER_DEG, focusAngleDeg) * limbFade
    }
}
