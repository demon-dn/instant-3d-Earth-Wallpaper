package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import android.opengl.Matrix
import android.util.Log
import com.ecosystem.earthwallpaper.model.CelestialFrameState
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.MoonOrbitScale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Renders the tidally-locked 3D Moon sphere (`r_moon = 0.273f` Earth radii) using NASA LRO
 * `moon_albedo_norm.ktx` (`.rgb` = albedo, `.a` = height relief bump) with Oren-Nayar /
 * Lommel-Seeliger regolith solar phase illumination and subtle blue Earthshine.
 */
class MoonRenderer(
    context: Context,
    private val loadSingleKtxTexture: (Context, String, Int, Int) -> Int,
) {
    private val appContext: Context = context.applicationContext

    private var moonProgram: ShaderProgram? = null
    private var sphereMesh: SphereMesh? = null
    private var moonTexId: Int = 0
    private var loadedMipSkip: Int = -1
    private var initialized: Boolean = false

    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    fun ensureResourcesLoaded(requestedMipSkip: Int) {
        val targetMipSkip = max(0, requestedMipSkip - 1)
        if (!initialized) {
            moonProgram = ShaderProgram.fromAssets(
                context = appContext,
                vertexAssetPath = "shaders/moon.vert",
                fragmentAssetPath = "shaders/moon.frag",
            )
            sphereMesh = SphereMesh(stacks = 36, slices = 72).also { it.upload() }
            moonTexId = loadMoonTextureSafe(targetMipSkip)
            loadedMipSkip = targetMipSkip
            initialized = true
        } else if (targetMipSkip != loadedMipSkip) {
            if (moonTexId != 0) {
                GLES30.glDeleteTextures(1, intArrayOf(moonTexId), 0)
                moonTexId = 0
            }
            moonTexId = loadMoonTextureSafe(targetMipSkip)
            loadedMipSkip = targetMipSkip
        }
    }

    fun draw(
        frame: WallpaperFrameContext,
        viewProjMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
    ) {
        ensureResourcesLoaded(frame.config.textureQuality.mipSkip)
        val prog = moonProgram ?: return
        val mesh = sphereMesh ?: return

        val moon = frame.celestial.moon
        val rawEqX = sanitizeFinite(moon.eqX, 0.0f)
        val rawEqY = sanitizeFinite(moon.eqY, 0.0f)
        val rawEqZ = sanitizeFinite(moon.eqZ, 1.0f)
        val eqLen = sqrt(rawEqX * rawEqX + rawEqY * rawEqY + rawEqZ * rawEqZ)
        val (uEqX, uEqY, uEqZ) = if (eqLen > 1e-4f) {
            Triple(rawEqX / eqLen, rawEqY / eqLen, rawEqZ / eqLen)
        } else {
            Triple(0.0f, 0.0f, 1.0f)
        }

        // Rotate geocentric J2000 lunar unit vector into 3D world space consistently with Earth & J2000 stars
        val celestialYawRad = -(
            sanitizeFinite(frame.celestial.gmstRad) -
                sanitizeFinite(frame.solar.earthYawRad)
            ).toDouble()
        val cosYaw = cos(celestialYawRad).toFloat()
        val sinYaw = sin(celestialYawRad).toFloat()

        val dirX = uEqX * cosYaw + uEqZ * sinYaw
        val dirY = uEqY
        val dirZ = -uEqX * sinYaw + uEqZ * cosYaw

        val rawDist = sanitizeFinite(
            moon.distanceEarthRadii,
            CelestialFrameState.MEAN_MOON_DISTANCE_EARTH_RADII,
        ).coerceIn(50.0f, 70.0f)

        val orbitRadius = when (frame.config.moonOrbitScale) {
            MoonOrbitScale.SCENIC -> {
                val eccentricityRatio = (rawDist / CelestialFrameState.MEAN_MOON_DISTANCE_EARTH_RADII)
                    .coerceIn(0.92f, 1.08f)
                SCENIC_ORBIT_EARTH_RADII * eccentricityRatio
            }
            MoonOrbitScale.TRUE_SCALE -> rawDist
        }

        val moonPosX = dirX * orbitRadius
        val moonPosY = dirY * orbitRadius
        val moonPosZ = dirZ * orbitRadius

        buildTidallyLockedModelMatrix(
            outMatrix = modelMatrix,
            radialDirX = dirX,
            radialDirY = dirY,
            radialDirZ = dirZ,
            posX = moonPosX,
            posY = moonPosY,
            posZ = moonPosZ,
            radius = MOON_RADIUS_EARTH_UNITS,
        )
        Matrix.multiplyMM(mvpMatrix, 0, viewProjMatrix, 0, modelMatrix, 0)

        val (sunX, sunY, sunZ) = EarthRenderer.normalizeSunDir(frame.solar)

        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glDisable(GLES30.GL_BLEND)

        if (moonTexId != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, moonTexId)
        }

        prog.use()
        prog.setMat4("uMvpMatrix", mvpMatrix)
        prog.setMat4("uModelMatrix", modelMatrix)
        prog.setInt("uMoonTex", 0)
        prog.setInt("uHasMoonTex", if (moonTexId != 0) 1 else 0)
        prog.setVec3("uSunDir", sunX, sunY, sunZ)
        prog.setVec3("uCameraPos", camX, camY, camZ)
        prog.setVec3("uEarthPos", 0.0f, 0.0f, 0.0f)
        mesh.draw()
    }

    /**
     * Constructs a right-handed (`det > 0`) column-major model matrix where local `+Z` (`u = 0.5`,
     * sub-Earth `0°` selenographic longitude on [SphereMesh]) points straight back toward Earth `(0, 0, 0)`.
     */
    private fun buildTidallyLockedModelMatrix(
        outMatrix: FloatArray,
        radialDirX: Float,
        radialDirY: Float,
        radialDirZ: Float,
        posX: Float,
        posY: Float,
        posZ: Float,
        radius: Float,
    ) {
        // Local +Z faces Earth at origin: zAxis = -radialDir
        val zx = -radialDirX
        val zy = -radialDirY
        val zz = -radialDirZ

        // xAxis = normalize(worldUp(0, 1, 0) x zAxis) = normalize(zz, 0, -zx)
        var xx = zz
        var xy = 0.0f
        var xz = -zx
        var xLen = sqrt(xx * xx + xz * xz)
        if (xLen < 1e-4f) {
            xx = 1.0f
            xy = 0.0f
            xz = 0.0f
            xLen = 1.0f
        }
        xx /= xLen
        xz /= xLen

        // yAxis = zAxis x xAxis (guarantees orthonormal right-handed basis)
        val yx = zy * xz - zz * xy
        val yy = zz * xx - zx * xz
        val yz = zx * xy - zy * xx

        // Column 0
        outMatrix[0] = xx * radius
        outMatrix[1] = xy * radius
        outMatrix[2] = xz * radius
        outMatrix[3] = 0.0f

        // Column 1
        outMatrix[4] = yx * radius
        outMatrix[5] = yy * radius
        outMatrix[6] = yz * radius
        outMatrix[7] = 0.0f

        // Column 2
        outMatrix[8] = zx * radius
        outMatrix[9] = zy * radius
        outMatrix[10] = zz * radius
        outMatrix[11] = 0.0f

        // Column 3 (translation)
        outMatrix[12] = posX
        outMatrix[13] = posY
        outMatrix[14] = posZ
        outMatrix[15] = 1.0f
    }

    private fun loadMoonTextureSafe(mipSkip: Int): Int =
        runCatching {
            loadSingleKtxTexture(appContext, ASSET_MOON_ALBEDO_NORM, 0, mipSkip)
        }.onFailure { t ->
            Log.w(TAG, "Moon KTX unavailable, using procedural regolith fallback", t)
        }.getOrDefault(0)

    fun release(contextLost: Boolean) {
        if (!contextLost && moonTexId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(moonTexId), 0)
        }
        moonTexId = 0
        loadedMipSkip = -1

        sphereMesh?.release(contextLost)
        sphereMesh = null

        moonProgram?.release(contextLost)
        moonProgram = null

        initialized = false
    }

    private fun sanitizeFinite(value: Float, default: Float = 0.0f): Float =
        if (value.isFinite()) value else default

    companion object {
        private const val TAG = "EarthWallpaper"
        const val ASSET_MOON_ALBEDO_NORM: String = "textures/moon_albedo_norm.ktx"
        const val MOON_RADIUS_EARTH_UNITS: Float = 0.273f
        const val SCENIC_ORBIT_EARTH_RADII: Float = 2.35f
    }
}
