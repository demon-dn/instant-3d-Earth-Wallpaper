package com.ecosystem.earthwallpaper.clouds

import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/** Origin of the spatial probability table used by [LightningSystem]. */
enum class LightningFieldSourceKind {
    SATELLITE_RASTER,
    PROCEDURAL_FBM,
    FALLBACK_TROPICAL,
    EMPTY,
}

/**
 * Spatial probability distribution over an equirectangular cloud grid backed by Vose's Alias
 * Method for `O(1)` importance sampling without per-frame allocations.
 *
 * Every cell weight includes solid-angle (`cos(lat)`) correction and a latitude storm-belt mask
 * so flashes stay distributed across real tropical/mid-latitude cloud cores instead of piling up
 * near the poles.
 */
class LightningField(
    val width: Int,
    val height: Int,
    val totalWeight: Double,
    val cellNormalizedIntensity: FloatArray,
    private val prob: FloatArray,
    private val alias: IntArray,
    val sourceKind: LightningFieldSourceKind,
) {
    val size: Int
        get() = prob.size

    val isEmpty: Boolean
        get() = totalWeight <= 0.0 || width <= 0 || height <= 0 || prob.isEmpty()

    /**
     * Draws one grid cell index in `O(1)` using two independent uniform variates `u1, u2 in [0, 1)`.
     * Returns `-1` when this field has zero total weight.
     */
    fun sampleCell(u1: Double, u2: Double): Int {
        val n = prob.size
        if (totalWeight <= 0.0 || n == 0) return -1
        val s1 = if (u1.isFinite()) u1.coerceIn(0.0, MAX_UNIT_OPEN) else 0.0
        val s2 = if (u2.isFinite()) u2.coerceIn(0.0, 1.0) else 0.0
        val k = (s1 * n).toInt().coerceIn(0, n - 1)
        return if (s2 < prob[k].toDouble()) k else alias[k]
    }

    companion object {
        const val SATELLITE_GRID_WIDTH: Int = 128
        const val SATELLITE_GRID_HEIGHT: Int = 64
        const val PROCEDURAL_GRID_WIDTH: Int = 64
        const val PROCEDURAL_GRID_HEIGHT: Int = 32
        const val FALLBACK_GRID_WIDTH: Int = 64
        const val FALLBACK_GRID_HEIGHT: Int = 32

        private const val MIN_TOTAL_WEIGHT: Double = 1e-9
        private const val MAX_UNIT_OPEN: Double = 0.9999999
        private const val FBM_GAIN: Float = 2.2f
        private const val INV_24_BIT: Float = 1.0f / 16_777_215.0f

        val EMPTY: LightningField = LightningField(
            width = 0,
            height = 0,
            totalWeight = 0.0,
            cellNormalizedIntensity = FloatArray(0),
            prob = FloatArray(0),
            alias = IntArray(0),
            sourceKind = LightningFieldSourceKind.EMPTY,
        )

        /**
         * Builds a Vose Alias table from non-negative cell [weights] using pre-allocated `IntArray`
         * stacks (zero boxed collections). Zero-weight cells are mathematically guaranteed never to
         * be returned by [sampleCell].
         */
        fun buildFromWeights(
            width: Int,
            height: Int,
            weights: DoubleArray,
            rawIntensities: FloatArray,
            sourceKind: LightningFieldSourceKind,
        ): LightningField {
            if (width <= 0 || height <= 0) return EMPTY
            val n = width * height
            if (weights.size != n || rawIntensities.size != n) return EMPTY

            var sum = 0.0
            var maxWeight = 0.0
            var maxWeightCell = -1
            for (k in 0 until n) {
                val w = weights[k]
                if (w.isFinite() && w > 0.0) {
                    sum += w
                    if (w > maxWeight) {
                        maxWeight = w
                        maxWeightCell = k
                    }
                }
            }
            if (!sum.isFinite() || sum <= MIN_TOTAL_WEIGHT || maxWeightCell < 0) {
                return EMPTY
            }

            val scaled = DoubleArray(n)
            val normIntensities = FloatArray(n)
            val prob = FloatArray(n)
            val alias = IntArray(n)
            val small = IntArray(n)
            val large = IntArray(n)
            var smallTop = 0
            var largeTop = 0
            val scaleFactor = n.toDouble() / sum

            // First pass: enqueue positive-weight cells; push zero-weight cells last so they are
            // popped first from the LIFO stack and never linger in `small` under FP rounding.
            for (k in 0 until n) {
                val rawI = rawIntensities[k]
                normIntensities[k] = if (rawI.isFinite()) rawI.coerceIn(0f, 1f) else 0f
                val w = weights[k]
                if (w.isFinite() && w > 0.0) {
                    val s = w * scaleFactor
                    scaled[k] = s
                    if (s < 1.0) {
                        small[smallTop++] = k
                    } else {
                        large[largeTop++] = k
                    }
                }
            }
            for (k in 0 until n) {
                val w = weights[k]
                if (!w.isFinite() || w <= 0.0) {
                    scaled[k] = 0.0
                    small[smallTop++] = k
                }
            }

            while (smallTop > 0 && largeTop > 0) {
                val l = small[--smallTop]
                val g = large[--largeTop]
                val wL = weights[l]
                prob[l] = if (wL.isFinite() && wL > 0.0) scaled[l].toFloat().coerceIn(0f, 1f) else 0f
                alias[l] = g
                val nextG = (scaled[g] + scaled[l]) - 1.0
                scaled[g] = nextG
                if (nextG < 1.0) {
                    small[smallTop++] = g
                } else {
                    large[largeTop++] = g
                }
            }

            while (largeTop > 0) {
                val i = large[--largeTop]
                prob[i] = 1.0f
                alias[i] = i
            }
            while (smallTop > 0) {
                val i = small[--smallTop]
                val wI = weights[i]
                if (wI.isFinite() && wI > 0.0) {
                    prob[i] = 1.0f
                    alias[i] = i
                } else {
                    prob[i] = 0.0f
                    alias[i] = maxWeightCell
                }
            }

            return LightningField(
                width = width,
                height = height,
                totalWeight = sum,
                cellNormalizedIntensity = normIntensities,
                prob = prob,
                alias = alias,
                sourceKind = sourceKind,
            )
        }

        /**
         * Builds a `128 x 64` storm-activity distribution from a decoded satellite `GL_R8` cloud
         * raster without mutating [frame]'s `ByteBuffer` position or limit.
         */
        fun buildFromSatellite(
            frame: CloudLuminanceFrame,
            coverage: Float,
        ): LightningField {
            val srcW = frame.width
            val srcH = frame.height
            val buf = frame.luminanceBuffer
            if (srcW <= 0 || srcH <= 0 || buf.limit() < srcW * srcH) {
                return EMPTY
            }

            val c = (if (coverage.isFinite()) coverage else WallpaperConfig.DEFAULT_CLOUD_COVERAGE)
                .coerceIn(0f, 1f)
            val exponent = lerp(1.65f, 0.55f, c)

            val gridW = SATELLITE_GRID_WIDTH
            val gridH = SATELLITE_GRID_HEIGHT
            val n = gridW * gridH
            val weights = DoubleArray(n)
            val rawIntensities = FloatArray(n)

            for (gy in 0 until gridH) {
                val vTex = (gy + 0.5) / gridH.toDouble()
                val lat = (0.5 - vTex) * PI
                val absSinLat = abs(sin(lat))
                val cosLat = cos(lat).coerceAtLeast(0.0)
                val latGate = 1.0 - smoothstep(0.68, 0.88, absSinLat)
                val latFactor = latGate * cosLat

                val y0 = (((gy + 0.25) / gridH.toDouble()) * srcH).toInt().coerceIn(0, srcH - 1)
                val y1 = (((gy + 0.75) / gridH.toDouble()) * srcH).toInt().coerceIn(0, srcH - 1)
                val row0 = y0 * srcW
                val row1 = y1 * srcW
                val outRow = gy * gridW

                if (latFactor <= 0.0) continue

                for (gx in 0 until gridW) {
                    val x0 = (((gx + 0.25) / gridW.toDouble()) * srcW).toInt().coerceIn(0, srcW - 1)
                    val x1 = (((gx + 0.75) / gridW.toDouble()) * srcW).toInt().coerceIn(0, srcW - 1)
                    val avgByte = (
                        (buf.get(row0 + x0).toInt() and 0xFF) +
                            (buf.get(row0 + x1).toInt() and 0xFF) +
                            (buf.get(row1 + x0).toInt() and 0xFF) +
                            (buf.get(row1 + x1).toInt() and 0xFF)
                        ) * 0.25f

                    val rawNorm = avgByte / 255.0f
                    val shaped = rawNorm.coerceAtLeast(1e-4f).pow(exponent)
                    val density = smoothstep(0.08f, 0.86f, shaped)
                    val stormCore = smoothstep(0.54f, 0.92f, density)
                    val idx = outRow + gx
                    rawIntensities[idx] = stormCore
                    if (stormCore > 0f) {
                        val sc = stormCore.toDouble()
                        weights[idx] = (sc * sc) * latFactor
                    }
                }
            }

            return buildFromWeights(
                width = gridW,
                height = gridH,
                weights = weights,
                rawIntensities = rawIntensities,
                sourceKind = LightningFieldSourceKind.SATELLITE_RASTER,
            )
        }

        /**
         * Builds a `64 x 32` storm-activity distribution from an exact CPU port of the 3D FBM
         * procedural cloud noise (`pcg3d`, `gradNoise3`, `fbm3`, `cloudWarp`, `cloudField`,
         * `coverageDensity`) used by `clouds_procedural.frag` and `earth.frag`.
         */
        fun buildFromProcedural(
            morphTimeSec: Float,
            coverage: Float,
        ): LightningField {
            val morph = if (morphTimeSec.isFinite()) morphTimeSec else 0f
            val safeCoverage = (if (coverage.isFinite()) coverage else WallpaperConfig.DEFAULT_CLOUD_COVERAGE)
                .coerceIn(0.10f, 0.92f)
            val threshold = 1.0f - safeCoverage
            val edge0 = threshold - 0.18f
            val edge1 = threshold + 0.26f

            val gridW = PROCEDURAL_GRID_WIDTH
            val gridH = PROCEDURAL_GRID_HEIGHT
            val n = gridW * gridH
            val weights = DoubleArray(n)
            val rawIntensities = FloatArray(n)

            for (gy in 0 until gridH) {
                val v = (gy + 0.5) / gridH.toDouble()
                val lat = (0.5 - v) * PI
                val absSinLat = abs(sin(lat))
                val cosLat = cos(lat).coerceAtLeast(0.0)
                val latGate = 1.0 - smoothstep(0.68, 0.88, absSinLat)
                val latFactor = latGate * cosLat
                if (latFactor <= 0.0) continue

                val phi = PI * v
                val sinPhi = sin(phi)
                val py = cos(phi).toFloat()
                val outRow = gy * gridW

                for (gx in 0 until gridW) {
                    val u = (gx + 0.5) / gridW.toDouble()
                    val lambda = (u - 0.5) * (2.0 * PI)
                    val px = (sinPhi * sin(lambda)).toFloat()
                    val pz = (sinPhi * cos(lambda)).toFloat()

                    val wpx = px * 2.35f
                    val wpy = py * 2.35f
                    val wpz = pz * 2.35f
                    val qx = fbm3(wpx, wpy + morph, wpz, 2)
                    val qy = fbm3(wpx + 4.1f, wpy - morph * 0.8f, wpz + 1.7f, 2)
                    val qz = fbm3(wpx - 2.3f, wpy + 3.1f, wpz + morph * 0.6f, 2)

                    val field = fbm3(
                        px * 3.6f + 1.15f * (qx - 0.5f),
                        py * 3.6f + 1.15f * (qy - 0.5f),
                        pz * 3.6f + 1.15f * (qz - 0.5f),
                        3,
                    )
                    val density = smoothstep(edge0, edge1, field)
                    val stormCore = smoothstep(0.54f, 0.92f, density)
                    val idx = outRow + gx
                    rawIntensities[idx] = stormCore
                    if (stormCore > 0f) {
                        val sc = stormCore.toDouble()
                        weights[idx] = (sc * sc) * latFactor
                    }
                }
            }

            return buildFromWeights(
                width = gridW,
                height = gridH,
                weights = weights,
                rawIntensities = rawIntensities,
                sourceKind = LightningFieldSourceKind.PROCEDURAL_FBM,
            )
        }

        /**
         * Builds the optional `64 x 32` tropical/subtropical fallback field used only when
         * `cloudLightningFallbackRandomEnabled == true` and no valid cloud data is available.
         * Upper cutoff `0.80` (`~53.1 deg`) guarantees even sub-cell jitter stays strictly `< 55 deg`.
         */
        fun buildFallbackTropical(): LightningField {
            val gridW = FALLBACK_GRID_WIDTH
            val gridH = FALLBACK_GRID_HEIGHT
            val n = gridW * gridH
            val weights = DoubleArray(n)
            val rawIntensities = FloatArray(n)

            for (gy in 0 until gridH) {
                val v = (gy + 0.5) / gridH.toDouble()
                val lat = (0.5 - v) * PI
                val absSinLat = abs(sin(lat))
                val cosLat = cos(lat).coerceAtLeast(0.0)
                val latGate = 1.0 - smoothstep(0.55, 0.80, absSinLat)
                if (latGate <= 0.0 || cosLat <= 0.0) continue

                val weight = latGate * cosLat
                val intensity = latGate.toFloat()
                val outRow = gy * gridW
                for (gx in 0 until gridW) {
                    val idx = outRow + gx
                    weights[idx] = weight
                    rawIntensities[idx] = intensity
                }
            }

            return buildFromWeights(
                width = gridW,
                height = gridH,
                weights = weights,
                rawIntensities = rawIntensities,
                sourceKind = LightningFieldSourceKind.FALLBACK_TROPICAL,
            )
        }

        /**
         * Irwin-Hall bell-shaped sub-cell jitter (average of 3 uniform variates, clamped to
         * `[0.04, 0.96]`): denser toward cell center, zero transcendentals, zero NaN risk.
         */
        fun irwinHallJitter(r1: Double, r2: Double, r3: Double): Double {
            val a = if (r1.isFinite()) r1.coerceIn(0.0, 1.0) else 0.5
            val b = if (r2.isFinite()) r2.coerceIn(0.0, 1.0) else 0.5
            val c = if (r3.isFinite()) r3.coerceIn(0.0, 1.0) else 0.5
            return ((a + b + c) / 3.0).coerceIn(0.04, 0.96)
        }

        // Exact integer port of GLSL `pcg3d` + `dot(hash33(i) * 2 - 1, d)` with zero allocations.
        private fun hashGradDot(
            ix: Int,
            iy: Int,
            iz: Int,
            dx: Float,
            dy: Float,
            dz: Float,
        ): Float {
            var vx = ix * 1664525 + 1013904223
            var vy = iy * 1664525 + 1013904223
            var vz = iz * 1664525 + 1013904223
            vx += vy * vz
            vy += vz * vx
            vz += vx * vy
            vx = vx xor (vx ushr 16)
            vy = vy xor (vy ushr 16)
            vz = vz xor (vz ushr 16)
            vx += vy * vz
            vy += vz * vx
            vz += vx * vy
            val gx = (vx ushr 8) * INV_24_BIT * 2.0f - 1.0f
            val gy = (vy ushr 8) * INV_24_BIT * 2.0f - 1.0f
            val gz = (vz ushr 8) * INV_24_BIT * 2.0f - 1.0f
            return gx * dx + gy * dy + gz * dz
        }

        private fun gradNoise3(px: Float, py: Float, pz: Float): Float {
            val cx = floor(px)
            val cy = floor(py)
            val cz = floor(pz)
            val ix = cx.toInt()
            val iy = cy.toInt()
            val iz = cz.toInt()
            val fx = px - cx
            val fy = py - cy
            val fz = pz - cz
            val ux = fx * fx * fx * (fx * (fx * 6.0f - 15.0f) + 10.0f)
            val uy = fy * fy * fy * (fy * (fy * 6.0f - 15.0f) + 10.0f)
            val uz = fz * fz * fz * (fz * (fz * 6.0f - 15.0f) + 10.0f)

            val n000 = hashGradDot(ix, iy, iz, fx, fy, fz)
            val n100 = hashGradDot(ix + 1, iy, iz, fx - 1.0f, fy, fz)
            val n010 = hashGradDot(ix, iy + 1, iz, fx, fy - 1.0f, fz)
            val n110 = hashGradDot(ix + 1, iy + 1, iz, fx - 1.0f, fy - 1.0f, fz)
            val n001 = hashGradDot(ix, iy, iz + 1, fx, fy, fz - 1.0f)
            val n101 = hashGradDot(ix + 1, iy, iz + 1, fx - 1.0f, fy, fz - 1.0f)
            val n011 = hashGradDot(ix, iy + 1, iz + 1, fx, fy - 1.0f, fz - 1.0f)
            val n111 = hashGradDot(ix + 1, iy + 1, iz + 1, fx - 1.0f, fy - 1.0f, fz - 1.0f)

            val x00 = n000 + (n100 - n000) * ux
            val x10 = n010 + (n110 - n010) * ux
            val x01 = n001 + (n101 - n001) * ux
            val x11 = n011 + (n111 - n011) * ux
            val y0 = x00 + (x10 - x00) * uy
            val y1 = x01 + (x11 - x01) * uy
            return y0 + (y1 - y0) * uz
        }

        internal fun fbm3(px: Float, py: Float, pz: Float, octaves: Int): Float {
            var x = px
            var y = py
            var z = pz
            var sum = 0.0f
            var amp = 0.5f
            var norm = 0.0f
            val clampedOct = octaves.coerceIn(1, 6)
            for (k in 0 until clampedOct) {
                sum += amp * gradNoise3(x, y, z)
                norm += amp
                x = x * 2.03f + 1.7f
                y = y * 2.03f - 3.1f
                z = z * 2.03f + 2.3f
                amp *= 0.5f
            }
            return (0.5f + FBM_GAIN * sum / norm.coerceAtLeast(1e-4f)).coerceIn(0.0f, 1.0f)
        }

        internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
            val span = edge1 - edge0
            if (span <= 0f) return if (x >= edge1) 1f else 0f
            val t = ((x - edge0) / span).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        internal fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
            val span = edge1 - edge0
            if (span <= 0.0) return if (x >= edge1) 1.0 else 0.0
            val t = ((x - edge0) / span).coerceIn(0.0, 1.0)
            return t * t * (3.0 - 2.0 * t)
        }

        internal fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    }
}
