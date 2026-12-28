package com.ecosystem.earthwallpaper.satellites

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Per-engine continuous orbital time accumulator (`1x..10x`) with zero-jump speed transitions
 * and smooth convergence back to astronomical real-time UTC when returning to `1x`.
 */
class OrbitalTimeAccumulator {

    var accumulatedOffsetMs: Double = 0.0
        private set

    var lastRealUtcMs: Long = Long.MIN_VALUE
        private set

    /**
     * Advances the effective propagation clock for one frame.
     *
     * - At `1x` from start: returns [realUtcMillis] verbatim (`accumulatedOffsetMs == 0.0`).
     * - At `> 1x`: integrates `(safeSpeed - 1.0) * safeDtSec` continuously without resetting on
     *   any speed change (`8x -> 2x -> 10x`), giving `0.000°` positional jump.
     * - Upon returning to `1x`: exponentially relaxes [accumulatedOffsetMs] (`tau = 0.55 s`) with
     *   a smooth slew cap so adjacent `16 ms` frames never jump, converging to exact [realUtcMillis].
     */
    fun advance(realUtcMillis: Long, dtSec: Float, speedMultiplier: Float): Long {
        lastRealUtcMs = realUtcMillis
        val safeSpeed = if (speedMultiplier.isFinite()) {
            speedMultiplier.coerceIn(MIN_SPEED, MAX_SPEED).toDouble()
        } else {
            1.0
        }
        val safeDtSec = if (dtSec.isFinite()) {
            dtSec.coerceIn(0.0f, MAX_FRAME_DT_SEC).toDouble()
        } else {
            0.0
        }

        if (safeSpeed > REALTIME_SPEED_EPSILON) {
            accumulatedOffsetMs = (accumulatedOffsetMs + safeDtSec * 1000.0 * (safeSpeed - 1.0))
                .coerceIn(-MAX_ACCUMULATED_OFFSET_MS, MAX_ACCUMULATED_OFFSET_MS)
        } else if (abs(accumulatedOffsetMs) > SNAP_THRESHOLD_MS && safeDtSec > 0.0) {
            val expStep = abs(accumulatedOffsetMs) * (1.0 - exp(-safeDtSec / CONVERGENCE_TAU_SEC))
            val minStep = MIN_TIME_DECAY_MS_PER_SEC * safeDtSec
            val maxStep = MAX_TIME_DECAY_MS_PER_SEC * safeDtSec
            val step = expStep.coerceIn(minStep, maxStep)
            accumulatedOffsetMs = if (accumulatedOffsetMs > 0.0) {
                (accumulatedOffsetMs - step).coerceAtLeast(0.0)
            } else {
                (accumulatedOffsetMs + step).coerceAtMost(0.0)
            }
            if (abs(accumulatedOffsetMs) <= SNAP_THRESHOLD_MS) {
                accumulatedOffsetMs = 0.0
            }
        } else if (abs(accumulatedOffsetMs) <= SNAP_THRESHOLD_MS) {
            accumulatedOffsetMs = 0.0
        }

        return realUtcMillis + accumulatedOffsetMs.roundToLong()
    }

    fun reset() {
        accumulatedOffsetMs = 0.0
        lastRealUtcMs = Long.MIN_VALUE
    }

