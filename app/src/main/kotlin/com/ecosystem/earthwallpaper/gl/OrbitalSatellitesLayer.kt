package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.content.res.Configuration
import android.opengl.GLES30
import com.ecosystem.earthwallpaper.R
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.satellites.NoOpOrbitalPropagatorEngine
import com.ecosystem.earthwallpaper.satellites.NoOpOrbitalTleSource
import com.ecosystem.earthwallpaper.satellites.OrbitalEngineSession
import com.ecosystem.earthwallpaper.satellites.OrbitalPropagatorEngine
import com.ecosystem.earthwallpaper.satellites.OrbitalTleSource
import com.ecosystem.earthwallpaper.satellites.StationId
import com.ecosystem.earthwallpaper.satellites.StationOrbitalPose
import com.ecosystem.earthwallpaper.settings.OrbitStationSizePreset
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumMap
import java.util.Locale
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Two-level station Level-of-Detail state with hysteresis. */
enum class OrbitalLodLevel {
    BILLBOARD,
    MESH_3D,
}

/**
 * Pure, 100% GL-free mathematics for orbital station screen sizing, 2-level hysteresis LOD,
 * smooth LVLH + damped solar-panel roll orientation (`det == +1`), ray-sphere Earth occlusion,
 * and focus-cone caption damping.
 */
object OrbitalSatellitesMath {

    const val LOD_ENTER_MESH_PX: Float = 6.5f
    const val LOD_EXIT_TO_BILLBOARD_PX: Float = 5.5f

    const val BASE_ISS_MAJOR_PX: Float = 36.0f
    const val BASE_TIANGONG_MAJOR_PX: Float = 28.0f
    const val MAX_MAJOR_PX_BASE: Float = 54.0f

    /** Sub-camera view depth at 100% Earth scale (`cameraDistance = 3.40 - r_iss = 2.334`). */
    const val REF_SUBCAMERA_CLIP_W: Float = 2.334f
    private const val PERSPECTIVE_GAMMA: Float = 1.085f
    private const val DEFAULT_FOCAL_PX_1080P: Float = 1336.547f

    const val MAX_PANEL_ROLL_DEG: Float = 38.0f
    val MAX_PANEL_ROLL_RAD: Float = Math.toRadians(MAX_PANEL_ROLL_DEG.toDouble()).toFloat()
    const val PANEL_ROLL_TAU_SEC: Float = 0.25f

    private const val EARTH_OCCLUSION_RADIUS: Float = 0.996f
    private const val EARTH_LIMB_FADE_RADIUS: Float = 1.022f
    const val FOCUS_INNER_DEG: Float = 9.5f
    const val FOCUS_OUTER_DEG: Float = 18.5f
    const val FOCUS_TEMPORAL_TAU_SEC: Float = 0.14f
    const val MAX_DT_SEC: Float = 0.25f

    data class StationSizing(
        val projectedMajorPx: Float,
        val worldHalfExtent: Float,
        val maxMajorPx: Float,
    )

    data class FocusEval(
        val occludedBehindEarth: Boolean,
        val focusAngleDeg: Float,
        val targetLabelAlpha: Float,
    )

    fun computeUiScale(viewportWidth: Int, viewportHeight: Int): Float {
        val minDim = min(viewportWidth, viewportHeight).coerceAtLeast(1).toFloat()
        return (minDim / 1080.0f).coerceIn(0.30f, 1.60f)
    }

    /**
     * Extracts the exact pixel focal length `0.5 * viewportWidth * P[0]` directly from a
     * column-major `viewProjMatrix = P * V`, invariant to asymmetric frustum shifts `P[8]/P[9]`.
     */
    fun extractFocalLengthPx(
        viewProjMatrix: FloatArray,
        viewportWidth: Int,
        viewportHeight: Int,
    ): Float {
        val r3x = viewProjMatrix[3]
        val r3y = viewProjMatrix[7]
        val r3z = viewProjMatrix[11]
        val r3Len2 = r3x * r3x + r3y * r3y + r3z * r3z
        if (!r3Len2.isFinite() || r3Len2 < 1e-6f) {
            return DEFAULT_FOCAL_PX_1080P * computeUiScale(viewportWidth, viewportHeight)
        }
        val invR3Len2 = 1.0f / r3Len2
        val r0x = viewProjMatrix[0]
        val r0y = viewProjMatrix[4]
        val r0z = viewProjMatrix[8]
        val dot03 = (r0x * r3x + r0y * r3y + r0z * r3z) * invR3Len2
        val px = r0x - dot03 * r3x
        val py = r0y - dot03 * r3y
        val pz = r0z - dot03 * r3z
        val projX = sqrt(max(px * px + py * py + pz * pz, 0.0f)) * sqrt(invR3Len2)
        val focal = 0.5f * viewportWidth.coerceAtLeast(1).toFloat() * projX
        return if (focal.isFinite() && focal > 1.0f) {
            focal
        } else {
            DEFAULT_FOCAL_PX_1080P * computeUiScale(viewportWidth, viewportHeight)
        }
    }

    fun computeClipW(
        viewProjMatrix: FloatArray,
        worldX: Float,
        worldY: Float,
        worldZ: Float,
    ): Float =
        viewProjMatrix[3] * worldX +
            viewProjMatrix[7] * worldY +
            viewProjMatrix[11] * worldZ +
            viewProjMatrix[15]

