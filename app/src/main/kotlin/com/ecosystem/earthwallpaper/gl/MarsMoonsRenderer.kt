package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import android.opengl.Matrix
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure (GL-free, JVM-testable) math and mesh builders for Phobos & Deimos:
 * - Irregular triaxial deformed meshes with Stickney crater concavity on Phobos.
 * - Hypertrophied angular radius calculation preserving real orbital distances.
 * - 1.25x foreground parallax constant relative to Mars (1.00x) and stars (0.28x).
 */
object MarsMoonsGeometry {
    const val MOON_PARALLAX_FACTOR: Float = 1.25f
    const val MARS_PARALLAX_FACTOR: Float = 1.00f
    const val STAR_PARALLAX_FACTOR: Float = EarthCompositeGeometry.STAR_PARALLAX_FACTOR

    const val DEFAULT_STACKS: Int = 24
    const val DEFAULT_SLICES: Int = 48
    const val ORBIT_SEGMENTS: Int = 128

    // Phobos (26.8 x 22.4 x 18.4 km) -> 1.00 : 0.87 : 0.70 (normalized rounded ratio)
    const val PHOBOS_AXIS_X: Float = 1.00f
    const val PHOBOS_AXIS_Y: Float = 0.87f
    const val PHOBOS_AXIS_Z: Float = 0.70f

    // Deimos (15.0 x 12.2 x 10.4 km) -> 1.00 : 0.78 : 0.65
    const val DEIMOS_AXIS_X: Float = 1.00f
    const val DEIMOS_AXIS_Y: Float = 0.78f
    const val DEIMOS_AXIS_Z: Float = 0.65f

    const val BASE_PEBBLE_BOOST: Float = 14.0f
    const val MIN_ANGULAR_PX: Float = 12.0f
    const val MIN_BASE_WORLD_RADIUS: Float = 0.042f
    const val MAX_BASE_WORLD_RADIUS: Float = 0.095f

    /**
     * Converts a desired minimum screen-space radius in pixels to a world-space radius at
     * [distToCam] under perspective vertical half-tangent [tanHalfFovY].
     */
    fun minAngularWorldRadius(
        distToCam: Float,
        viewportHeight: Int,
        minPx: Float = MIN_ANGULAR_PX,
        tanHalfFovY: Float = 0.40402623f, // tan(22 deg)
    ): Float {
        if (!distToCam.isFinite() || distToCam <= 0.01f) return MIN_BASE_WORLD_RADIUS
        if (viewportHeight <= 0 || !minPx.isFinite() || minPx <= 0f) return 0f
        if (!tanHalfFovY.isFinite() || tanHalfFovY <= 0.01f) return 0f
        return (minPx / viewportHeight.toFloat()) * 2.0f * distToCam * tanHalfFovY
    }

    /**
     * Computes hypertrophied moon world radius:
     * `clamp(max(physicalRadius * basePebbleBoost, minAngularWorldRadius(...)), minWorldR, maxWorldR) * scaleMultiplier`.
     */
    fun computeHypertrophiedRadius(
        physicalRadius: Float,
        distToCam: Float,
        viewportHeight: Int,
        scaleMultiplier: Float,
        minPx: Float = MIN_ANGULAR_PX,
        tanHalfFovY: Float = 0.40402623f,
        basePebbleBoost: Float = BASE_PEBBLE_BOOST,
        minWorldR: Float = MIN_BASE_WORLD_RADIUS,
        maxWorldR: Float = MAX_BASE_WORLD_RADIUS,
    ): Float {
        val safePhys = if (physicalRadius.isFinite() && physicalRadius > 0f) physicalRadius else 0.002f
        val safeScale = if (scaleMultiplier.isFinite()) {
            scaleMultiplier.coerceIn(WallpaperConfig.MIN_MARS_MOONS_SCALE, WallpaperConfig.MAX_MARS_MOONS_SCALE)
        } else {
            WallpaperConfig.DEFAULT_MARS_MOONS_SCALE
        }
        val minAng = minAngularWorldRadius(
            distToCam = distToCam,
            viewportHeight = viewportHeight,
            minPx = minPx,
            tanHalfFovY = tanHalfFovY,
        )
        val baseRadius = max(safePhys * basePebbleBoost, minAng).coerceIn(minWorldR, maxWorldR)
        return baseRadius * safeScale
    }