    companion object {
        private const val MIN_SPEED = 1.0f
        private const val MAX_SPEED = 10.0f
        private const val MAX_FRAME_DT_SEC = 0.25f
        internal const val REALTIME_SPEED_EPSILON = 1.001
        internal const val CONVERGENCE_TAU_SEC = 0.55
        private const val SNAP_THRESHOLD_MS = 1.0
        // ~100 s of orbit per 1 s real time (~0.105 deg per 16 ms frame for LEO) -> zero harsh jumps.
        private const val MIN_TIME_DECAY_MS_PER_SEC = 500.0
        private const val MAX_TIME_DECAY_MS_PER_SEC = 100_000.0
        private const val MAX_ACCUMULATED_OFFSET_MS = 30.0 * 24.0 * 3600.0 * 1000.0

        // Max great-circle slerp angular rate (~26 deg/s -> ~0.42 deg per 16 ms frame, < 0.5 deg).
        private val MAX_SLERP_RAD_PER_SEC = Math.toRadians(26.0)
        private const val SLERP_CONVERGENCE_RAD = 1.0e-4

        /**
         * Slerps [fromPose] toward [targetRealPose] on the 3D Earth sphere (`tau = 0.55 s` with
         * bounded angular rate) so returning to `1x` after multi-orbit `10x` sessions converges
         * along the shortest arc without multi-revolution rewind.
         *
         * Returns the blended pose and whether convergence (`< 1e-4 rad`) is complete.
         */
        fun slerpTowardRealPose(
            fromPose: StationOrbitalPose,
            targetRealPose: StationOrbitalPose,
            dtSec: Float,
            sunLocalX: Float,
            sunLocalY: Float,
            sunLocalZ: Float,
        ): Pair<StationOrbitalPose, Boolean> {
            val safeDt = if (dtSec.isFinite()) dtSec.coerceIn(0.0f, MAX_FRAME_DT_SEC).toDouble() else 0.0
            val rFrom = sqrt(
                (fromPose.localPosX * fromPose.localPosX +
                    fromPose.localPosY * fromPose.localPosY +
                    fromPose.localPosZ * fromPose.localPosZ).toDouble(),
            ).coerceAtLeast(1.0)
            val rTo = sqrt(
                (targetRealPose.localPosX * targetRealPose.localPosX +
                    targetRealPose.localPosY * targetRealPose.localPosY +
                    targetRealPose.localPosZ * targetRealPose.localPosZ).toDouble(),
            ).coerceAtLeast(1.0)

            val ax = fromPose.localPosX / rFrom
            val ay = fromPose.localPosY / rFrom
            val az = fromPose.localPosZ / rFrom
            val bx = targetRealPose.localPosX / rTo
            val by = targetRealPose.localPosY / rTo
            val bz = targetRealPose.localPosZ / rTo

            val dot = (ax * bx + ay * by + az * bz).coerceIn(-1.0, 1.0)
            val omega = acos(dot)
            if (!omega.isFinite() || omega < SLERP_CONVERGENCE_RAD) {
                return targetRealPose to true
            }
            if (safeDt <= 0.0) {
                return fromPose to false
            }

            val expAlpha = 1.0 - exp(-safeDt / CONVERGENCE_TAU_SEC)
            val maxAlpha = (MAX_SLERP_RAD_PER_SEC * safeDt / omega).coerceAtMost(1.0)
            val alpha = minOf(expAlpha, maxAlpha).coerceIn(0.0, 1.0)
            if (omega * (1.0 - alpha) < SLERP_CONVERGENCE_RAD) {
                return targetRealPose to true
            }

            val sinOmega = sin(omega)
            val w0: Double
            val w1: Double
            if (sinOmega > 1.0e-6) {
                w0 = sin((1.0 - alpha) * omega) / sinOmega
                w1 = sin(alpha * omega) / sinOmega
            } else {
                w0 = 1.0 - alpha
                w1 = alpha
            }

            var ux = w0 * ax + w1 * bx
            var uy = w0 * ay + w1 * by
            var uz = w0 * az + w1 * bz
            val uLen = sqrt(ux * ux + uy * uy + uz * uz)
            if (uLen < 1.0e-9) {
                // Antipodal fallback: rotate in orbital plane defined by fromPose velocity.
                ux = ax * cosSmall(alpha * omega) + fromPose.localVelDirX * sin(alpha * omega)
                uy = ay * cosSmall(alpha * omega) + fromPose.localVelDirY * sin(alpha * omega)
                uz = az * cosSmall(alpha * omega) + fromPose.localVelDirZ * sin(alpha * omega)
            } else {
                ux /= uLen
                uy /= uLen
                uz /= uLen
            }

            val rBlended = rFrom + (rTo - rFrom) * alpha
            val px = (ux * rBlended).toFloat()
            val py = (uy * rBlended).toFloat()
            val pz = (uz * rBlended).toFloat()

            val vxRaw = (1.0 - alpha) * fromPose.localVelDirX + alpha * targetRealPose.localVelDirX
            val vyRaw = (1.0 - alpha) * fromPose.localVelDirY + alpha * targetRealPose.localVelDirY
            val vzRaw = (1.0 - alpha) * fromPose.localVelDirZ + alpha * targetRealPose.localVelDirZ
            val vel = Sgp4Propagator.orthogonalizeUnitVelocity(
                posX = px.toDouble(),
                posY = py.toDouble(),
                posZ = pz.toDouble(),
                velLocalX = vxRaw,
                velLocalY = vyRaw,
                velLocalZ = vzRaw,
            )

            val altKm = ((rBlended - 1.0) * Sgp4Propagator.EARTH_EQUATORIAL_RADIUS_KM).toFloat()
            val latDeg = Math.toDegrees(asin(uy.coerceIn(-1.0, 1.0))).toFloat()
            val lonEastDeg = Math.toDegrees(atan2(ux, uz)).toFloat()
            val sunlit = Sgp4Propagator.computeSunlitFactor(px, py, pz, sunLocalX, sunLocalY, sunLocalZ)

            return StationOrbitalPose(
                stationId = targetRealPose.stationId,
                localPosX = px,
                localPosY = py,
                localPosZ = pz,
                localVelDirX = vel[0],
                localVelDirY = vel[1],
                localVelDirZ = vel[2],
                latDeg = latDeg,
                lonEastDeg = lonEastDeg,
                altKm = altKm,
                sunlitFactor = sunlit,
            ) to false
        }

        private fun cosSmall(rad: Double): Double = kotlin.math.cos(rad)
    }
}

/**
 * Production [OrbitalPropagatorEngine] implementation creating isolated per-`Engine` SGP4 sessions.
 */
object Sgp4OrbitalPropagatorEngine : OrbitalPropagatorEngine {