    fun computeScreenAndWorldSizing(
        stationId: StationId,
        preset: OrbitStationSizePreset,
        clipW: Float,
        focalLengthPx: Float,
        uiScale: Float,
    ): StationSizing {
        val baseMajorPx = when (stationId) {
            StationId.ISS -> BASE_ISS_MAJOR_PX
            StationId.TIANGONG -> BASE_TIANGONG_MAJOR_PX
        }
        val safeUi = if (uiScale.isFinite()) uiScale.coerceIn(0.30f, 1.60f) else 1.0f
        val safeClipW = if (clipW.isFinite() && clipW > 0.05f) clipW else REF_SUBCAMERA_CLIP_W
        val safeFocal = if (focalLengthPx.isFinite() && focalLengthPx > 1.0f) {
            focalLengthPx
        } else {
            DEFAULT_FOCAL_PX_1080P * safeUi
        }

        val maxMajorPx = MAX_MAJOR_PX_BASE * preset.scaleFactor * safeUi
        val perspectiveRatio = (REF_SUBCAMERA_CLIP_W / safeClipW)
            .toDouble()
            .pow(PERSPECTIVE_GAMMA.toDouble())
            .toFloat()
        val projectedMajorPx = (baseMajorPx * preset.scaleFactor * safeUi * perspectiveRatio)
            .coerceIn(0.5f, maxMajorPx)
        val worldHalfExtent = (projectedMajorPx * safeClipW) / (2.0f * safeFocal)

        return StationSizing(
            projectedMajorPx = projectedMajorPx,
            worldHalfExtent = worldHalfExtent,
            maxMajorPx = maxMajorPx,
        )
    }

    fun selectLodWithHysteresis(
        projectedMajorPx: Float,
        previousLod: OrbitalLodLevel,
        uiScale: Float = 1.0f,
    ): OrbitalLodLevel {
        if (!projectedMajorPx.isFinite() || projectedMajorPx <= 0.0f) {
            return OrbitalLodLevel.BILLBOARD
        }
        val safeUi = if (uiScale.isFinite()) uiScale.coerceIn(0.30f, 1.60f) else 1.0f
        val enterThreshold = LOD_ENTER_MESH_PX * safeUi
        val exitThreshold = LOD_EXIT_TO_BILLBOARD_PX * safeUi
        return when (previousLod) {
            OrbitalLodLevel.BILLBOARD ->
                if (projectedMajorPx >= enterThreshold) OrbitalLodLevel.MESH_3D else OrbitalLodLevel.BILLBOARD
            OrbitalLodLevel.MESH_3D ->
                if (projectedMajorPx < exitThreshold) OrbitalLodLevel.BILLBOARD else OrbitalLodLevel.MESH_3D
        }
    }

    fun computeHaloPulse(
        elapsedSec: Float,
        phaseOffsetRad: Float,
        isBatterySaver: Boolean,
    ): Float {
        if (isBatterySaver || !elapsedSec.isFinite()) return 1.0f
        return 1.0f + 0.10f * sin(elapsedSec * 2.4f + phaseOffsetRad)
    }

    /** Transforms a world-space direction into Earth local space via `earthModelMatrix^T * worldDir`. */
    fun transformWorldDirToEarthLocal(
        earthModelMatrix: FloatArray,
        worldX: Float,
        worldY: Float,
        worldZ: Float,
        outLocal: FloatArray = FloatArray(3),
    ): FloatArray {
        val lx = earthModelMatrix[0] * worldX + earthModelMatrix[1] * worldY + earthModelMatrix[2] * worldZ
        val ly = earthModelMatrix[4] * worldX + earthModelMatrix[5] * worldY + earthModelMatrix[6] * worldZ
        val lz = earthModelMatrix[8] * worldX + earthModelMatrix[9] * worldY + earthModelMatrix[10] * worldZ
        safeNormalize3(lx, ly, lz, 0.0f, 0.0f, 1.0f, outLocal)
        return outLocal
    }

    /**
     * Smooth, globally continuous target roll angle `[-38°, +38°]` around the forward/truss axis
     * tilting the `+Y` solar panel normal toward [sunLocalX],[sunLocalY],[sunLocalZ] without
     * any `180°` sign-flip discontinuity on the night hemisphere.
     */
    fun computeTargetSolarRollRad(
        localPosX: Float,
        localPosY: Float,
        localPosZ: Float,
        localVelX: Float,
        localVelY: Float,
        localVelZ: Float,
        sunLocalX: Float,
        sunLocalY: Float,
        sunLocalZ: Float,
        scratchBasis9: FloatArray = FloatArray(9),
    ): Float {
        computeUnrolledLvlhBasis(
            localPosX = localPosX,
            localPosY = localPosY,
            localPosZ = localPosZ,
            localVelX = localVelX,
            localVelY = localVelY,
            localVelZ = localVelZ,
            outBasis9 = scratchBasis9,
        )
        val sunLen = sqrt(sunLocalX * sunLocalX + sunLocalY * sunLocalY + sunLocalZ * sunLocalZ)
        val sx: Float
        val syNorm: Float
        val szNorm: Float
        if (sunLen.isFinite() && sunLen > 1e-6f) {
            sx = sunLocalX / sunLen
            syNorm = sunLocalY / sunLen
            szNorm = sunLocalZ / sunLen
        } else {
            return 0.0f
        }

        // Column 1 is baseY = U_orth (zenith), Column 2 is baseZ = F x U_orth
        val dotY = scratchBasis9[3] * sx + scratchBasis9[4] * syNorm + scratchBasis9[5] * szNorm
        val dotZ = scratchBasis9[6] * sx + scratchBasis9[7] * syNorm + scratchBasis9[8] * szNorm

        // Keeping denominator >= 0.30 guarantees C0 smoothness and zero 180-deg flips in eclipse.
        val rawRoll = atan2(dotZ.toDouble(), max(dotY, 0.30f).toDouble()).toFloat()
        return if (rawRoll.isFinite()) {
            rawRoll.coerceIn(-MAX_PANEL_ROLL_RAD, MAX_PANEL_ROLL_RAD)
        } else {
            0.0f
        }
    }

    fun dampSolarRollRad(
        currentRollRad: Float,
        targetRollRad: Float,
        dtSec: Float,
        initialized: Boolean = true,
        tauSec: Float = PANEL_ROLL_TAU_SEC,
    ): Float {
        val clampedTarget = if (targetRollRad.isFinite()) {
            targetRollRad.coerceIn(-MAX_PANEL_ROLL_RAD, MAX_PANEL_ROLL_RAD)
        } else {
            0.0f
        }
        if (!initialized || !currentRollRad.isFinite() || tauSec <= 0.0f) {
            return clampedTarget
        }
        val safeDt = if (dtSec.isFinite()) dtSec.coerceIn(0.0f, MAX_DT_SEC) else 0.0f
        if (safeDt <= 0.0f) {
            return currentRollRad.coerceIn(-MAX_PANEL_ROLL_RAD, MAX_PANEL_ROLL_RAD)
        }
        val alpha = 1.0f - exp((-safeDt / tauSec).toDouble()).toFloat()
        return (currentRollRad + (clampedTarget - currentRollRad) * alpha)
            .coerceIn(-MAX_PANEL_ROLL_RAD, MAX_PANEL_ROLL_RAD)
    }