    /**
     * Builds an irregular triaxial potato/pebble mesh matching [SphereMesh]'s 11-float vertex layout.
     */
    fun buildTriaxialMoonGeometry(
        axisX: Float,
        axisY: Float,
        axisZ: Float,
        includeStickneyCrater: Boolean,
        stacks: Int = DEFAULT_STACKS,
        slices: Int = DEFAULT_SLICES,
    ): SphereGeometry {
        val base = buildSphereGeometry(stacks = stacks, slices = slices)
        val verts = base.vertices.copyOf()
        val stride = SphereMesh.FLOATS_PER_VERTEX
        val vertCount = base.vertexCount

        // Stickney crater center direction on Phobos (sub-Mars leading hemisphere).
        val stX = 0.62f
        val stY = 0.14f
        val stZ = 0.77f
        val stLen = sqrt(stX * stX + stY * stY + stZ * stZ)
        val scx = stX / stLen
        val scy = stY / stLen
        val scz = stZ / stLen

        for (i in 0 until vertCount) {
            val baseIdx = i * stride
            val nx = verts[baseIdx]
            val ny = verts[baseIdx + 1]
            val nz = verts[baseIdx + 2]

            // Deterministic low-frequency rocky lumps (no sin-hash RNG, strictly smooth).
            val lump1 = 0.055f * sin(nx * 3.1f + 0.4f) * cos(ny * 2.7f - 0.3f)
            val lump2 = 0.038f * sin(nz * 4.3f - nx * 2.2f + 1.1f)
            val lump3 = 0.024f * cos(ny * 5.1f + nz * 3.6f - 0.7f)
            val lumpScale = if (includeStickneyCrater) 1.0f else 0.55f
            var radial = 1.0f + (lump1 + lump2 + lump3) * lumpScale

            if (includeStickneyCrater) {
                val dotStickney = (nx * scx + ny * scy + nz * scz).coerceIn(-1f, 1f)
                val distSq = (1f - dotStickney) * 2f // chord^2 on unit sphere
                // Concave crater bowl + gentle raised ejecta rim
                val bowl = exp(-distSq / 0.105f) * 0.21f
                val rim = exp(-((distSq - 0.21f) * (distSq - 0.21f)) / 0.012f) * 0.045f
                radial += rim - bowl
            }

            verts[baseIdx] = nx * axisX * radial
            verts[baseIdx + 1] = ny * axisY * radial
            verts[baseIdx + 2] = nz * axisZ * radial
        }

        // Recompute smooth vertex normals from deformed triangle faces.
        val accumNx = FloatArray(vertCount)
        val accumNy = FloatArray(vertCount)
        val accumNz = FloatArray(vertCount)
        val indices = base.indices
        var i = 0
        while (i + 2 < indices.size) {
            val i0 = indices[i].toInt() and 0xFFFF
            val i1 = indices[i + 1].toInt() and 0xFFFF
            val i2 = indices[i + 2].toInt() and 0xFFFF

            val p0 = i0 * stride
            val p1 = i1 * stride
            val p2 = i2 * stride

            val e1x = verts[p1] - verts[p0]
            val e1y = verts[p1 + 1] - verts[p0 + 1]
            val e1z = verts[p1 + 2] - verts[p0 + 2]

            val e2x = verts[p2] - verts[p0]
            val e2y = verts[p2 + 1] - verts[p0 + 1]
            val e2z = verts[p2 + 2] - verts[p0 + 2]

            val fx = e1y * e2z - e1z * e2y
            val fy = e1z * e2x - e1x * e2z
            val fz = e1x * e2y - e1y * e2x

            accumNx[i0] += fx; accumNy[i0] += fy; accumNz[i0] += fz
            accumNx[i1] += fx; accumNy[i1] += fy; accumNz[i1] += fz
            accumNx[i2] += fx; accumNy[i2] += fy; accumNz[i2] += fz
            i += 3
        }

        for (v in 0 until vertCount) {
            val baseIdx = v * stride
            val nx = accumNx[v]
            val ny = accumNy[v]
            val nz = accumNz[v]
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len > 1e-6f && len.isFinite()) {
                verts[baseIdx + 3] = nx / len
                verts[baseIdx + 4] = ny / len
                verts[baseIdx + 5] = nz / len
            } else {
                // Fallback to radial outward direction at poles
                val px = verts[baseIdx]
                val py = verts[baseIdx + 1]
                val pz = verts[baseIdx + 2]
                val pLen = sqrt(px * px + py * py + pz * pz).coerceAtLeast(1e-6f)
                verts[baseIdx + 3] = px / pLen
                verts[baseIdx + 4] = py / pLen
                verts[baseIdx + 5] = pz / pLen
            }
        }