    override fun createEngineSession(): OrbitalEngineSession = Sgp4OrbitalEngineSession()
}

private class Sgp4OrbitalEngineSession : OrbitalEngineSession {

    private val timeAccumulator = OrbitalTimeAccumulator()

    private var cachedIssRecord: TleRecord? = null
    private var cachedIssElements: Sgp4Elements? = null
    private var cachedTiangongRecord: TleRecord? = null
    private var cachedTiangongElements: Sgp4Elements? = null

    private var slerpIssPose: StationOrbitalPose? = null
    private var slerpTiangongPose: StationOrbitalPose? = null
    private var wasAccelerated: Boolean = false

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
    ): List<StationOrbitalPose> {
        if ((!showIss && !showTiangong) || tleSet.isEmpty) return emptyList()

        val safeSpeed = if (speedMultiplier.isFinite()) speedMultiplier.coerceIn(1.0f, 10.0f) else 1.0f
        val isAccelerated = safeSpeed.toDouble() > OrbitalTimeAccumulator.REALTIME_SPEED_EPSILON

        val issElements = if (showIss) resolveIssElements(tleSet.iss) else null
        val tiangongElements = if (showTiangong) resolveTiangongElements(tleSet.tiangong) else null

        if (isAccelerated) {
            wasAccelerated = true
            val effectiveUtcMs = timeAccumulator.advance(realUtcMillis, dtSec, safeSpeed)
            val result = ArrayList<StationOrbitalPose>(2)
            if (issElements != null) {
                Sgp4Propagator.propagateToEarthLocal(
                    issElements, effectiveUtcMs, sunLocalX, sunLocalY, sunLocalZ,
                )?.let {
                    slerpIssPose = it
                    result.add(it)
                }
            } else {
                slerpIssPose = null
            }
            if (tiangongElements != null) {
                Sgp4Propagator.propagateToEarthLocal(
                    tiangongElements, effectiveUtcMs, sunLocalX, sunLocalY, sunLocalZ,
                )?.let {
                    slerpTiangongPose = it
                    result.add(it)
                }
            } else {
                slerpTiangongPose = null
            }
            return result
        }

        // Real-time 1x mode: if returning from >1x, slerp 3D sphere pose directly to realUtcMillis.
        val result = ArrayList<StationOrbitalPose>(2)
        var allConverged = true

        if (issElements != null) {
            val realPose = Sgp4Propagator.propagateToEarthLocal(
                issElements, realUtcMillis, sunLocalX, sunLocalY, sunLocalZ,
            )
            if (realPose != null) {
                val prev = if (wasAccelerated) slerpIssPose else null
                if (prev != null) {
                    val (blended, done) = OrbitalTimeAccumulator.slerpTowardRealPose(
                        prev, realPose, dtSec, sunLocalX, sunLocalY, sunLocalZ,
                    )
                    slerpIssPose = if (done) null else blended
                    if (!done) allConverged = false
                    result.add(blended)
                } else {
                    result.add(realPose)
                }
            }
        } else {
            slerpIssPose = null
        }

        if (tiangongElements != null) {
            val realPose = Sgp4Propagator.propagateToEarthLocal(
                tiangongElements, realUtcMillis, sunLocalX, sunLocalY, sunLocalZ,
            )
            if (realPose != null) {
                val prev = if (wasAccelerated) slerpTiangongPose else null
                if (prev != null) {
                    val (blended, done) = OrbitalTimeAccumulator.slerpTowardRealPose(
                        prev, realPose, dtSec, sunLocalX, sunLocalY, sunLocalZ,
                    )
                    slerpTiangongPose = if (done) null else blended
                    if (!done) allConverged = false
                    result.add(blended)
                } else {
                    result.add(realPose)
                }
            }
        } else {
            slerpTiangongPose = null
        }

        if (wasAccelerated && allConverged) {
            wasAccelerated = false
            slerpIssPose = null
            slerpTiangongPose = null
            timeAccumulator.reset()
        }
        return result
    }

    override fun reset() {
        timeAccumulator.reset()
        slerpIssPose = null
        slerpTiangongPose = null
        wasAccelerated = false
    }

    private fun resolveIssElements(record: TleRecord?): Sgp4Elements? {
        if (record == null) {
            cachedIssRecord = null
            cachedIssElements = null
            return null
        }
        val prev = cachedIssRecord
        if (prev != null && prev.line1 == record.line1 && prev.line2 == record.line2) {
            return cachedIssElements
        }
        cachedIssRecord = record
        return Sgp4Elements.fromTle(record).also { cachedIssElements = it }
    }

    private fun resolveTiangongElements(record: TleRecord?): Sgp4Elements? {
        if (record == null) {
            cachedTiangongRecord = null
            cachedTiangongElements = null
            return null
        }
        val prev = cachedTiangongRecord
        if (prev != null && prev.line1 == record.line1 && prev.line2 == record.line2) {
            return cachedTiangongElements
        }
        cachedTiangongRecord = record
        return Sgp4Elements.fromTle(record).also { cachedTiangongElements = it }
    }
}