    /**
     * Builds a right-handed orthonormal 3x3 column-major basis (`det == +1`) in Earth local space:
     * - Column 0 (`X_model`): velocity tangent `F`
     * - Column 1 (`Y_model`): zenith `U_orth` rolled by [rollRad] around `F` toward the Sun
     * - Column 2 (`Z_model`): lateral axis `F × U_orth` rolled by [rollRad] around `F`
     */
    fun buildStationLocalBasis(
        localPosX: Float,
        localPosY: Float,
        localPosZ: Float,
        localVelX: Float,
        localVelY: Float,
        localVelZ: Float,
        rollRad: Float,
        outBasis9: FloatArray = FloatArray(9),
    ): FloatArray {
        computeUnrolledLvlhBasis(
            localPosX = localPosX,
            localPosY = localPosY,
            localPosZ = localPosZ,
            localVelX = localVelX,
            localVelY = localVelY,
            localVelZ = localVelZ,
            outBasis9 = outBasis9,
        )
        val safeRoll = if (rollRad.isFinite()) {
            rollRad.coerceIn(-MAX_PANEL_ROLL_RAD, MAX_PANEL_ROLL_RAD)
        } else {
            0.0f
        }
        val c = cos(safeRoll.toDouble()).toFloat()
        val s = sin(safeRoll.toDouble()).toFloat()

        val uOx = outBasis9[3]
        val uOy = outBasis9[4]
        val uOz = outBasis9[5]
        val bZx = outBasis9[6]
        val bZy = outBasis9[7]
        val bZz = outBasis9[8]

        outBasis9[3] = uOx * c + bZx * s
        outBasis9[4] = uOy * c + bZy * s
        outBasis9[5] = uOz * c + bZz * s

        outBasis9[6] = -uOx * s + bZx * c
        outBasis9[7] = -uOy * s + bZy * c
        outBasis9[8] = -uOz * s + bZz * c
        return outBasis9
    }

    fun buildStationWorldModelMatrix(
        earthModelMatrix: FloatArray,
        localPosX: Float,
        localPosY: Float,
        localPosZ: Float,
        localBasis9: FloatArray,
        worldHalfExtent: Float,
        outWorldPos3: FloatArray,
        outModelMatrix16: FloatArray,
    ) {
        val wx = earthModelMatrix[0] * localPosX +
            earthModelMatrix[4] * localPosY +
            earthModelMatrix[8] * localPosZ +
            earthModelMatrix[12]
        val wy = earthModelMatrix[1] * localPosX +
            earthModelMatrix[5] * localPosY +
            earthModelMatrix[9] * localPosZ +
            earthModelMatrix[13]
        val wz = earthModelMatrix[2] * localPosX +
            earthModelMatrix[6] * localPosY +
            earthModelMatrix[10] * localPosZ +
            earthModelMatrix[14]

        outWorldPos3[0] = wx
        outWorldPos3[1] = wy
        outWorldPos3[2] = wz

        val scale = if (worldHalfExtent.isFinite() && worldHalfExtent > 0.0f) worldHalfExtent else 0.01f
        for (col in 0 until 3) {
            val bx = localBasis9[col * 3] * scale
            val by = localBasis9[col * 3 + 1] * scale
            val bz = localBasis9[col * 3 + 2] * scale

            outModelMatrix16[col * 4] =
                earthModelMatrix[0] * bx + earthModelMatrix[4] * by + earthModelMatrix[8] * bz
            outModelMatrix16[col * 4 + 1] =
                earthModelMatrix[1] * bx + earthModelMatrix[5] * by + earthModelMatrix[9] * bz
            outModelMatrix16[col * 4 + 2] =
                earthModelMatrix[2] * bx + earthModelMatrix[6] * by + earthModelMatrix[10] * bz
            outModelMatrix16[col * 4 + 3] = 0.0f
        }

        outModelMatrix16[12] = wx
        outModelMatrix16[13] = wy
        outModelMatrix16[14] = wz
        outModelMatrix16[15] = 1.0f
    }

    fun multiplyMat4(out16: FloatArray, lhs16: FloatArray, rhs16: FloatArray) {
        for (col in 0 until 4) {
            val r0 = rhs16[col * 4]
            val r1 = rhs16[col * 4 + 1]
            val r2 = rhs16[col * 4 + 2]
            val r3 = rhs16[col * 4 + 3]
            for (row in 0 until 4) {
                out16[col * 4 + row] =
                    lhs16[row] * r0 +
                        lhs16[4 + row] * r1 +
                        lhs16[8 + row] * r2 +
                        lhs16[12 + row] * r3
            }
        }
    }