        return SphereGeometry(
            vertices = verts,
            indices = indices,
            vertexCount = vertCount,
            indexCount = base.indexCount,
        )
    }

    /**
     * Generates [segments] XYZ positions along an inclined circular Mars-centered orbit ring.
     */
    fun buildOrbitLoopVertices(
        semiMajorMarsRadii: Float,
        inclinationRad: Float,
        nodeRad: Float,
        segments: Int = ORBIT_SEGMENTS,
    ): FloatArray {
        val out = FloatArray(segments * 3)
        val r = if (semiMajorMarsRadii.isFinite() && semiMajorMarsRadii > 0f) semiMajorMarsRadii else 2.76f
        val inc = if (inclinationRad.isFinite()) inclinationRad.toDouble() else 0.0
        val node = if (nodeRad.isFinite()) nodeRad.toDouble() else 0.0
        val cosI = cos(inc)
        val sinI = sin(inc)
        val cosN = cos(node)
        val sinN = sin(node)

        for (k in 0 until segments) {
            val theta = (2.0 * PI * k.toDouble()) / segments.toDouble()
            val xOrb = r * cos(theta)
            val zOrb = r * sin(theta)

            // Tilt orbit around X axis by inclination, then rotate around Y by ascending node.
            val yTilted = zOrb * sinI
            val zTilted = zOrb * cosI

            val x = xOrb * cosN + zTilted * sinN
            val z = -xOrb * sinN + zTilted * cosN

            val idx = k * 3
            out[idx] = x.toFloat()
            out[idx + 1] = yTilted.toFloat()
            out[idx + 2] = z.toFloat()
        }
        return out
    }
}

/**
 * Renders irregular cratered 3D moons Phobos and Deimos on real Mars-centered orbital radii
 * with foreground 1.25x parallax, configurable angular hypertrophy, optional `GL_LINE_LOOP`
 * orbit rings, and localized RU/EN HUD labels via [GlLabelAtlas].
 */
class MarsMoonsRenderer(
    context: Context,
) {
    private val appContext: Context = context.applicationContext

    private companion object {
        val IDENTITY_MATRIX = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
    }

    private var moonProgram: ShaderProgram? = null
    private var orbitProgram: ShaderProgram? = null
    private var labelProgram: ShaderProgram? = null

    private var phobosMesh: GlIndexedMesh? = null
    private var deimosMesh: GlIndexedMesh? = null
    private var phobosOrbitVao: Int = 0
    private var phobosOrbitVbo: Int = 0
    private var deimosOrbitVao: Int = 0
    private var deimosOrbitVbo: Int = 0
    private var lastPhobosOrbitSig: Int = 0
    private var lastDeimosOrbitSig: Int = 0

    private var labelQuadVao: Int = 0
    private var labelQuadVbo: Int = 0
    private val labelAtlas = GlLabelAtlas()

    private var initialized: Boolean = false

    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val orbitMvpMatrix = FloatArray(16)
    private val clipTmp = FloatArray(4)

    fun draw(
        frame: WallpaperFrameContext,
        moonViewMatrix: FloatArray,
        moonProjMatrix: FloatArray,
        moonViewProjMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        tanHalfFovY: Float,
        marsCenterX: Float = 0f,
        marsCenterY: Float = 0f,
        marsCenterZ: Float = 0f,
    ) {
        val config = frame.config
        if (!config.marsMoonsEnabled) {
            if (initialized) {
                release(contextLost = false)
            }
            return
        }
        if (viewportWidth <= 0 || viewportHeight <= 0) return

        ensureResourcesLoaded()
        val mProg = moonProgram ?: return
        val marsState = frame.celestial.marsState
        val (sunX, sunY, sunZ) = normalizeVec3(marsState.sunDirX, marsState.sunDirY, marsState.sunDirZ, 0.85f, 0.25f, 0.46f)

        // 1. Optional orbit rings (drawn with depth test ON against Mars, depth write OFF)
        if (config.marsOrbitLinesEnabled) {
            val oProg = orbitProgram
            if (oProg != null) {
                drawOrbitLines(oProg, moonViewProjMatrix, marsState.phobos, marsState.deimos)
            }
        }

        // 2. Solid irregular triaxial moon meshes (depth test & write ON)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glDisable(GLES30.GL_BLEND)

        mProg.use()
        mProg.setVec3("uSunDir", sunX, sunY, sunZ)
        mProg.setVec3("uCameraPos", camX, camY, camZ)

        phobosMesh?.let { mesh ->
            val ph = marsState.phobos
            val dist = distance3(ph.posMarsRadiiX, ph.posMarsRadiiY, ph.posMarsRadiiZ, camX, camY, camZ)
            val radius = MarsMoonsGeometry.computeHypertrophiedRadius(
                physicalRadius = ph.meanRadiusMarsRadii,
                distToCam = dist,
                viewportHeight = viewportHeight,
                scaleMultiplier = config.marsMoonsScaleMultiplier,
                tanHalfFovY = tanHalfFovY,
            )
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, ph.posMarsRadiiX, ph.posMarsRadiiY, ph.posMarsRadiiZ)
            Matrix.rotateM(modelMatrix, 0, Math.toDegrees(sanitizeFinite(ph.spinAngleRad).toDouble()).toFloat(), 0f, 1f, 0f)
            Matrix.scaleM(modelMatrix, 0, radius, radius, radius)
            Matrix.multiplyMM(mvpMatrix, 0, moonViewProjMatrix, 0, modelMatrix, 0)

            mProg.setMat4("uMvpMatrix", mvpMatrix)
            mProg.setMat4("uModelMatrix", modelMatrix)
            // Carbonaceous dark regolith #6E6259
            mProg.setVec3("uBaseColor", 0.431f, 0.384f, 0.349f)
            mProg.setFloat("uCraterStrength", 1.0f)
            mProg.setFloat("uRoughness", 0.88f)
            mesh.draw()
        }

        deimosMesh?.let { mesh ->
            val dm = marsState.deimos
            val dist = distance3(dm.posMarsRadiiX, dm.posMarsRadiiY, dm.posMarsRadiiZ, camX, camY, camZ)
            val radius = MarsMoonsGeometry.computeHypertrophiedRadius(
                physicalRadius = dm.meanRadiusMarsRadii,
                distToCam = dist,
                viewportHeight = viewportHeight,
                scaleMultiplier = config.marsMoonsScaleMultiplier,
                tanHalfFovY = tanHalfFovY,
            )
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, dm.posMarsRadiiX, dm.posMarsRadiiY, dm.posMarsRadiiZ)
            Matrix.rotateM(modelMatrix, 0, Math.toDegrees(sanitizeFinite(dm.spinAngleRad).toDouble()).toFloat(), 0f, 1f, 0f)
            Matrix.scaleM(modelMatrix, 0, radius, radius, radius)
            Matrix.multiplyMM(mvpMatrix, 0, moonViewProjMatrix, 0, modelMatrix, 0)

            mProg.setMat4("uMvpMatrix", mvpMatrix)
            mProg.setMat4("uModelMatrix", modelMatrix)
            // Slightly warmer smoother regolith #7D6E61
            mProg.setVec3("uBaseColor", 0.490f, 0.431f, 0.380f)
            mProg.setFloat("uCraterStrength", 0.55f)
            mProg.setFloat("uRoughness", 0.76f)
            mesh.draw()
        }

        // 3. Optional localized RU/EN moon labels
        if (config.marsMoonLabelsEnabled) {
            val lProg = labelProgram
            if (lProg != null && labelQuadVao != 0) {
                drawMoonLabels(
                    prog = lProg,
                    moonViewProjMatrix = moonViewProjMatrix,
                    moonViewMatrix = moonViewMatrix,
                    moonProjMatrix = moonProjMatrix,
                    phobos = marsState.phobos,
                    deimos = marsState.deimos,
                    camX = camX,
                    camY = camY,
                    camZ = camZ,
                    viewportWidth = viewportWidth,
                    viewportHeight = viewportHeight,
                    marsCenterX = marsCenterX,
                    marsCenterY = marsCenterY,
                    marsCenterZ = marsCenterZ,
                )
            }
        }
    }

    private fun drawOrbitLines(
        prog: ShaderProgram,
        viewProjMatrix: FloatArray,
        phobos: MarsMoonState,
        deimos: MarsMoonState,
    ) {
        ensureOrbitVbo(phobos, isPhobos = true)
        ensureOrbitVbo(deimos, isPhobos = false)

        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(false)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        Matrix.setIdentityM(orbitMvpMatrix, 0)
        prog.use()
        prog.setMat4("uMvpMatrix", viewProjMatrix)

        val locColor = prog.uniformLocation("uColor")
        if (phobosOrbitVao != 0) {
            if (locColor >= 0) GLES30.glUniform4f(locColor, 0.86f, 0.72f, 0.56f, 0.28f)
            GLES30.glBindVertexArray(phobosOrbitVao)
            GLES30.glDrawArrays(GLES30.GL_LINE_LOOP, 0, MarsMoonsGeometry.ORBIT_SEGMENTS)
        }
        if (deimosOrbitVao != 0) {
            if (locColor >= 0) GLES30.glUniform4f(locColor, 0.78f, 0.68f, 0.60f, 0.22f)
            GLES30.glBindVertexArray(deimosOrbitVao)
            GLES30.glDrawArrays(GLES30.GL_LINE_LOOP, 0, MarsMoonsGeometry.ORBIT_SEGMENTS)
        }
        GLES30.glBindVertexArray(0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
    }

    private fun drawMoonLabels(
        prog: ShaderProgram,
        moonViewProjMatrix: FloatArray,
        moonViewMatrix: FloatArray,
        moonProjMatrix: FloatArray,
        phobos: MarsMoonState,
        deimos: MarsMoonState,
        camX: Float,
        camY: Float,
        camZ: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        marsCenterX: Float,
        marsCenterY: Float,
        marsCenterZ: Float,
    ) {
        val entries = listOf(
            GlLabelEntry(
                id = phobos.id,
                titleRu = phobos.nameRu,
                titleEn = phobos.nameEn,
                dotR = 0.72f,
                dotG = 0.62f,
                dotB = 0.52f,
            ),
            GlLabelEntry(
                id = deimos.id,
                titleRu = deimos.nameRu,
                titleEn = deimos.nameEn,
                dotR = 0.66f,
                dotG = 0.58f,
                dotB = 0.52f,
            ),
        )
        val atlasTexId = labelAtlas.ensureEntries(entries)
        if (atlasTexId == 0) return

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTexId)

        prog.use()
        prog.setInt("uAtlasTex", 0)
        prog.setMat4("uSkyViewProjMatrix", IDENTITY_MATRIX)

        val locUvRect = prog.uniformLocation("uUvRect")
        val labelHeightNdc = (23.0f / viewportHeight.toFloat()).coerceIn(0.021f, 0.050f)
        val density = appContext.resources.displayMetrics.density.coerceAtLeast(1.0f)
        val offsetX = (14.0f * density / viewportWidth.toFloat()) * 2.0f
        val offsetY = (8.0f * density / viewportHeight.toFloat()) * 2.0f

        GLES30.glBindVertexArray(labelQuadVao)
        val moons = listOf(phobos, deimos)
        for (moon in moons) {
            if (isOccludedByMars(
                    moon.posMarsRadiiX,
                    moon.posMarsRadiiY,
                    moon.posMarsRadiiZ,
                    camX,
                    camY,
                    camZ,
                    marsCenterX,
                    marsCenterY,
                    marsCenterZ,
                )
            ) {
                continue
            }

            // Project moon centre to NDC; place capsule right-up of the disc, flip left near the edge.
            clipTmp[0] = moon.posMarsRadiiX
            clipTmp[1] = moon.posMarsRadiiY
            clipTmp[2] = moon.posMarsRadiiZ
            clipTmp[3] = 1.0f
            Matrix.multiplyMV(clipTmp, 0, moonViewProjMatrix, 0, clipTmp, 0)
            if (clipTmp[3] <= 0.01f) continue
            val ndcX = clipTmp[0] / clipTmp[3]
            val ndcY = clipTmp[1] / clipTmp[3]

            val region = labelAtlas.regionFor(moon.id) ?: continue
            val halfH = labelHeightNdc
            val halfW = halfH * region.aspectWidthToHeight * (viewportHeight.toFloat() / viewportWidth.toFloat())

            var anchorX = ndcX + offsetX + halfW
            if (anchorX + halfW > 0.92f) anchorX = ndcX - offsetX - halfW
            val anchorY = (ndcY + offsetY).coerceIn(-0.90f, 0.90f)

            prog.setVec3("uAnchorEq", anchorX, anchorY, 0.0f)
            prog.setVec2("uHalfSizeNdc", halfW, halfH)
            if (locUvRect >= 0) {
                GLES30.glUniform4f(locUvRect, region.u0, region.v0, region.u1, region.v1)
            }
            prog.setFloat("uAlpha", 0.50f)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    private fun isOccludedByMars(
        mx: Float,
        my: Float,
        mz: Float,
        cx: Float,
        cy: Float,
        cz: Float,
        sx: Float,
        sy: Float,
        sz: Float,
    ): Boolean {
        val dx = mx - cx
        val dy = my - cy
        val dz = mz - cz
        val rayLenSq = dx * dx + dy * dy + dz * dz
        if (rayLenSq < 1e-4f) return false

        val ocx = cx - sx
        val ocy = cy - sy
        val ocz = cz - sz
        val proj = -(ocx * dx + ocy * dy + ocz * dz) / rayLenSq
        if (proj <= 0f || proj >= 1f) return false

        val closestX = ocx + dx * proj
        val closestY = ocy + dy * proj
        val closestZ = ocz + dz * proj
        val distSq = closestX * closestX + closestY * closestY + closestZ * closestZ
        return distSq < (0.985f * 0.985f)
    }

    private fun ensureResourcesLoaded() {
        if (initialized) return
        moonProgram = ShaderProgram.fromAssets(appContext, "shaders/mars_moon.vert", "shaders/mars_moon.frag")
        orbitProgram = ShaderProgram.fromAssets(appContext, "shaders/mars_orbit.vert", "shaders/mars_orbit.frag")
        labelProgram = ShaderProgram.fromAssets(appContext, "shaders/gl_label.vert", "shaders/gl_label.frag")

        phobosMesh = GlIndexedMesh.upload(
            MarsMoonsGeometry.buildTriaxialMoonGeometry(
                axisX = MarsMoonsGeometry.PHOBOS_AXIS_X,
                axisY = MarsMoonsGeometry.PHOBOS_AXIS_Y,
                axisZ = MarsMoonsGeometry.PHOBOS_AXIS_Z,
                includeStickneyCrater = true,
            ),
        )
        deimosMesh = GlIndexedMesh.upload(
            MarsMoonsGeometry.buildTriaxialMoonGeometry(
                axisX = MarsMoonsGeometry.DEIMOS_AXIS_X,
                axisY = MarsMoonsGeometry.DEIMOS_AXIS_Y,
                axisZ = MarsMoonsGeometry.DEIMOS_AXIS_Z,
                includeStickneyCrater = false,
            ),
        )

        val quadVerts = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val quadBuf = ByteBuffer.allocateDirect(quadVerts.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(quadVerts); position(0) }
        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        labelQuadVao = vaos[0]
        labelQuadVbo = vbos[0]
        GLES30.glBindVertexArray(labelQuadVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, labelQuadVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quadVerts.size * 4, quadBuf, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        initialized = true
    }

    private fun ensureOrbitVbo(moon: MarsMoonState, isPhobos: Boolean) {
        val sig = moon.orbitSemiMajorMarsRadii.toBits() * 31 +
            moon.orbitInclinationRad.toBits() * 17 +
            moon.orbitNodeRad.toBits()
        if (isPhobos && phobosOrbitVao != 0 && sig == lastPhobosOrbitSig) return
        if (!isPhobos && deimosOrbitVao != 0 && sig == lastDeimosOrbitSig) return

        val verts = MarsMoonsGeometry.buildOrbitLoopVertices(
            semiMajorMarsRadii = moon.orbitSemiMajorMarsRadii,
            inclinationRad = moon.orbitInclinationRad,
            nodeRad = moon.orbitNodeRad,
        )
        val buf = ByteBuffer.allocateDirect(verts.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(verts); position(0) }

        val targetVao = if (isPhobos) phobosOrbitVao else deimosOrbitVao
        val targetVbo = if (isPhobos) phobosOrbitVbo else deimosOrbitVbo
        val vao: Int
        val vbo: Int
        if (targetVao == 0) {
            val vaos = IntArray(1)
            val vbos = IntArray(1)
            GLES30.glGenVertexArrays(1, vaos, 0)
            GLES30.glGenBuffers(1, vbos, 0)
            vao = vaos[0]
            vbo = vbos[0]
            if (isPhobos) {
                phobosOrbitVao = vao; phobosOrbitVbo = vbo
            } else {
                deimosOrbitVao = vao; deimosOrbitVbo = vbo
            }
        } else {
            vao = targetVao
            vbo = targetVbo
        }

        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.size * 4, buf, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 12, 0)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        if (isPhobos) lastPhobosOrbitSig = sig else lastDeimosOrbitSig = sig
    }

    fun release(contextLost: Boolean) {
        phobosMesh?.release(contextLost)
        phobosMesh = null
        deimosMesh?.release(contextLost)
        deimosMesh = null

        if (!contextLost) {
            val vaos = intArrayOf(phobosOrbitVao, deimosOrbitVao, labelQuadVao).filter { it != 0 }.toIntArray()
            if (vaos.isNotEmpty()) GLES30.glDeleteVertexArrays(vaos.size, vaos, 0)
            val vbos = intArrayOf(phobosOrbitVbo, deimosOrbitVbo, labelQuadVbo).filter { it != 0 }.toIntArray()
            if (vbos.isNotEmpty()) GLES30.glDeleteBuffers(vbos.size, vbos, 0)
        }
        phobosOrbitVao = 0; phobosOrbitVbo = 0
        deimosOrbitVao = 0; deimosOrbitVbo = 0
        labelQuadVao = 0; labelQuadVbo = 0
        lastPhobosOrbitSig = 0; lastDeimosOrbitSig = 0

        labelAtlas.release(contextLost)

        moonProgram?.release(contextLost); moonProgram = null
        orbitProgram?.release(contextLost); orbitProgram = null
        labelProgram?.release(contextLost); labelProgram = null

        initialized = false
    }

    private fun distance3(x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        val dz = z1 - z2
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun normalizeVec3(x: Float, y: Float, z: Float, fx: Float, fy: Float, fz: Float): Triple<Float, Float, Float> {
        val sx = sanitizeFinite(x, fx)
        val sy = sanitizeFinite(y, fy)
        val sz = sanitizeFinite(z, fz)
        val len = sqrt(sx * sx + sy * sy + sz * sz)
        return if (len > 1e-4f) Triple(sx / len, sy / len, sz / len) else Triple(fx, fy, fz)
    }

    private fun sanitizeFinite(value: Float, default: Float = 0f): Float =
        if (value.isFinite()) value else default

    /** Lightweight VAO/VBO/IBO holder for [SphereGeometry] deformed moon meshes. */
    private class GlIndexedMesh(
        private var vaoId: Int,
        private var vboId: Int,
        private var iboId: Int,
        private var indexCount: Int,
    ) {
        fun draw() {
            if (vaoId == 0 || indexCount <= 0) return
            GLES30.glBindVertexArray(vaoId)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
            GLES30.glBindVertexArray(0)
        }

        fun release(contextLost: Boolean) {
            if (!contextLost) {
                if (vaoId != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vaoId), 0)
                if (vboId != 0 || iboId != 0) GLES30.glDeleteBuffers(2, intArrayOf(vboId, iboId), 0)
            }
            vaoId = 0; vboId = 0; iboId = 0; indexCount = 0
        }

        companion object {
            fun upload(geometry: SphereGeometry): GlIndexedMesh {
                val vBuf = ByteBuffer.allocateDirect(geometry.vertices.size * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer()
                    .apply { put(geometry.vertices); position(0) }
                val iBuf = ByteBuffer.allocateDirect(geometry.indices.size * 2)
                    .order(ByteOrder.nativeOrder())
                    .asShortBuffer()
                    .apply { put(geometry.indices); position(0) }

                val vaos = IntArray(1)
                val buffers = IntArray(2)
                GLES30.glGenVertexArrays(1, vaos, 0)
                GLES30.glGenBuffers(2, buffers, 0)

                val vao = vaos[0]
                val vbo = buffers[0]
                val ibo = buffers[1]

                GLES30.glBindVertexArray(vao)
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
                GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, geometry.vertices.size * 4, vBuf, GLES30.GL_STATIC_DRAW)
                GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
                GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, geometry.indices.size * 2, iBuf, GLES30.GL_STATIC_DRAW)

                GLES30.glEnableVertexAttribArray(SphereMesh.ATTR_POSITION)
                GLES30.glVertexAttribPointer(SphereMesh.ATTR_POSITION, 3, GLES30.GL_FLOAT, false, SphereMesh.STRIDE_BYTES, 0)
                GLES30.glEnableVertexAttribArray(SphereMesh.ATTR_NORMAL)
                GLES30.glVertexAttribPointer(SphereMesh.ATTR_NORMAL, 3, GLES30.GL_FLOAT, false, SphereMesh.STRIDE_BYTES, 12)
                GLES30.glEnableVertexAttribArray(SphereMesh.ATTR_UV)
                GLES30.glVertexAttribPointer(SphereMesh.ATTR_UV, 2, GLES30.GL_FLOAT, false, SphereMesh.STRIDE_BYTES, 24)
                GLES30.glEnableVertexAttribArray(SphereMesh.ATTR_TANGENT)
                GLES30.glVertexAttribPointer(SphereMesh.ATTR_TANGENT, 3, GLES30.GL_FLOAT, false, SphereMesh.STRIDE_BYTES, 32)

                GLES30.glBindVertexArray(0)
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
                return GlIndexedMesh(vao, vbo, ibo, geometry.indexCount)
            }
        }
    }
}