    /**
     * Exact line-of-sight segment `[cam, station]` occlusion test against the unit Earth sphere
     * (`r = 0.996`) plus smooth focus-cone evaluation (`~18°` cone around the camera-to-Earth axis).
     */
    fun evaluateOcclusionAndFocus(
        worldX: Float,
        worldY: Float,
        worldZ: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
        earthCenterX: Float = 0.0f,
        earthCenterY: Float = 0.0f,
        earthCenterZ: Float = 0.0f,
        labelsEnabled: Boolean = true,
    ): FocusEval {
        val dx = worldX - camX
        val dy = worldY - camY
        val dz = worldZ - camZ
        val segLen2 = dx * dx + dy * dy + dz * dz

        val ecx = earthCenterX - camX
        val ecy = earthCenterY - camY
        val ecz = earthCenterZ - camZ
        val t = if (segLen2 > 1e-8f) {
            ((ecx * dx + ecy * dy + ecz * dz) / segLen2).coerceIn(0.0f, 1.0f)
        } else {
            0.0f
        }

        val cx = camX + t * dx - earthCenterX
        val cy = camY + t * dy - earthCenterY
        val cz = camZ + t * dz - earthCenterZ
        val minDist2 = cx * cx + cy * cy + cz * cz
        val occluded = t < 0.9999f && minDist2 < EARTH_OCCLUSION_RADIUS * EARTH_OCCLUSION_RADIUS

        var sx = worldX - earthCenterX
        var sy = worldY - earthCenterY
        var sz = worldZ - earthCenterZ
        val sLen = sqrt(sx * sx + sy * sy + sz * sz)
        if (sLen > 1e-6f) {
            sx /= sLen
            sy /= sLen
            sz /= sLen
        }

        var ax = camX - earthCenterX
        var ay = camY - earthCenterY
        var az = camZ - earthCenterZ
        val aLen = sqrt(ax * ax + ay * ay + az * az)
        if (aLen > 1e-6f) {
            ax /= aLen
            ay /= aLen
            az /= aLen
        }

        val cosFocus = (sx * ax + sy * ay + sz * az).coerceIn(-1.0f, 1.0f)
        val focusAngleDeg = Math.toDegrees(acos(cosFocus.toDouble())).toFloat()

        if (occluded || !labelsEnabled) {
            return FocusEval(
                occludedBehindEarth = occluded,
                focusAngleDeg = focusAngleDeg,
                targetLabelAlpha = 0.0f,
            )
        }

        val limbClearanceFade = if (t < 0.999f) {
            smoothstep(EARTH_OCCLUSION_RADIUS, EARTH_LIMB_FADE_RADIUS, sqrt(max(minDist2, 0.0f)))
        } else {
            1.0f
        }
        val coneFade = smoothstep(FOCUS_OUTER_DEG, FOCUS_INNER_DEG, focusAngleDeg)
        return FocusEval(
            occludedBehindEarth = false,
            focusAngleDeg = focusAngleDeg,
            targetLabelAlpha = (coneFade * limbClearanceFade).coerceIn(0.0f, 1.0f),
        )
    }

    fun dampAlpha(
        currentAlpha: Float,
        targetAlpha: Float,
        dtSec: Float,
        tauSec: Float = FOCUS_TEMPORAL_TAU_SEC,
    ): Float {
        if (!dtSec.isFinite() || dtSec <= 0.0f) return currentAlpha.coerceIn(0.0f, 1.0f)
        if (tauSec <= 0.0f) return targetAlpha.coerceIn(0.0f, 1.0f)
        val safeDt = dtSec.coerceIn(0.0f, MAX_DT_SEC)
        val factor = 1.0f - exp((-safeDt / tauSec).toDouble()).toFloat()
        return (currentAlpha + (targetAlpha - currentAlpha) * factor).coerceIn(0.0f, 1.0f)
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge0 == edge1) return if (x < edge0) 0.0f else 1.0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0f, 1.0f)
        return t * t * (3.0f - 2.0f * t)
    }

    private fun computeUnrolledLvlhBasis(
        localPosX: Float,
        localPosY: Float,
        localPosZ: Float,
        localVelX: Float,
        localVelY: Float,
        localVelZ: Float,
        outBasis9: FloatArray,
    ) {
        // Radial zenith U = normalize(localPos)
        val uLen = sqrt(localPosX * localPosX + localPosY * localPosY + localPosZ * localPosZ)
        val ux: Float
        val uy: Float
        val uz: Float
        if (uLen.isFinite() && uLen > 1e-6f) {
            ux = localPosX / uLen
            uy = localPosY / uLen
            uz = localPosZ / uLen
        } else {
            ux = 0.0f
            uy = 0.0f
            uz = 1.0f
        }

        // Tangential velocity F = normalize(localVel - U * dot(localVel, U))
        val vxIn = if (localVelX.isFinite()) localVelX else 0.0f
        val vyIn = if (localVelY.isFinite()) localVelY else 0.0f
        val vzIn = if (localVelZ.isFinite()) localVelZ else 0.0f
        val vDotU = vxIn * ux + vyIn * uy + vzIn * uz
        var fx = vxIn - ux * vDotU
        var fy = vyIn - uy * vDotU
        var fz = vzIn - uz * vDotU
        var fLen = sqrt(fx * fx + fy * fy + fz * fz)
        if (!fLen.isFinite() || fLen < 1e-5f) {
            // Degenerate velocity fallback: pick tangent orthogonal to U
            val refX = if (kotlin.math.abs(uy) < 0.9f) 0.0f else 1.0f
            val refY = if (kotlin.math.abs(uy) < 0.9f) 1.0f else 0.0f
            fx = refY * uz
            fy = -refX * uz
            fz = refX * uy - refY * ux
            fLen = sqrt(max(fx * fx + fy * fy + fz * fz, 1e-12f))
        }
        fx /= fLen
        fy /= fLen
        fz /= fLen

        // Orbit normal W = normalize(U × F)
        var wx = uy * fz - uz * fy
        var wy = uz * fx - ux * fz
        var wz = ux * fy - uy * fx
        val wLen = sqrt(max(wx * wx + wy * wy + wz * wz, 1e-12f))
        wx /= wLen
        wy /= wLen
        wz /= wLen

        // Refined zenith U_orth = normalize(F × W)
        var uOx = fy * wz - fz * wy
        var uOy = fz * wx - fx * wz
        var uOz = fx * wy - fy * wx
        val uOLen = sqrt(max(uOx * uOx + uOy * uOy + uOz * uOz, 1e-12f))
        uOx /= uOLen
        uOy /= uOLen
        uOz /= uOLen

        // Right-handed lateral axis baseZ = F × U_orth (= -W), ensuring det([F, U_orth, baseZ]) == +1
        val bZx = fy * uOz - fz * uOy
        val bZy = fz * uOx - fx * uOz
        val bZz = fx * uOy - fy * uOx

        outBasis9[0] = fx
        outBasis9[1] = fy
        outBasis9[2] = fz
        outBasis9[3] = uOx
        outBasis9[4] = uOy
        outBasis9[5] = uOz
        outBasis9[6] = bZx
        outBasis9[7] = bZy
        outBasis9[8] = bZz
    }

    private fun safeNormalize3(
        x: Float,
        y: Float,
        z: Float,
        defX: Float,
        defY: Float,
        defZ: Float,
        out3: FloatArray,
    ) {
        val len = sqrt(x * x + y * y + z * z)
        if (len.isFinite() && len > 1e-6f) {
            out3[0] = x / len
            out3[1] = y / len
            out3[2] = z / len
        } else {
            out3[0] = defX
            out3[1] = defY
            out3[2] = defZ
        }
    }
}

/**
 * Renders ISS (`NORAD 25544`) and Tiangong (`NORAD 48274`) in `WallpaperMode.EARTH` and
 * `WallpaperMode.EARTH_MOON_SPACE` strictly after clouds and Rayleigh atmosphere:
 * - Sub-pass A: depth-tested additive halo or `< 6 px` billboard stub (`orbital_halo.{vert,frag}`)
 * - Sub-pass B: lazily uploaded 3D `.glb` miniature (`orbital_station.{vert,frag}`, `LOD == MESH_3D`)
 * - Sub-pass C: focus-damped RU/EN HUD labels via [GlLabelAtlas] (`gl_label.{vert,frag}`)
 */
class OrbitalSatellitesLayer(
    context: Context,
    private val tleSource: OrbitalTleSource = NoOpOrbitalTleSource,
    propagatorEngine: OrbitalPropagatorEngine = NoOpOrbitalPropagatorEngine,
    private val clockUtcMillis: () -> Long = System::currentTimeMillis,
) : OrbitalOverlayLayer {

    private val appContext: Context = context.applicationContext
    private val orbitalSession: OrbitalEngineSession = propagatorEngine.createEngineSession()

    private val issMesh = GlStationMesh(ASSET_ISS_GLB)
    private val tiangongMesh = GlStationMesh(ASSET_TIANHE_GLB)

    private var stationProgram: ShaderProgram? = null
    private var haloProgram: ShaderProgram? = null
    private var labelProgram: ShaderProgram? = null
    private var quadVaoId: Int = 0
    private var quadVboId: Int = 0
    private val labelAtlas = GlLabelAtlas()
    private var cachedLabelEntries: List<GlLabelEntry>? = null

    private var viewportWidth: Int = 1080
    private var viewportHeight: Int = 2400
    private var density: Float = appContext.resources.displayMetrics.density.coerceAtLeast(1.0f)

    // Own monotonic frame timer because CompositeEarthMoonRenderer bypasses EarthRenderer.drawFrame.
    private var lastFrameNanos: Long = 0L
    private var pulseTimeSec: Float = 0.0f

    private val lodState = EnumMap<StationId, OrbitalLodLevel>(StationId::class.java)
    private val rollState = EnumMap<StationId, Float>(StationId::class.java)
    private val focusAlphas = EnumMap<StationId, Float>(StationId::class.java)

    // Pre-allocated scratch buffers for zero-GC 60 FPS rendering
    private val sunLocalScratch = FloatArray(3)
    private val basisScratch9 = FloatArray(9)
    private val rollScratch9 = FloatArray(9)
    private val worldPosScratch3 = FloatArray(3)
    private val clipTmp4 = FloatArray(4)
    private val evaluatedItems = ArrayList<EvaluatedStation>(2)
    private val stationSlots = arrayOf(StationRenderSlot(), StationRenderSlot())

    override fun onSurfaceChanged(width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        density = appContext.resources.displayMetrics.density.coerceAtLeast(1.0f)
    }

    override fun drawOnEarth(
        frame: WallpaperFrameContext,
        earthModelMatrix: FloatArray,
        viewProjMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        sunX: Float,
        sunY: Float,
        sunZ: Float,
    ) {
        val config = frame.config
        if (!config.isEarthOrbitActiveMode() || !config.hasAnyOrbitalStationEnabled()) {
            releaseStationMeshesOnly(contextLost = false)
            resetTemporalState()
            return
        }
        if (!config.orbitShowIss) {
            issMesh.release(contextLost = false)
            lodState.remove(StationId.ISS)
            rollState.remove(StationId.ISS)
            focusAlphas.remove(StationId.ISS)
        }
        if (!config.orbitShowTiangong) {
            tiangongMesh.release(contextLost = false)
            lodState.remove(StationId.TIANGONG)
            rollState.remove(StationId.TIANGONG)
            focusAlphas.remove(StationId.TIANGONG)
        }

        val tleSet = tleSource.currentTleSet()
        if (tleSet.isEmpty) return

        val dtSec = consumeOwnFrameDtSec()
        pulseTimeSec = (pulseTimeSec + dtSec) % 3600.0f

        OrbitalSatellitesMath.transformWorldDirToEarthLocal(
            earthModelMatrix = earthModelMatrix,
            worldX = sunX,
            worldY = sunY,
            worldZ = sunZ,
            outLocal = sunLocalScratch,
        )

        val poses = orbitalSession.evaluateStationPoses(
            tleSet = tleSet,
            showIss = config.orbitShowIss,
            showTiangong = config.orbitShowTiangong,
            realUtcMillis = clockUtcMillis(),
            dtSec = dtSec,
            speedMultiplier = config.orbitSpeedMultiplier,
            sunLocalX = sunLocalScratch[0],
            sunLocalY = sunLocalScratch[1],
            sunLocalZ = sunLocalScratch[2],
        )
        if (poses.isEmpty()) return

        ensureCommonGlResources()
        val hProg = haloProgram ?: return
        if (quadVaoId == 0) return

        val uiScale = OrbitalSatellitesMath.computeUiScale(viewportWidth, viewportHeight)
        val focalPx = OrbitalSatellitesMath.extractFocalLengthPx(viewProjMatrix, viewportWidth, viewportHeight)
        val earthCenterX = earthModelMatrix[12]
        val earthCenterY = earthModelMatrix[13]
        val earthCenterZ = earthModelMatrix[14]

        evaluatedItems.clear()
        for (i in poses.indices) {
            if (i >= stationSlots.size) break
            val pose = poses[i]
            val slot = stationSlots[i]

            val targetRoll = OrbitalSatellitesMath.computeTargetSolarRollRad(
                localPosX = pose.localPosX,
                localPosY = pose.localPosY,
                localPosZ = pose.localPosZ,
                localVelX = pose.localVelDirX,
                localVelY = pose.localVelDirY,
                localVelZ = pose.localVelDirZ,
                sunLocalX = sunLocalScratch[0],
                sunLocalY = sunLocalScratch[1],
                sunLocalZ = sunLocalScratch[2],
                scratchBasis9 = rollScratch9,
            )
            val prevRoll = rollState[pose.stationId]
            val smoothedRoll = OrbitalSatellitesMath.dampSolarRollRad(
                currentRollRad = prevRoll ?: targetRoll,
                targetRollRad = targetRoll,
                dtSec = dtSec,
                initialized = prevRoll != null,
            )
            rollState[pose.stationId] = smoothedRoll

            OrbitalSatellitesMath.buildStationLocalBasis(
                localPosX = pose.localPosX,
                localPosY = pose.localPosY,
                localPosZ = pose.localPosZ,
                localVelX = pose.localVelDirX,
                localVelY = pose.localVelDirY,
                localVelZ = pose.localVelDirZ,
                rollRad = smoothedRoll,
                outBasis9 = basisScratch9,
            )

            // Transform station center to world space first to measure exact perspective depth clipW
            OrbitalSatellitesMath.buildStationWorldModelMatrix(
                earthModelMatrix = earthModelMatrix,
                localPosX = pose.localPosX,
                localPosY = pose.localPosY,
                localPosZ = pose.localPosZ,
                localBasis9 = basisScratch9,
                worldHalfExtent = 1.0f,
                outWorldPos3 = worldPosScratch3,
                outModelMatrix16 = slot.modelMatrix,
            )
            val wx = worldPosScratch3[0]
            val wy = worldPosScratch3[1]
            val wz = worldPosScratch3[2]
            val clipW = OrbitalSatellitesMath.computeClipW(viewProjMatrix, wx, wy, wz)
            if (clipW <= 0.02f) continue

            val sizing = OrbitalSatellitesMath.computeScreenAndWorldSizing(
                stationId = pose.stationId,
                preset = config.orbitStationSizePreset,
                clipW = clipW,
                focalLengthPx = focalPx,
                uiScale = uiScale,
            )
            val prevLod = lodState[pose.stationId] ?: OrbitalLodLevel.BILLBOARD
            val nextLod = OrbitalSatellitesMath.selectLodWithHysteresis(
                projectedMajorPx = sizing.projectedMajorPx,
                previousLod = prevLod,
                uiScale = uiScale,
            )
            lodState[pose.stationId] = nextLod

            if (nextLod == OrbitalLodLevel.MESH_3D) {
                OrbitalSatellitesMath.buildStationWorldModelMatrix(
                    earthModelMatrix = earthModelMatrix,
                    localPosX = pose.localPosX,
                    localPosY = pose.localPosY,
                    localPosZ = pose.localPosZ,
                    localBasis9 = basisScratch9,
                    worldHalfExtent = sizing.worldHalfExtent,
                    outWorldPos3 = worldPosScratch3,
                    outModelMatrix16 = slot.modelMatrix,
                )
                OrbitalSatellitesMath.multiplyMat4(slot.mvpMatrix, viewProjMatrix, slot.modelMatrix)
            }

            val focusEval = OrbitalSatellitesMath.evaluateOcclusionAndFocus(
                worldX = wx,
                worldY = wy,
                worldZ = wz,
                camX = camX,
                camY = camY,
                camZ = camZ,
                earthCenterX = earthCenterX,
                earthCenterY = earthCenterY,
                earthCenterZ = earthCenterZ,
                labelsEnabled = config.orbitLabelsEnabled,
            )
            val prevAlpha = focusAlphas[pose.stationId] ?: 0.0f
            val nextAlpha = OrbitalSatellitesMath.dampAlpha(prevAlpha, focusEval.targetLabelAlpha, dtSec)
            focusAlphas[pose.stationId] = nextAlpha

            evaluatedItems.add(
                EvaluatedStation(
                    pose = pose,
                    worldX = wx,
                    worldY = wy,
                    worldZ = wz,
                    lod = nextLod,
                    projectedMajorPx = sizing.projectedMajorPx,
                    focusAlpha = if (focusEval.occludedBehindEarth) 0.0f else nextAlpha,
                    slot = slot,
                ),
            )
        }

        if (evaluatedItems.isEmpty()) return

        // Sub-pass A: Depth-tested additive halo (or crisp <6px billboard stub when LOD == BILLBOARD)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)

        hProg.use()
        hProg.setMat4("uViewProjMatrix", viewProjMatrix)
        hProg.setVec3("uCameraPos", camX, camY, camZ)

        GLES30.glBindVertexArray(quadVaoId)
        for (item in evaluatedItems) {
            val isStub = item.lod == OrbitalLodLevel.BILLBOARD
            val haloHalfPx = if (isStub) {
                max(item.projectedMajorPx * 0.85f, 4.2f * uiScale)
            } else {
                item.projectedMajorPx * 0.85f
            }
            val halfW = (haloHalfPx / viewportWidth.toFloat()) * 2.0f
            val halfH = (haloHalfPx / viewportHeight.toFloat()) * 2.0f
            val phase = if (item.pose.stationId == StationId.ISS) 0.0f else 1.85f
            val pulse = OrbitalSatellitesMath.computeHaloPulse(
                elapsedSec = pulseTimeSec,
                phaseOffsetRad = phase,
                isBatterySaver = frame.isBatterySaver,
            )

            setStationRimColor(hProg, item.pose.stationId)
            hProg.setVec3("uWorldPos", item.worldX, item.worldY, item.worldZ)
            hProg.setVec2("uHalfSizeNdc", halfW, halfH)
            hProg.setFloat("uPulse", pulse)
            hProg.setFloat("uSunlitFactor", item.pose.sunlitFactor)
            hProg.setInt("uIsBillboardStub", if (isStub) 1 else 0)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(0)

        // Sub-pass B: 3D Low-Poly Station Mesh (lazy VAO/VBO/IBO upload ONLY when entering MESH_3D)
        val hasAny3dMesh = evaluatedItems.any { it.lod == OrbitalLodLevel.MESH_3D }
        if (hasAny3dMesh) {
            val sProg = ensureStationProgram()
            if (sProg != null) {
                GLES30.glEnable(GLES30.GL_DEPTH_TEST)
                GLES30.glDepthFunc(GLES30.GL_LEQUAL)
                GLES30.glDepthMask(true)
                GLES30.glEnable(GLES30.GL_CULL_FACE)
                GLES30.glCullFace(GLES30.GL_BACK)
                GLES30.glDisable(GLES30.GL_BLEND)

                sProg.use()
                sProg.setVec3("uSunDir", sunX, sunY, sunZ)
                sProg.setVec3("uCameraPos", camX, camY, camZ)
                sProg.setVec3("uEarthCenterWorld", earthCenterX, earthCenterY, earthCenterZ)

                for (item in evaluatedItems) {
                    if (item.lod != OrbitalLodLevel.MESH_3D) continue
                    sProg.setMat4("uMvpMatrix", item.slot.mvpMatrix)
                    sProg.setMat4("uModelMatrix", item.slot.modelMatrix)
                    sProg.setFloat("uSunlitFactor", item.pose.sunlitFactor)
                    setStationRimColor(sProg, item.pose.stationId)
                    meshFor(item.pose.stationId).draw(appContext)
                }
            }
        }

        // Sub-pass C: Focus-damped localized station captions (shifted right-up, hidden behind Earth)
        val lProg = labelProgram
        if (config.orbitLabelsEnabled && lProg != null) {
            drawFocusedStationLabels(
                lProg = lProg,
                items = evaluatedItems,
                viewProjMatrix = viewProjMatrix,
            )
        }
    }

    override fun onConfigChangedOnGlThread(newConfig: WallpaperConfig) {
        if (!newConfig.isEarthOrbitActiveMode() || !newConfig.hasAnyOrbitalStationEnabled()) {
            releaseStationMeshesOnly(contextLost = false)
            resetTemporalState()
            return
        }
        if (!newConfig.orbitShowIss) {
            issMesh.release(contextLost = false)
            lodState.remove(StationId.ISS)
        }
        if (!newConfig.orbitShowTiangong) {
            tiangongMesh.release(contextLost = false)
            lodState.remove(StationId.TIANGONG)
        }
    }

    override fun release(contextLost: Boolean) {
        releaseStationMeshesOnly(contextLost)
        stationProgram?.release(contextLost)
        stationProgram = null
        haloProgram?.release(contextLost)
        haloProgram = null
        labelProgram?.release(contextLost)
        labelProgram = null
        labelAtlas.release(contextLost)
        if (!contextLost) {
            if (quadVboId != 0) GLES30.glDeleteBuffers(1, intArrayOf(quadVboId), 0)
            if (quadVaoId != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(quadVaoId), 0)
        }
        quadVboId = 0
        quadVaoId = 0
        cachedLabelEntries = null
        resetTemporalState()
    }

    private fun drawFocusedStationLabels(
        lProg: ShaderProgram,
        items: List<EvaluatedStation>,
        viewProjMatrix: FloatArray,
    ) {
        val hasFocused = items.any { it.focusAlpha > 0.01f }
        if (!hasFocused) return

        val entries = ensureLabelEntries()
        val atlasTexId = labelAtlas.ensureEntries(entries, Locale.getDefault())
        if (atlasTexId == 0) return

        val minDim = min(viewportWidth, viewportHeight).coerceAtLeast(1).toFloat()
        val singleHeightPx = 28.0f * (minDim / 1080.0f).coerceIn(0.65f, 1.8f)
        val baseMarginX = (12.0f * density / viewportWidth.toFloat()) * 2.0f
        val baseMarginY = (10.0f * density / viewportHeight.toFloat()) * 2.0f

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTexId)

        lProg.use()
        lProg.setMat4("uSkyViewProjMatrix", IDENTITY_MATRIX)
        lProg.setInt("uAtlasTex", 0)
        val uvRectLoc = lProg.uniformLocation("uUvRect")

        GLES30.glBindVertexArray(quadVaoId)
        for (item in items) {
            if (item.focusAlpha <= 0.01f) continue
            val region = labelAtlas.regionFor(item.pose.stationId.canonicalCode) ?: continue

            val wx = item.worldX
            val wy = item.worldY
            val wz = item.worldZ
            clipTmp4[0] = viewProjMatrix[0] * wx + viewProjMatrix[4] * wy + viewProjMatrix[8] * wz + viewProjMatrix[12]
            clipTmp4[1] = viewProjMatrix[1] * wx + viewProjMatrix[5] * wy + viewProjMatrix[9] * wz + viewProjMatrix[13]
            clipTmp4[2] = viewProjMatrix[2] * wx + viewProjMatrix[6] * wy + viewProjMatrix[10] * wz + viewProjMatrix[14]
            clipTmp4[3] = viewProjMatrix[3] * wx + viewProjMatrix[7] * wy + viewProjMatrix[11] * wz + viewProjMatrix[15]
            if (clipTmp4[3] <= 0.001f) continue

            val ndcX = clipTmp4[0] / clipTmp4[3]
            val ndcY = clipTmp4[1] / clipTmp4[3]

            val halfHeightNdc = singleHeightPx / viewportHeight.toFloat()
            val halfWidthNdc = (singleHeightPx * region.aspectWidthToHeight) / viewportWidth.toFloat()
            val stationPadNdcX = (item.projectedMajorPx * 0.55f / viewportWidth.toFloat()) * 2.0f
            val stationPadNdcY = (item.projectedMajorPx * 0.45f / viewportHeight.toFloat()) * 2.0f

            // Shift right-up clear of the 3D solar wings; flip left near the right screen edge.
            val dirX = if (ndcX > 0.58f) -1.0f else 1.0f
            val anchorNdcX = ndcX + dirX * (stationPadNdcX + baseMarginX + halfWidthNdc)
            val anchorNdcY = (ndcY + stationPadNdcY + baseMarginY + halfHeightNdc * 0.55f)
                .coerceIn(-1.0f + halfHeightNdc, 1.0f - halfHeightNdc)

            lProg.setVec3("uAnchorEq", anchorNdcX, anchorNdcY, 0.0f)
            lProg.setVec2("uHalfSizeNdc", halfWidthNdc, halfHeightNdc)
            if (uvRectLoc >= 0) {
                GLES30.glUniform4f(uvRectLoc, region.u0, region.v0, region.u1, region.v1)
            }
            lProg.setFloat("uAlpha", item.focusAlpha)

            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(0)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    private fun ensureLabelEntries(): List<GlLabelEntry> {
        cachedLabelEntries?.let { return it }
        val ruRes = localizedContext(Locale.forLanguageTag("ru"))
        val enRes = localizedContext(Locale.ENGLISH)
        val built = listOf(
            GlLabelEntry(
                id = StationId.ISS.canonicalCode,
                titleRu = ruRes.getString(R.string.orbit_station_label_iss),
                titleEn = enRes.getString(R.string.orbit_station_label_iss),
                dotR = ISS_RIM_R,
                dotG = ISS_RIM_G,
                dotB = ISS_RIM_B,
            ),
            GlLabelEntry(
                id = StationId.TIANGONG.canonicalCode,
                titleRu = ruRes.getString(R.string.orbit_station_label_tiangong),
                titleEn = enRes.getString(R.string.orbit_station_label_tiangong),
                dotR = TIANGONG_RIM_R,
                dotG = TIANGONG_RIM_G,
                dotB = TIANGONG_RIM_B,
            ),
        )
        cachedLabelEntries = built
        return built
    }

    private fun localizedContext(locale: Locale): Context {
        val cfg = Configuration(appContext.resources.configuration)
        cfg.setLocale(locale)
        return appContext.createConfigurationContext(cfg)
    }

    private fun ensureCommonGlResources() {
        if (haloProgram == null) {
            haloProgram = ShaderProgram.fromAssets(
                appContext,
                "shaders/orbital_halo.vert",
                "shaders/orbital_halo.frag",
            )
        }
        if (labelProgram == null) {
            labelProgram = ShaderProgram.fromAssets(
                appContext,
                "shaders/gl_label.vert",
                "shaders/gl_label.frag",
            )
        }
        if (quadVaoId == 0) {
            val vaos = IntArray(1)
            val vbos = IntArray(1)
            GLES30.glGenVertexArrays(1, vaos, 0)
            GLES30.glGenBuffers(1, vbos, 0)
            quadVaoId = vaos[0]
            quadVboId = vbos[0]

            val corners = floatArrayOf(
                -1.0f, -1.0f,
                1.0f, -1.0f,
                -1.0f, 1.0f,
                1.0f, 1.0f,
            )
            val buf = ByteBuffer.allocateDirect(corners.size * Float.SIZE_BYTES)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(corners)
                    position(0)
                }

            GLES30.glBindVertexArray(quadVaoId)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVboId)
            GLES30.glBufferData(
                GLES30.GL_ARRAY_BUFFER,
                corners.size * Float.SIZE_BYTES,
                buf,
                GLES30.GL_STATIC_DRAW,
            )
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 2 * Float.SIZE_BYTES, 0)
            GLES30.glBindVertexArray(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        }
    }

    private fun ensureStationProgram(): ShaderProgram? {
        if (stationProgram == null) {
            stationProgram = ShaderProgram.fromAssets(
                appContext,
                "shaders/orbital_station.vert",
                "shaders/orbital_station.frag",
            )
        }
        return stationProgram
    }

    private fun meshFor(stationId: StationId): GlStationMesh = when (stationId) {
        StationId.ISS -> issMesh
        StationId.TIANGONG -> tiangongMesh
    }

    private fun setStationRimColor(program: ShaderProgram, stationId: StationId) {
        when (stationId) {
            StationId.ISS -> program.setVec3("uRimColor", ISS_RIM_R, ISS_RIM_G, ISS_RIM_B)
            StationId.TIANGONG -> program.setVec3("uRimColor", TIANGONG_RIM_R, TIANGONG_RIM_G, TIANGONG_RIM_B)
        }
    }

    private fun releaseStationMeshesOnly(contextLost: Boolean) {
        issMesh.release(contextLost)
        tiangongMesh.release(contextLost)
    }

    private fun resetTemporalState() {
        lastFrameNanos = 0L
        lodState.clear()
        rollState.clear()
        focusAlphas.clear()
        orbitalSession.reset()
    }

    private fun consumeOwnFrameDtSec(): Float {
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) {
            0.0f
        } else {
            ((now - lastFrameNanos) / 1_000_000_000.0f).coerceIn(0.0f, OrbitalSatellitesMath.MAX_DT_SEC)
        }
        lastFrameNanos = now
        return dt
    }

    private class StationRenderSlot {
        val modelMatrix = FloatArray(16)
        val mvpMatrix = FloatArray(16)
    }

    private data class EvaluatedStation(
        val pose: StationOrbitalPose,
        val worldX: Float,
        val worldY: Float,
        val worldZ: Float,
        val lod: OrbitalLodLevel,
        val projectedMajorPx: Float,
        val focusAlpha: Float,
        val slot: StationRenderSlot,
    )

    companion object {
        const val ASSET_ISS_GLB: String = "models/iss.glb"
        const val ASSET_TIANHE_GLB: String = "models/tianhe.glb"

        // #9EE8FF signature cool cyan-white rim for ISS
        private const val ISS_RIM_R: Float = 0.62f
        private const val ISS_RIM_G: Float = 0.91f
        private const val ISS_RIM_B: Float = 1.00f

        // #FFD28A signature warm amber-gold rim for Tiangong (CSS)
        private const val TIANGONG_RIM_R: Float = 1.00f
        private const val TIANGONG_RIM_G: Float = 0.82f
        private const val TIANGONG_RIM_B: Float = 0.54f

        private val IDENTITY_MATRIX = floatArrayOf(
            1.0f, 0.0f, 0.0f, 0.0f,
            0.0f, 1.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 1.0f, 0.0f,
            0.0f, 0.0f, 0.0f, 1.0f,
        )
    }
}
